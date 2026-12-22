package com.fetch.core.call

import android.content.Context
import android.content.Intent
import com.fetch.core.common.SystemClock
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.KeyVault
import com.fetch.core.data.engine.CallLink
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.data.engine.ServerEngine
import com.fetch.core.data.engine.VoiceLink
import com.fetch.core.database.CallEntity
import com.fetch.core.database.ContactEntity
import com.fetch.core.database.FetchDatabase
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.AppSettings
import com.fetch.core.model.ContactState
import com.fetch.core.protocol.CallSignal
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.Perm
import com.fetch.core.protocol.RoomKind
import com.fetch.core.protocol.ServerRules
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.webrtc.EglBase
import org.webrtc.VideoTrack
import javax.inject.Inject
import javax.inject.Singleton

data class CallHistoryItem(
    val id: String,
    val conversationId: String,
    val title: String,
    val avatar: ByteArray?,
    val group: Boolean,
    val incoming: Boolean,
    val video: Boolean,
    val outcome: CallRecord.Outcome,
    val startedAt: Long,
    val durationMs: Long,
) {
    override fun equals(other: Any?) = other is CallHistoryItem && other.id == id && other.title == title && other.avatar.contentEquals(avatar)
    override fun hashCode() = id.hashCode()
}

/** Everything the app needs for calling: joins the rules ([CallCore]) with media, audio, signals and history. */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class CallManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: FetchDatabase,
    private val engine: MessagingEngine,
    private val servers: ServerEngine,
    private val identity: IdentityRepository,
    private val settings: SettingsStore,
    private val vault: KeyVault,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val calls = db.calls()

    /** Loaded with the first call: the native library is large and most starts of the app never need it. */
    private val _rtc = MutableStateFlow<RtcEngine?>(null)
    private val lock = Any()
    private fun rtc(): RtcEngine = synchronized(lock) { _rtc.value ?: RtcEngine(context, scope).also { _rtc.value = it } }

    val audio = CallAudio(context)

    private val net = object : CallNet {
        override suspend fun send(to: IdentityW, signal: CallSignal, stored: Boolean) { engine.sendCall(to, signal, stored) }
        override suspend fun sayVoice(conversationId: String, tag: String, inside: Boolean) = servers.sayVoice(conversationId, tag, inside)
    }

    private val directory = object : CallDirectory {
        override val me get() = identity.identity.value?.id.orEmpty()

        private fun ContactEntity.party() = Party(IdentityW(id, dhKey, inboxKey), displayName, avatar)

        override suspend fun place(conversationId: String): CallDirectory.Place? {
            if (conversationId.startsWith("srv:")) {
                val (s, room) = servers.room(conversationId) ?: return null
                if (room.kind != RoomKind.VOICE || !ServerRules.canView(s, me, room.id)) return null
                return CallDirectory.Place(room.name, null, ServerRules.canIn(s, me, room, Perm.SPEAK))
            }
            if (conversationId.startsWith("dm:")) {
                val c = contact(conversationId.removePrefix("dm:")) ?: return null
                return CallDirectory.Place(c.name, c.avatar)
            }
            val c = db.conversations().get(conversationId)?.takeIf { !it.left && it.groupJson != null } ?: return null
            return CallDirectory.Place(c.title, c.avatar)
        }

        private suspend fun contact(id: String): Party? = db.contacts().get(id)?.takeIf { it.state == ContactState.ACCEPTED.name }?.party()

        override suspend fun people(conversationId: String): List<Party> {
            if (conversationId.startsWith("srv:")) {
                val (s, room) = servers.room(conversationId) ?: return emptyList()
                val pictures = db.servers().observeAssets(s.identity.sign).first().associate { it.assetKey to it.data }
                return s.members.filter { it.id != me && ServerRules.canView(s, it.id, room.id) && !blocked(it.id) }
                    .map { Party(it.identity, it.name, pictures["avatar:${it.id}"], ServerRules.canIn(s, it.id, room, Perm.SPEAK)) }
            }
            if (conversationId.startsWith("dm:")) return listOfNotNull(contact(conversationId.removePrefix("dm:")))
            if (place(conversationId) == null) return emptyList()
            return db.groups().members(conversationId).filter { it.memberId != me }
                .mapNotNull { m -> db.contacts().get(m.memberId)?.takeIf { it.state != ContactState.BLOCKED.name }?.party() }
        }

        override suspend fun person(conversationId: String, id: String): Party? =
            if (conversationId.startsWith("dm:")) contact(id)?.takeIf { conversationId == "dm:$id" } else people(conversationId).firstOrNull { it.id == id }

        private suspend fun blocked(id: String) = db.contacts().get(id)?.state == ContactState.BLOCKED.name
    }

    private val core = CallCore(net, directory, { peer, offerer, events -> rtc().open(peer, offerer, events) }, scope, SystemClock::now, onFinished = ::finished)

    val state: StateFlow<CallState?> = core.state
    /** Calls and voice rooms that are on right now, by conversation. */
    val ongoing: StateFlow<Map<String, Ongoing>> = core.ongoing
    val busy: Boolean get() = state.value?.let { it.phase != CallPhase.ENDED } == true

    val egl: EglBase.Context get() = rtc().egl.eglBaseContext
    val videos: Flow<Map<String, PeerVideo>> = _rtc.flatMapLatest { it?.videos ?: emptyFlow() }
    val localCamera: Flow<VideoTrack?> = _rtc.flatMapLatest { it?.localCamera ?: emptyFlow() }
    val frontCamera: Flow<Boolean> = _rtc.flatMapLatest { it?.frontCamera ?: emptyFlow() }

    private val _missed = MutableSharedFlow<CallRecord>(extraBufferCapacity = 8)
    val missed: SharedFlow<CallRecord> = _missed.asSharedFlow()

    private val _problems = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Things to tell the user while a call goes on. */
    val problems: SharedFlow<String> = _problems.asSharedFlow()

    private val _turnPassword = MutableStateFlow(runCatching { vault.getString(TURN_PASSWORD) }.getOrNull().orEmpty())
    val turnPassword: StateFlow<String> = _turnPassword.asStateFlow()

    init {
        engine.calls = object : CallLink {
            override suspend fun onSignal(from: IdentityW, signal: CallSignal) = core.onSignal(from, signal)
        }
        servers.voice = object : VoiceLink {
            override suspend fun onVoice(conversationId: String, who: IdentityW, tag: String, inside: Boolean) = core.onVoice(conversationId, who, tag, inside)
            override suspend fun onProbe(serverId: String) = core.onProbe(serverId)
        }
        scope.launch { state.collect(::follow) }
        scope.launch { state.map { it?.live == true }.distinctUntilChanged().collectLatest { if (it) watch() } }
        scope.launch { settings.settings.collect { s -> _rtc.value?.quality = s.callQuality } }
    }

    // ───────────────────────── actions ─────────────────────────

    /** Calls, or joins what's already on. Needs the microphone permission, and the camera's for [video]. */
    suspend fun start(conversationId: String, video: Boolean) {
        prepare()
        // Walking from one voice room into another call doesn't need a goodbye first.
        state.value?.takeIf { it.live && it.kind == CallKind.ROOM && it.conversationId != conversationId }?.let { core.hangUp() }
        core.start(conversationId, video)
    }

    suspend fun accept(camera: Boolean) {
        prepare()
        core.accept(camera)
    }

    private suspend fun prepare() {
        engine.start()
        val s = settings.current()
        if (s.hideAddress && s.turnUrl.isBlank()) throw CallException("Your address is hidden, but there is no TURN server to call through. Set one up in Settings, Calls.")
        val r = rtc()
        r.quality = s.callQuality
        r.ice = setup(s)
    }

    private fun setup(s: AppSettings) = IceSetup(s.stunServers, s.turnUrl, s.turnUser, turnPassword.value, s.hideAddress)

    suspend fun decline() = core.decline()
    suspend fun hangUp() = core.hangUp()
    suspend fun setMic(on: Boolean) = core.setMedia { it.copy(mic = on) }
    suspend fun setCamera(on: Boolean) = core.setMedia { it.copy(camera = on) }
    fun flipCamera() { _rtc.value?.flipCamera() }
    val hasCamera: Boolean get() = rtc().hasCamera

    /** Call only once a foreground service of the media projection type is running. */
    suspend fun startScreen(permission: Intent) {
        val ok = rtc().startScreen(permission) { scope.launch { stopScreen() } }
        if (ok) core.setMedia { it.copy(screen = true) } else _problems.tryEmit("Couldn't share the screen")
    }

    suspend fun stopScreen() = core.setMedia { it.copy(screen = false) }

    fun setTurnPassword(value: String) {
        if (value.isEmpty()) vault.remove(TURN_PASSWORD) else vault.putString(TURN_PASSWORD, value)
        _turnPassword.value = value
    }

    // ───────────────────────── following the call ─────────────────────────

    /** Brings microphone, camera, screen and audio in line with what the call says. */
    private suspend fun follow(s: CallState?) {
        val on = s != null && (s.live || s.phase == CallPhase.OUTGOING)
        if (!on) {
            _rtc.value?.reset()
            audio.stop()
            return
        }
        val r = rtc()
        r.setMic(s!!.me.mic)
        if (s.me.camera) {
            if (!r.startCamera()) {
                _problems.tryEmit("No camera available")
                core.setMedia { it.copy(camera = false) }
            }
        } else {
            r.stopCamera()
        }
        if (!s.me.screen) r.stopScreen()
        val loud = s.kind == CallKind.ROOM || s.me.camera || s.people.any { it.media.camera || it.media.screen }
        audio.start(loud)
        audio.ringback(s.phase == CallPhase.OUTGOING && s.reached)
    }

    /** Who is speaking, how the connections do, and how good a picture they can take. */
    private suspend fun watch() {
        val r = rtc()
        var round = 0
        while (true) {
            delay(MEASURE)
            val all = r.measure(adapt = round++ % 3 == 0)
            all.forEach { (id, m) -> core.onMeasured(id, m.level > LOUD, m.direct) }
            all.values.firstOrNull()?.let { core.onMeasured(null, it.myLevel > LOUD, null) }
        }
    }

    // ───────────────────────── history ─────────────────────────

    val history: Flow<List<CallHistoryItem>> = combine(calls.observeAll(), db.conversations().observeList()) { list, chats ->
        val byId = chats.associateBy { it.id }
        list.map { c ->
            val chat = byId[c.conversationId]
            CallHistoryItem(
                c.id, c.conversationId, chat?.title ?: "Unknown", chat?.avatar ?: chat?.peerAvatar, !c.conversationId.startsWith("dm:"),
                c.incoming, c.video, CallRecord.Outcome.entries.firstOrNull { it.name == c.outcome } ?: CallRecord.Outcome.FAILED, c.startedAt, c.durationMs,
            )
        }
    }
    val unseen: Flow<Int> = calls.observeUnseen()
    suspend fun markSeen() = calls.markSeen()
    suspend fun forget(id: String) = calls.delete(id)
    suspend fun clearHistory() = calls.clear()

    private suspend fun finished(r: CallRecord) {
        val missed = r.outcome == CallRecord.Outcome.MISSED
        val row = CallEntity(r.call, r.conversationId, r.callerId, r.incoming, r.video, r.outcome.name, r.startedAt, r.durationMs, !missed)
        if (calls.insert(row) == -1L) return
        engine.noteCall(r.conversationId, describe(r), missed)
        if (missed) _missed.tryEmit(r)
    }

    companion object {
        private const val TURN_PASSWORD = "turn_password"
        private const val MEASURE = 700L
        /** Of WebRTC's 0 to 1 loudness; room noise stays below. */
        private const val LOUD = 0.02

        fun describe(r: CallRecord): String {
            val kind = when { r.kind == CallKind.GROUP -> "Group call"; r.video -> "Video call"; else -> "Voice call" }
            return when (r.outcome) {
                CallRecord.Outcome.ANSWERED -> "$kind · ${duration(r.durationMs)}"
                CallRecord.Outcome.MISSED -> "Missed ${kind.lowercase()}"
                CallRecord.Outcome.DECLINED -> "$kind · declined"
                CallRecord.Outcome.NO_ANSWER -> "$kind · no answer"
                CallRecord.Outcome.BUSY -> "$kind · busy"
                CallRecord.Outcome.FAILED -> "$kind · couldn't connect"
            }
        }

        fun duration(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }
    }
}
