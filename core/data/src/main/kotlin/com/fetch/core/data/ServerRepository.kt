package com.fetch.core.data

import com.fetch.core.common.SystemClock
import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.toHex
import com.fetch.core.data.engine.FetchException
import com.fetch.core.data.engine.ServerCore
import com.fetch.core.data.engine.ServerEngine
import com.fetch.core.database.ConversationDao
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.RoomRow
import com.fetch.core.database.ServerEntity
import com.fetch.core.model.ProfileLook
import com.fetch.core.protocol.BanW
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.BotRuleW
import com.fetch.core.protocol.BotW
import com.fetch.core.protocol.HostPrivateW
import com.fetch.core.protocol.InviteW
import com.fetch.core.protocol.JoinRequestW
import com.fetch.core.protocol.MemberW
import com.fetch.core.protocol.Perm
import com.fetch.core.protocol.ProfileLookW
import com.fetch.core.protocol.RoomKind
import com.fetch.core.protocol.RoomW
import com.fetch.core.protocol.ServerOp
import com.fetch.core.protocol.ServerRules
import com.fetch.core.protocol.ServerStateW
import com.fetch.core.protocol.WireJson
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

enum class ServerStatus { PENDING, ACTIVE, DENIED, REMOVED }

data class ServerSummary(
    val id: String,
    val name: String,
    val icon: ByteArray?,
    val accent: Long,
    val status: ServerStatus,
    val note: String?,
    val hosting: Boolean,
    val hostOnline: Boolean,
    val unread: Int,
    val requests: Int,
    val members: Int,
)

data class RoomItem(val room: RoomW, val conversationId: String, val unread: Int, val muted: Boolean, val private: Boolean)

data class InviteItem(val invite: InviteW, val creator: String, val code: String?, val usable: Boolean)

/** A bot and, for those who may manage bots, its rules. */
data class BotItem(val bot: BotW, val rules: List<BotRuleW>)

data class ServerView(
    val id: String,
    val name: String,
    val status: ServerStatus,
    val note: String?,
    val state: ServerStateW?,
    val me: String,
    /** This phone hosts right now. */
    val hosting: Boolean,
    val hostOnline: Boolean,
    /** Name of the member whose phone hosts. */
    val hostName: String?,
    val rooms: List<RoomItem>,
    val assets: Map<String, ByteArray>,
    val invites: List<InviteItem>,
    val requests: List<JoinRequestW>,
    val bans: List<BanW>,
    val online: Set<String>,
    val notify: String,
    val bots: List<BotItem> = emptyList(),
) {
    val isOwner: Boolean get() = state?.owner == me
    val members: List<MemberW> get() = state?.members.orEmpty()
    fun can(perm: Long) = state?.let { ServerRules.can(it, me, perm) } == true
    val icon: ByteArray? get() = assets["icon"]
    val banner: ByteArray? get() = assets["banner"]
    val backdrop: ByteArray? get() = assets["backdrop"]
    fun avatar(member: String) = assets["avatar:$member"]
    fun motion(member: String) = assets["motion:$member"]
    fun look(member: String): ProfileLook =
        assets["look:$member"]?.let { runCatching { WireJson.decodeFromString(ProfileLookW.serializer(), it.decodeToString()).model() }.getOrNull() } ?: ProfileLook()
    val emoji: Map<String, ByteArray> get() = named("emoji:")
    val stickers: Map<String, ByteArray> get() = named("sticker:")
    private fun named(prefix: String) = assets.filterKeys { it.startsWith(prefix) }.mapKeys { it.key.removePrefix(prefix) }

    /** Colours of the member's highest coloured role, or of a bot. The second is 0 unless the name runs from one to the other. */
    fun colors(member: String): Pair<Long, Long> {
        val s = state ?: return 0L to 0L
        s.bot(member)?.let { return it.color to 0L }
        val roles = s.member(member)?.roles.orEmpty().toSet()
        return s.roles.filter { it.id in roles && it.color != 0L }.maxByOrNull { it.position }?.let { it.color to it.color2 } ?: (0L to 0L)
    }

    fun color(member: String): Long = colors(member).first
}

/** Everything a room's chat screen needs beyond a normal conversation. */
data class RoomView(val server: ServerView, val room: RoomW) {
    val kind: RoomKind get() = room.kind
    fun can(perm: Long) = server.state?.let { ServerRules.canIn(it, server.me, room, perm) } == true
}

@Singleton
class ServerRepository @Inject constructor(
    db: FetchDatabase,
    private val conversations: ConversationDao,
    private val identity: IdentityRepository,
    private val engine: ServerEngine,
) {
    private val dao = db.servers()
    private val me: String get() = identity.identity.value?.id.orEmpty()

    val errors = engine.errors

    /** Re-evaluates "is the host online" even when nothing else changes. */
    private val ticker = flow { while (true) { emit(Unit); delay(30_000) } }

    fun servers(): Flow<List<ServerSummary>> =
        combine(dao.observeAll(), conversations.observeRooms(), dao.observeIcons(), ticker) { list, rooms, icons, _ ->
            val icon = icons.associate { it.serverId to it.data }
            val byServer = rooms.groupBy { it.serverId }
            list.map { row ->
                val state = row.state()
                ServerSummary(
                    id = row.id, name = row.name, icon = icon[row.id], accent = state?.accent ?: 0, status = row.status(), note = row.note,
                    hosting = row.hosting, hostOnline = row.hostOnline(),
                    unread = if (row.notify == "NONE") 0 else byServer[row.id].orEmpty().filterNot { it.muted }.sumOf { it.unread },
                    requests = if (state != null && ServerRules.can(state, me, Perm.APPROVE)) row.private().requests.size else 0,
                    members = state?.members?.size ?: 0,
                )
            }
        }

    /** How many servers this phone hosts right now. */
    val hosted: Flow<Int> = dao.observeAll().map { l -> l.count { it.hosting } }.distinctUntilChanged()

    /** Unread messages and waiting guests over all servers, for the tab badge. */
    val attention: Flow<Int> = servers().map { l -> l.sumOf { it.unread + it.requests } }.distinctUntilChanged()

    fun server(id: String): Flow<ServerView?> {
        val base = combine(dao.observe(id), conversations.observeRooms(), dao.observeAssets(id), dao.observeCodes(id), engine.online) { row, rooms, assets, codes, online ->
            row?.let { view(it, rooms, assets.associate { a -> a.assetKey to a.data }, codes.associate { c -> c.inviteId to c.code }, online[id].orEmpty()) }
        }
        return combine(base, dao.observe(id), ticker) { v, row, _ -> 
            val up = row?.hostOnline() == true
            v?.copy(hostOnline = up, online = if (up) v.online + setOfNotNull(row?.activeHost) else v.online - setOfNotNull(row?.activeHost?.takeIf { it != me }))
        }
    }

    fun room(conversationId: String): Flow<RoomView?> {
        val (serverId, roomId) = ServerCore.parseRoom(conversationId) ?: return flowOf(null)
        return server(serverId).map { v -> v?.state?.room(roomId)?.let { RoomView(v, it) } }
    }

    private fun view(row: ServerEntity, all: List<RoomRow>, assets: Map<String, ByteArray>, codes: Map<String, String>, online: Set<String>): ServerView {
        val state = row.state()
        val rows = all.filter { it.serverId == row.id }.associateBy { it.id }
        val private = row.private()
        val now = SystemClock.now()
        return ServerView(
            id = row.id, name = row.name, status = row.status(), note = row.note, state = state, me = me, hosting = row.hosting,
            hostOnline = row.hostOnline(), hostName = row.activeHost?.let { h -> state?.member(h)?.name },
            rooms = state?.rooms.orEmpty().filter { ServerRules.canView(state!!, me, it.id) }.sortedBy { it.position }.map { r ->
                val id = ServerCore.roomConversation(row.id, r.id)
                RoomItem(r, id, rows[id]?.unread ?: 0, rows[id]?.muted == true, !ServerRules.isPublic(state!!, r))
            },
            assets = assets,
            invites = private.invites.filterNot { it.revoked }.sortedByDescending { it.createdAt }
                .map { InviteItem(it, state?.member(it.createdBy)?.name ?: "Someone", codes[it.id], it.usable(now)) },
            requests = private.requests.sortedBy { it.at }, bans = private.bans,
            online = online + setOf(me) + setOfNotNull(row.activeHost.takeIf { row.hostOnline() }), notify = row.notify,
            bots = state?.bots.orEmpty().map { b -> BotItem(b, private.bots.firstOrNull { it.id == b.id }?.rules.orEmpty()) },
        )
    }

    private fun ServerEntity.state(): ServerStateW? = stateJson?.let { runCatching { WireJson.decodeFromString(ServerStateW.serializer(), it) }.getOrNull() }
    private fun ServerEntity.private(): HostPrivateW =
        privateJson?.let { runCatching { WireJson.decodeFromString(HostPrivateW.serializer(), it) }.getOrNull() } ?: HostPrivateW()
    private fun ServerEntity.status() = ServerStatus.entries.firstOrNull { it.name == status } ?: ServerStatus.REMOVED
    private fun ServerEntity.hostOnline() = hosting || SystemClock.now() - lastBeat < HOST_ALIVE

    suspend fun create(name: String, accent: Long) = engine.create(name, accent)
    suspend fun join(code: String) = engine.join(code)
    suspend fun invite(serverId: String, maxUses: Int, validMs: Long) = engine.invite(serverId, maxUses, validMs)
    suspend fun admin(serverId: String, op: ServerOp) = engine.admin(serverId, op)
    suspend fun setNotify(serverId: String, level: String) = engine.setNotify(serverId, level)
    suspend fun forget(serverId: String) = engine.forget(serverId)
    fun seen(serverId: String) = engine.seen(serverId)
    suspend fun refresh(serverId: String) = engine.refresh(serverId)
    suspend fun post(conversationId: String, body: Body) = engine.post(conversationId, body)

    /** When a bot on a server this phone hosts has to speak next. */
    val nextBotRun = engine.nextBotRun
    suspend fun wakeBots() = engine.wakeBots()

    /** Makes a bot with a key of its own and returns its id. */
    suspend fun createBot(serverId: String, name: String, color: Long, rules: List<BotRuleW>): String {
        val key = Ed25519.generate()
        val id = key.public.toHex()
        engine.admin(serverId, ServerOp.PutBot(BotW(id, name, color), rules, key.private))
        return id
    }

    suspend fun setPicture(serverId: String, key: String, picture: ByteArray?) {
        val (side, bytes) = when {
            key == "banner" || key == "backdrop" -> 960 to 60_000
            key.startsWith("emoji:") -> 96 to 14_000
            key.startsWith("sticker:") -> 320 to 40_000
            key.startsWith("avatar:") -> 128 to 7_500
            else -> 192 to 14_000
        }
        val data = picture?.let { ServerEngine.shrink(it, side, bytes) ?: throw FetchException("That isn't a picture") }
        engine.putAsset(serverId, key, data)
    }

    companion object {
        /** A little more than two missed beats. */
        const val HOST_ALIVE = 5 * 60_000L
    }
}
