package com.fetch.core.data.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.fetch.core.common.SystemClock
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.needs
import com.fetch.core.data.wire
import com.fetch.core.data.Notifier
import com.fetch.core.data.PhoneLine
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.ServerEntity
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.nostr.Filter
import com.fetch.core.nostr.NostrEvent
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.ServerRules
import com.fetch.core.protocol.Perm
import com.fetch.core.protocol.LinkMsg
import com.fetch.core.protocol.Act
import com.fetch.core.protocol.Frame
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.LocalKeys
import com.fetch.core.protocol.ProfileLookW
import com.fetch.core.protocol.ProtocolException
import com.fetch.core.protocol.RoomW
import com.fetch.core.protocol.ServerOp
import com.fetch.core.protocol.ServerStateW
import com.fetch.core.protocol.WireJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** Hears who sits in which voice room. Implemented by the call module. */
interface VoiceLink {
    suspend fun onVoice(conversationId: String, who: IdentityW, tag: String, inside: Boolean)
    suspend fun onProbe(serverId: String)
}

/** Connects [ServerCore] to relays, the profile, notifications and the shared message engine. */
@Singleton
class ServerEngine @Inject constructor(
    db: FetchDatabase,
    private val engine: MessagingEngine,
    private val identity: IdentityRepository,
    private val settings: SettingsStore,
    private val notifier: Notifier,
    private val line: PhoneLine,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val outbox = db.outbox()
    private val rows = db.servers()
    private val phone get() = line.phone

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Reasons the host gave for refusing something we did. */
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    @Volatile var voice: VoiceLink? = null

    private val net = object : ServerNet {
        override val events: Flow<NostrEvent> = engine.pool.events.map { it.event }
        override val connected: StateFlow<Boolean> = engine.connected
        override fun subscribe(id: String, filters: List<Filter>) = engine.pool.subscribe(id, filters)
        override fun unsubscribe(id: String) = engine.pool.unsubscribe(id)
        override suspend fun wrap(keys: LocalKeys, to: Transport.Target, frame: Frame, messageId: String?, track: Boolean) =
            engine.transport.wrap(keys, to, frame, messageId, track)
        override suspend fun publish(event: NostrEvent, messageId: String?, tracked: Boolean) =
            // The host always keeps a relay in common with every member, so only what somebody wrote is worth waking the others.
            engine.transport.publish(event, messageId, tracked, wide = tracked)
        override suspend fun ack(messageIds: List<String>, recipientId: String) = outbox.ack(messageIds, recipientId)
        override suspend fun forget(messageIds: List<String>) = outbox.deleteForMessages(messageIds)
    }

    private val self = object : ServerSelf {
        override val ready get() = identity.hasIdentity
        override val keys get() = identity.keys()
        override val name get() = identity.identity.value?.profile?.displayName ?: "Anonymous"
        override val avatar get() = identity.identity.value?.profile?.avatar?.let { shrink(it, 128, 7_500) }
        override val look get() = identity.identity.value?.profile?.look?.takeIf { !it.plain }?.let { WireJson.encodeToString(ProfileLookW.serializer(), it.wire()).toByteArray() }
        override val motion get() = identity.identity.value?.profile?.motion
    }

    private val hooks = object : ServerHooks {
        override val openConversation get() = engine.activeConversation
        override suspend fun message(server: ServerEntity, conversationId: String, room: String, author: String, text: String) {
            line.tell(LinkMsg.News.Kind.MESSAGE, conversationId, "${server.name} · #$room", "$author: $text")
            val s = settings.current()
            if (!s.notificationsEnabled) return
            if (s.notificationPreview) notifier.message(conversationId, "${server.name} · #$room", "$author: $text", null)
            else notifier.message(conversationId, server.name, "New message in #$room", null)
        }
        override fun joinRequest(server: ServerEntity, name: String) {
            notifier.joinRequest(server.id, server.name, name)
            line.tell(LinkMsg.News.Kind.JOIN, server.id, server.name, name)
        }
        override fun news(server: ServerEntity, text: String) {
            notifier.serverNews(server.id, server.name, text)
            line.tell(LinkMsg.News.Kind.SERVER, server.id, server.name, text)
        }
        override fun typing(conversationId: String, name: String, active: Boolean) = engine.noteTyping(conversationId, name, active)
        override suspend fun voice(conversationId: String, who: IdentityW, tag: String, inside: Boolean) { voice?.onVoice(conversationId, who, tag, inside) }
        override suspend fun voiceProbe(serverId: String) { voice?.onProbe(serverId) }
        override suspend fun direct(from: IdentityW, frame: Frame) {
            when (frame) {
                is Frame.Call -> engine.calls?.onSignal(from, frame.signal)
                is Frame.Peer -> engine.peers?.onPeer(from, frame.signal)
                else -> Unit
            }
        }
        override fun error(text: String) { _errors.tryEmit(text) }
        override fun saveMedia(id: String, mime: String, bytes: ByteArray): String? = engine.mediaSink?.invoke(id, mime, bytes)
        override suspend fun markRead(conversationId: String) = engine.markRead(conversationId)
    }

    private val core = ServerCore(db, net, self, hooks, SystemClock, scope)

    /** serverId -> members seen online recently. */
    val online: Flow<Map<String, Set<String>>> = flow { emitAll(phone?.online ?: core.online.map { all -> all.mapValues { it.value.keys } }) }.distinctUntilChanged()

    /** When a bot on a server we host has to speak next. */
    val nextBotRun: StateFlow<Long?> = core.nextBotRun
    suspend fun wakeBots() = core.wake()

    init {
        engine.rooms = object : RoomLink {
            override fun onStart() { if (phone == null) core.start() }
            override fun onStop() = core.stop()
            override suspend fun onFrame(from: IdentityW, frame: Frame.ServerChunk) = core.onFrame(from, frame)
            override suspend fun submit(conversationId: String, opId: String, body: Body) = core.submit(conversationId, opId, body)
            override suspend fun typing(conversationId: String, active: Boolean) = core.typing(conversationId, active)
            override suspend fun onProfileChanged() = core.profileChanged()
            override suspend fun myId(conversationId: String) = if (phone == null) core.keysIn(conversationId)?.identity?.sign else copy(conversationId)?.myId
            override suspend fun onPresence(online: Boolean) {
                core.setForeground(online)
                core.announce(online)
            }
        }
    }

    /** A room's server as our copy of the phone has it. */
    private suspend fun copy(conversationId: String): ServerEntity? = ServerCore.parseRoom(conversationId)?.let { rows.get(it.first) }
    private fun ServerEntity.state(): ServerStateW? = stateJson?.takeIf { status == "ACTIVE" }?.let { runCatching { WireJson.decodeFromString(ServerStateW.serializer(), it) }.getOrNull() }
    private fun Mask.wire() = Act.MaskW(name, avatar, ownKeys)

    suspend fun create(name: String, accent: Long, mask: Mask? = null): String = phone?.ask(Act.CreateServer(name, accent, mask?.fit()?.wire())) ?: core.create(name, accent, mask?.fit())
    suspend fun setMask(serverId: String, mask: Mask?) { phone?.ask(Act.SetMask(serverId, mask?.fit()?.wire())) ?: core.setMask(serverId, mask?.fit()) }
    private fun Mask.fit() = copy(name = name.trim().take(48).ifEmpty { throw FetchException("Pick a name") }, avatar = avatar?.let { shrink(it, 128, 7_500) })

    /** Our keys in this room: on some servers we go by others than our own. */
    suspend fun keysIn(conversationId: String): LocalKeys = core.keysIn(conversationId) ?: identity.keys()
    suspend fun join(code: String, mask: Mask? = null): String = phone?.ask(Act.JoinServer(code, mask?.fit()?.wire()))
        ?: try { core.join(code, mask?.fit()) } catch (e: ProtocolException) { throw FetchException(e.message ?: "That's not an invite code") }
    suspend fun invite(serverId: String, maxUses: Int, validMs: Long): String = phone?.ask(Act.Invite(serverId, maxUses, validMs)) ?: core.invite(serverId, maxUses, validMs)
    suspend fun admin(serverId: String, op: ServerOp) { phone?.ask(Act.Admin(serverId, op)) ?: core.admin(serverId, op) }
    suspend fun putAsset(serverId: String, key: String, data: ByteArray?) { phone?.ask(Act.PutAsset(serverId, key, data)) ?: core.putAsset(serverId, key, data) }
    suspend fun post(conversationId: String, body: Body): String = phone?.ask(Act.Post(conversationId, body)) ?: core.post(conversationId, body)
    suspend fun setNotify(serverId: String, level: String) { phone?.let { rows.setNotify(serverId, level); it.tell(Act.Notify(serverId, level)) } ?: core.setNotify(serverId, level) }
    suspend fun forget(serverId: String) { phone?.ask(Act.ForgetServer(serverId)) ?: core.drop(serverId) }
    /** Our own server, off until we turn it on again. */
    suspend fun pause(serverId: String, off: Boolean) { phone?.let { it.needs(PAUSE_SINCE); it.ask(Act.PauseServer(serverId, off)) } ?: core.pause(serverId, off) }
    /** Keeps somebody else's server going while no host is there, or stops. */
    suspend fun stand(serverId: String, on: Boolean) { phone?.let { it.needs(STAND_SINCE); it.ask(Act.StandIn(serverId, on)) } ?: core.stand(serverId, on) }
    fun seen(serverId: String) { notifier.cancelServer(serverId); line.tell(LinkMsg.News.Kind.SERVER_SEEN, serverId) }

    suspend fun refresh(serverId: String) {
        phone?.let { runCatching { it.ask(Act.Refresh(serverId)) }; return it.say(LinkMsg.Probe(serverId)) }
        core.refresh(serverId)
        core.probe(serverId)
    }
    suspend fun probe(serverId: String) = core.probe(serverId)

    suspend fun sayVoice(conversationId: String, tag: String, inside: Boolean) { phone?.say(LinkMsg.VoiceOut(conversationId, tag, inside)) ?: core.voice(conversationId, tag, inside) }

    /** Server and room behind a room's conversation id, or null if we aren't in that server. */
    suspend fun room(conversationId: String): Pair<ServerStateW, RoomW>? {
        val (serverId, room) = ServerCore.parseRoom(conversationId) ?: return null
        val s = (if (phone == null) core.state(serverId) else copy(conversationId)?.state()) ?: return null
        return s.room(room)?.let { s to it }
    }

    /** Who we are in this room, also on a computer that doesn't have the keys. */
    suspend fun meIn(conversationId: String): String = if (phone == null) keysIn(conversationId).identity.sign else copy(conversationId)?.myId ?: identity.me.sign

    companion object {
        const val PAUSE_SINCE = "1.4.0"
        /** One too early: builds before the next release still say 1.4.1. A released 1.4.1 doesn't answer, and [Phone.ask] says so. */
        const val STAND_SINCE = "1.4.1"
        /** Re-encodes a picture so it fits [maxBytes], keeping transparency. Null if it isn't a picture. */
        fun shrink(bytes: ByteArray, maxSide: Int, maxBytes: Int): ByteArray? {
            val src = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return null
            var side = minOf(maxSide, maxOf(src.width, src.height))
            while (side >= 32) {
                val scale = side.toFloat() / maxOf(src.width, src.height)
                val bmp = Bitmap.createScaledBitmap(src, (src.width * scale).toInt().coerceAtLeast(1), (src.height * scale).toInt().coerceAtLeast(1), true)
                for (quality in intArrayOf(85, 70, 50)) {
                    val out = ByteArrayOutputStream()
                    @Suppress("DEPRECATION")
                    bmp.compress(Bitmap.CompressFormat.WEBP, quality, out)
                    if (out.size() <= maxBytes) return out.toByteArray()
                }
                side = side * 3 / 4
            }
            return null
        }
    }
}
