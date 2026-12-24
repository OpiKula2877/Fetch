package com.fetch.core.call

import android.content.Context
import com.fetch.core.common.SystemClock
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.KeyVault
import com.fetch.core.data.LibraryRepository
import com.fetch.core.data.PhoneLine
import com.fetch.core.data.engine.CallLink
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.data.engine.ServerEngine
import com.fetch.core.data.engine.VoiceLink
import com.fetch.core.database.CallEntity
import com.fetch.core.database.FetchDatabase
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.AppSettings
import com.fetch.core.protocol.Act
import com.fetch.core.protocol.CallSignal
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.LinkMsg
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

/** The other devices of the same person: a phone and the computers linked to it answer for each other. */
interface OtherDevices {
    /** Why no call can be taken or made here right now. */
    fun busy(): String?
    /** A signal from somebody. False if another device deals with that call. */
    suspend fun onSignal(from: IdentityW, signal: CallSignal): Boolean
    suspend fun onVoice(conversationId: String, who: IdentityW, tag: String, inside: Boolean)
    suspend fun onProbe(serverId: String)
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
    private val book: PhoneBook,
    private val line: PhoneLine,
    library: LibraryRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val calls = db.calls()

    /** Loaded with the first call: the native library is large and most starts of the app never need it. */
    private val _rtc = MutableStateFlow<RtcEngine?>(null)
    private val lock = Any()
    private fun rtc(): RtcEngine = synchronized(lock) { _rtc.value ?: RtcEngine(context, scope).also { it.onSound = { peer, data, binary -> board.onMessage(peer, data, binary) }; _rtc.value = it } }

    val audio = CallAudio(context)

    private val net = object : CallNet {
        override suspend fun send(to: Party, signal: CallSignal, stored: Boolean) {
            line.phone?.let { return it.say(LinkMsg.CallOut(to.identity, to.room, signal, stored)) }
            engine.sendCall(to.identity, signal, stored, to.room?.let { servers.keysIn(it) } ?: identity.keys())
        }
        override suspend fun sayVoice(conversationId: String, tag: String, inside: Boolean) = servers.sayVoice(conversationId, tag, inside)
    }

    /** Whether another account on the same device is in a call. A phone has only one account. */
    @Volatile var elsewhere: () -> Boolean = { false }
    @Volatile var others: OtherDevices? = null

    private val core = CallCore(net, book, { peer, offerer, events -> rtc().open(peer, offerer, events) }, scope, SystemClock::now, onFinished = ::finished, elsewhere = { elsewhere() || others?.busy() != null })

    val state: StateFlow<CallState?> = core.state
    /** Calls and voice rooms that are on right now, by conversation. */
    val ongoing: StateFlow<Map<String, Ongoing>> = core.ongoing
    val busy: Boolean get() = state.value?.let { it.phase != CallPhase.ENDED } == true

    val board = SoundBoard(scope, library, settings, { state.value }) { peer, data, binary -> _rtc.value?.sound(peer, data, binary) }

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
            override suspend fun onSignal(from: IdentityW, signal: CallSignal) { if (others?.onSignal(from, signal) != false) core.onSignal(from, signal) }
        }
        servers.voice = object : VoiceLink {
            override suspend fun onVoice(conversationId: String, who: IdentityW, tag: String, inside: Boolean) { others?.onVoice(conversationId, who, tag, inside); core.onVoice(conversationId, who, tag, inside) }
            override suspend fun onProbe(serverId: String) { others?.onProbe(serverId); core.onProbe(serverId) }
        }
        scope.launch { state.collect(::follow) }
        scope.launch { state.collect(board::follow) }
        scope.launch { state.map { it?.live == true }.distinctUntilChanged().collectLatest { if (it) watch() } }
        scope.launch { settings.settings.collect { s -> _rtc.value?.quality = s.callQuality } }
    }

    // ───────────────────────── between our own devices ─────────────────────────

    /** On a linked computer: what the phone passes on. */
    suspend fun hear(from: IdentityW, signal: CallSignal) = core.onSignal(from, signal)
    suspend fun hearVoice(conversationId: String, who: IdentityW, tag: String, inside: Boolean) = core.onVoice(conversationId, who, tag, inside)
    suspend fun hearProbe(serverId: String) = core.onProbe(serverId)
    suspend fun taken(call: String) = core.taken(call)

    private fun ready() {
        if (elsewhere()) throw CallException("You're in a call on another account")
        others?.busy()?.let { throw CallException(it) }
    }

    // ───────────────────────── actions ─────────────────────────

    /** Calls, or joins what's already on. Needs the microphone permission, and the camera's for [video]. */
    suspend fun start(conversationId: String, video: Boolean) {
        ready()
        prepare()
        // Walking from one voice room into another call doesn't need a goodbye first.
        state.value?.takeIf { it.live && it.kind == CallKind.ROOM && it.conversationId != conversationId }?.let { core.hangUp() }
        core.start(conversationId, video)
    }

    suspend fun accept(camera: Boolean) {
        ready()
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

    /** How we reach other phones, as set by the user. Files travel the same way as calls. */
    fun setup(s: AppSettings) = IceSetup(s.stunServers, s.turnUrl, s.turnUser, turnPassword.value, s.hideAddress)

    suspend fun decline() = core.decline()
    suspend fun hangUp() = core.hangUp()
    suspend fun setMic(on: Boolean) = core.setMedia { it.copy(mic = on) }
    suspend fun setCamera(on: Boolean) = core.setMedia { it.copy(camera = on) }
    fun flipCamera() { _rtc.value?.flipCamera() }
    val hasCamera: Boolean get() = rtc().hasCamera

    /** Call only once a foreground service of the media projection type is running. */
    suspend fun startScreen(permission: ScreenGrant) {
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

    /** How every connection does right now. */
    suspend fun measured(): Map<String, Measured> = _rtc.value?.measure(adapt = false).orEmpty()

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
    suspend fun markSeen() { if (calls.observeUnseen().first() == 0) return; calls.markSeen(); line.phone?.tell(Act.CallsSeen) }
    suspend fun forget(id: String) { calls.delete(id); line.phone?.tell(Act.ForgetCall(id)) }
    suspend fun clearHistory() { calls.clear(); line.phone?.tell(Act.ClearCalls) }

    private suspend fun finished(r: CallRecord) {
        val missed = r.outcome == CallRecord.Outcome.MISSED
        // The phone rang too, and keeps the list of what was missed.
        if (missed && line.phone != null) { _missed.tryEmit(r); return }
        val row = CallEntity(r.call, r.conversationId, r.callerId, r.incoming, r.video, r.outcome.name, r.startedAt, r.durationMs, !missed)
        if (calls.insert(row) == -1L) return
        line.phone?.let { return it.tell(Act.Called(r.call, r.conversationId, r.callerId, r.incoming, r.video, r.outcome.name, r.startedAt, r.durationMs, describe(r))) }
        engine.noteCall(r.conversationId, describe(r), missed)
        if (missed) _missed.tryEmit(r)
    }

    /** A call that was made on a linked computer. */
    suspend fun note(c: Act.Called) {
        if (calls.insert(CallEntity(c.call, c.conversation, c.caller, c.incoming, c.video, c.outcome, c.startedAt, c.duration, true)) != -1L) engine.noteCall(c.conversation, c.text, false)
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
