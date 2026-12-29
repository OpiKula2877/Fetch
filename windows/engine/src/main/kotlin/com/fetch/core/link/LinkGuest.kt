package com.fetch.core.link

import android.content.Context
import com.fetch.core.call.CallManager
import com.fetch.core.call.CallPhase
import com.fetch.core.call.FileShare
import com.fetch.core.call.OtherDevices
import com.fetch.core.call.OwnDevices
import com.fetch.core.call.Party
import com.fetch.core.call.RtcPipes
import com.fetch.core.crypto.b64
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import com.fetch.core.crypto.unb64
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.KeyVault
import com.fetch.core.data.LinkCopy
import com.fetch.core.data.Notifier
import com.fetch.core.data.Phone
import com.fetch.core.data.PhoneLine
import com.fetch.core.data.UpdateRepository
import com.fetch.core.data.engine.FetchException
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.data.engine.Transport
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.LinkTables
import com.fetch.core.database.LinkWaitingEntity
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.LookCode
import com.fetch.core.nostr.Filter
import com.fetch.core.nostr.NostrEvent
import com.fetch.core.protocol.Act
import com.fetch.core.protocol.CallSignal
import com.fetch.core.protocol.Envelope
import com.fetch.core.protocol.Frame
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.LinkCode
import com.fetch.core.protocol.LinkCodec
import com.fetch.core.protocol.LinkMsg
import com.fetch.core.protocol.LocalKeys
import com.fetch.core.protocol.PeerSignal
import com.fetch.core.protocol.PrefsW
import com.fetch.core.protocol.ProfileW
import com.fetch.core.protocol.WireJson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import java.io.IOException
import javax.inject.Singleton

/** How the phone behind a linked account is doing. */
data class PhoneState(
    val linked: Boolean = false, val name: String = "", val there: Boolean = false, val lastSeen: Long = 0,
    /** Older messages that are still on their way here. Null once everything is. */
    val left: Long? = null,
    /** Things done here that the phone hasn't done yet. */
    val waiting: Int = 0,
)

/** Becoming a phone's computer, step by step. */
sealed interface Joining {
    data object Idle : Joining
    /** [code] stands on the screen until [until], then another one takes its place. */
    data class Showing(val code: String, val until: Long) : Joining
    /** A phone has read the code and asks its user. */
    data class Asked(val phone: String) : Joining
    data object Copying : Joining
    data object Linked : Joining
}

/**
 * The computer's side of an account that lives on a phone. Shows a copy of it, and has the phone do whatever changes
 * something. The keys here open nothing but the line to that phone.
 */
@Singleton
class LinkGuest @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: FetchDatabase,
    private val vault: KeyVault,
    private val engine: MessagingEngine,
    private val identity: IdentityRepository,
    private val settings: SettingsStore,
    private val copy: LinkCopy,
    private val calls: CallManager,
    private val files: FileShare,
    private val updates: UpdateRepository,
    private val notifier: Notifier,
    private val line: PhoneLine,
) : Phone {
    // What is cut short by closing the account is no news.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1) + CoroutineExceptionHandler { _, _ -> })
    private val dao = db.link()
    private val pipes = lazy { RtcPipes(context) }

    private var keys: LocalKeys = stored() ?: LinkCode.keys()
    @Volatile private var phone: IdentityW? = null
    @Volatile private var road: LinkRoad? = null

    private val _state = MutableStateFlow(PhoneState(linked = identity.linked))
    val state: StateFlow<PhoneState> = _state.asStateFlow()
    private val _joining = MutableStateFlow<Joining>(Joining.Idle)
    val joining: StateFlow<Joining> = _joining.asStateFlow()
    private val _gone = MutableStateFlow(false)
    /** The phone has let go of this computer: its copy has to be erased. */
    val gone: StateFlow<Boolean> = _gone.asStateFlow()

    /** Where a phone that has read the code will look for us. */
    var meeting: List<String>? = null

    private val there: Boolean get() = _state.value.there

    init { if (identity.linked) line.phone = this }

    private fun now() = System.currentTimeMillis()

    private fun stored(): LocalKeys? {
        fun key(n: String) = vault.getString(n)?.unb64()
        return LinkCode.keysOf(key(SIGN) ?: return null, key(DH) ?: return null, key(INBOX) ?: return null)
    }

    private fun roadTo(who: IdentityW) = LinkRoad(
        scope, true, { piece, stored -> engine.sendPiece(who, piece, stored, keys) },
        { offerer, events -> pipes.value.ice = calls.setup(settings.current()).copy(relayOnly = false); pipes.value.open(offerer, events) },
    ) { hear(it) }

    // ───────────────────────── becoming one ─────────────────────────

    private var offering: Job? = null
    private var listening: Job? = null
    private val stranger = LinkCodec.Joiner()

    /** Shows codes until a phone has read one, or [stop]. */
    fun offer() {
        if (offering?.isActive == true || identity.hasIdentity) return
        offering = scope.launch {
            engine.pool.start(meeting ?: settings.current().relays)
            while (true) {
                val nonce = LinkCode.nonce()
                val code = LinkCode.of(keys.identity, nonce)
                val door = LinkCode.meeting(code)
                engine.pool.subscribe(DOOR, listOf(Filter(kinds = KINDS, pTags = listOf(door.identity.inbox, keys.identity.inbox), since = now() / 1000 - 1_200)))
                val card = LinkMsg.Card(keys.identity, nonce, computer(), system())
                listening?.cancel()
                listening = scope.launch { engine.pool.events.collect { e -> runCatching { onDoor(e.event, door, card) } } }
                _joining.value = Joining.Showing(code, now() + LinkCode.VALID)
                delay(LinkCode.VALID)
                // Somebody is looking at the question on the phone right now.
                while (_joining.value !is Joining.Showing) delay(1_000)
            }
        }
    }

    fun stop() {
        if (identity.linked) return
        offering?.cancel(); listening?.cancel()
        road?.close(); road = null; phone = null
        engine.pool.unsubscribe(DOOR)
        engine.pool.stop()
        _joining.value = Joining.Idle
    }

    private suspend fun onDoor(e: NostrEvent, door: LocalKeys, card: LinkMsg.Card) {
        val to = e.tag("p")
        val opened = Envelope.open(if (to == door.identity.inbox) door else if (to == keys.identity.inbox) keys else return, e.content)
        val piece = (opened.frame as? Frame.Link)?.data ?: return
        val from = opened.from
        if (phone != null) { if (phone == from) road?.onPiece(piece); return }
        when (val m = stranger.add(piece)?.let(LinkCodec::unpack) ?: return) {
            is LinkMsg.Knock -> {
                knocked[from.sign] = m.name
                LinkCodec.cut(LinkCodec.pack(card), LinkCodec.RELAY_PIECE).forEach { engine.sendPiece(from, it, keys = keys) }
                _joining.value = Joining.Asked(m.name.take(40))
                asking?.cancel()
                // Turned down there, or forgotten: the code is still good.
                asking = scope.launch { delay(90_000); (_joining.value as? Joining.Asked)?.let { _joining.value = Joining.Showing(LinkCode.of(keys.identity, card.nonce), now() + 60_000) } }
            }
            is LinkMsg.Welcome -> if (from.sign in knocked) welcome(from, m)
            else -> Unit
        }
    }

    private var asking: Job? = null
    private val knocked = HashMap<String, String>()

    private suspend fun welcome(from: IdentityW, m: LinkMsg.Welcome) {
        asking?.cancel(); offering?.cancel()
        phone = from
        val name = knocked[from.sign].orEmpty()
        _state.update { it.copy(name = name) }
        relays = m.relays
        engine.pool.setRelays((m.relays + (meeting ?: settings.current().relays)).distinct())
        val r = roadTo(from)
        road = r
        _joining.value = Joining.Copying
        r.connect()
        // Only what the phone says about the account makes it one. Until then nothing is kept.
        scope.launch { while (!identity.linked && road === r) { r.send(hello()); delay(3_000) } }
    }

    private var relays: List<String> = emptyList()

    private suspend fun become(m: LinkMsg.Me) {
        val who = phone ?: return
        vault.putString(SIGN, keys.signPrivate.b64())
        vault.putString(DH, keys.dhPrivate.b64())
        vault.putString(INBOX, keys.inboxPrivate.b64())
        dao.setState(NAME, _state.value.name)
        dao.setState(RELAYS, relays.joinToString("\n"))
        val look = LookCode.read(m.look)
        suspend fun dress() = look == null || try { settings.update { look.on(it) }; true } catch (_: IOException) { false }
        if (!dress()) scope.launch { do delay(3_000) while (!dress()) }
        line.phone = this
        identity.link(who)
        // The account is here from now on. What couldn't be kept comes again with the phone's next answer.
        try { mirror(m) } catch (e: CancellationException) { throw e } catch (_: Exception) {}
        _state.update { it.copy(linked = true, left = 0, there = true, lastSeen = now()) }
        start()
        // Not a moment without anybody listening: what gets lost then isn't said again.
        val door = listening
        scope.launch { delay(3_000); door?.cancel(); engine.pool.unsubscribe(DOOR) }
        _joining.value = Joining.Linked
    }

    private fun computer() = System.getenv("COMPUTERNAME")?.takeIf { it.isNotBlank() } ?: "Computer"
    private fun system() = System.getProperty("os.name").orEmpty().ifEmpty { "Windows" }

    // ───────────────────────── being one ─────────────────────────

    private var started = false
    private var seq = MutableStateFlow(-1L)
    private var back = ""
    private var mark = ""
    @Volatile private var active = false
    @Volatile private var phoneBusy = false

    /** In a call here. While it only rings, any device can still take it. */
    private val busy: Boolean get() = calls.state.value?.let { it.phase != CallPhase.INCOMING && it.phase != CallPhase.ENDED } == true

    fun start() {
        scope.launch {
            if (started || !identity.linked) return@launch
            started = true
            // The window may have come up before there was a phone to tell.
            if (engine.inForeground) active = true
            val who = identity.me
            phone = who
            val r = road ?: roadTo(who).also { road = it }
            seq.value = dao.state(SEQ)?.toLongOrNull() ?: -1
            back = dao.state(BACK).orEmpty()
            mark = dao.state(MARK).orEmpty()
            dao.state(VERSIONS)?.substringAfter('|')?.let { phoneVersion.value = it }
            val last = dao.state(SEEN)?.toLongOrNull() ?: now()
            _state.update { it.copy(name = dao.state(NAME).orEmpty(), lastSeen = maxOf(it.lastSeen, last), left = if (back == LinkCopy.DONE) null else dao.state(LEFT)?.toLongOrNull() ?: 0) }
            calls.others = others
            files.own = own
            line.farewell = { r.send(LinkMsg.Do(MessagingEngine.newId(), Act.Bye), stored = true) }
            launch(start = CoroutineStart.UNDISPATCHED) { engine.pool.events.collect { e -> runCatching { onEvent(e.event) } } }
            engine.pool.start(throughRelays(settings.current().relays))
            engine.pool.subscribe(LINE, listOf(Filter(kinds = KINDS, pTags = listOf(keys.identity.inbox), since = last / 1000 - 2 * 86_400 - Transport.JITTER_SECONDS)))
            launch { settings.settings.map { it.relays }.distinctUntilChanged().collect { engine.pool.setRelays(throughRelays(it)) } }
            launch { greet() }
            launch { engine.connected.collect { if (it) wake.trySend(Unit) } }
            launch { pull() }
            launch { deliver() }
            launch { dao.observeWaiting().map { it.size }.distinctUntilChanged().collect { n -> _state.update { it.copy(waiting = n) } } }
            launch { calls.state.map { busy }.distinctUntilChanged().collect { wake.trySend(Unit) } }
            launch { combine(identity.identity, settings.settings, calls.turnPassword) { _, _, _ -> }.collectLatest { delay(300); notice() } }
        }
    }

    /** The phone's relays stay in use until it has taken over the ones set here. */
    private suspend fun throughRelays(own: List<String>) = (own + dao.state(RELAYS)?.split('\n').orEmpty()).filter { it.isNotBlank() }.distinct()

    fun close() {
        runBlocking { withTimeoutOrNull(2_000) { road?.end() } }
        scope.cancel()
        if (pipes.isInitialized()) runCatching { pipes.value.dispose() }
    }

    private suspend fun onEvent(e: NostrEvent) {
        if (e.tag("p") != keys.identity.inbox) return
        val opened = Envelope.open(keys, e.content)
        if (opened.from.sign != phone?.sign) return
        (opened.frame as? Frame.Link)?.let { road?.onPiece(it.data) }
    }

    private suspend fun hear(m: LinkMsg) {
        when (m) {
            is LinkMsg.Me -> if (identity.linked) mirror(m) else become(m)
            is LinkMsg.Here -> onHere(m)
            is LinkMsg.Removed -> if (identity.linked) _gone.value = true
            is LinkMsg.Rows -> rows.trySend(m)
            is LinkMsg.Loaded -> loads.remove(m.ask)?.complete(m.data)
            is LinkMsg.Done -> answers[m.id]?.complete(m)
            is LinkMsg.News -> scope.launch { onNews(m) }
            is LinkMsg.Peer -> files.hear(m.with ?: identity.me, m.signal)
            // Whoever sits here talks in another account: the phone goes on ringing, this one doesn't start.
            is LinkMsg.CallIn -> if (m.signal !is CallSignal.Ring || !calls.elsewhere()) scope.launch { runCatching { calls.hear(m.from, m.signal) } }
            is LinkMsg.VoiceIn -> scope.launch { runCatching { calls.hearVoice(m.conversation, m.who, m.tag, m.inside) } }
            is LinkMsg.Probe -> scope.launch { runCatching { calls.hearProbe(m.server) } }
            is LinkMsg.Taken -> scope.launch { runCatching { calls.taken(m.call) } }
            else -> Unit
        }
    }

    // ── being there ──

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val heard = MutableStateFlow(0L)

    private fun hello() = LinkMsg.Hello(updates.installed, mark, active, busy, fresh = !there)

    private suspend fun greet() {
        while (true) {
            // Right after the start nothing leaves yet, and the wait for an answer would be for nothing.
            withTimeoutOrNull(ANSWER) { engine.connected.first { it } }
            val asked = now()
            road?.send(hello())
            // Twice without an answer, and it isn't there.
            val answered = withTimeoutOrNull(ANSWER) { heard.first { it >= asked } } != null ||
                run { road?.send(hello()); withTimeoutOrNull(ANSWER) { heard.first { it >= asked } } != null }
            if (!answered && there) { _state.update { it.copy(there = false) }; _online.value = emptyMap(); phoneBusy = false }
            withTimeoutOrNull(if (!answered) AWAY else if (active || busy) OFTEN else SELDOM) { wake.receive() }
            // Several things change at once when a call begins.
            delay(150)
        }
    }

    private suspend fun onHere(m: LinkMsg.Here) {
        val was = there
        heard.value = now()
        phoneBusy = m.busy
        if (m.version.isNotEmpty()) phoneVersion.value = m.version
        engine.showTyping(m.typing)
        m.online?.let { all -> _online.value = all.mapValues { it.value.toSet() } }
        _state.update { it.copy(there = true, lastSeen = now()) }
        if (!identity.linked) return
        if (!was || now() - noted > 60_000) { noted = now(); dao.setState(SEEN, now().toString()) }
        if (!was) { files.again(); if (active) road?.connect() }
    }
    private var noted = 0L

    private val _online = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    override val online: Flow<Map<String, Set<String>>> = _online

    override fun active(on: Boolean) {
        if (active == on) return
        active = on
        if (on) road?.connect()
        wake.trySend(Unit)
    }

    // ── the copy ──

    private val rows = Channel<LinkMsg.Rows>(Channel.UNLIMITED)
    private val again = LinkedHashSet<String>()
    private val phoneVersion = MutableStateFlow("")
    override val version: String get() = phoneVersion.value

    /**
     * Whoever has the older Fetch passes over what it doesn't know. So after an update on either side everything that
     * came with newer versions is copied once more.
     */
    private suspend fun catchUp() {
        val now = "${updates.installed}|${version.ifEmpty { return }}"
        if (dao.state(VERSIONS) == now) return
        val from = LinkTables.PARTS.indexOfFirst { it.name == "stories" }
        // Still in the middle of the first copy, it gets there anyway.
        if (back == LinkCopy.DONE || (back.substringBefore(':').toIntOrNull() ?: 0) > from) {
            back = "$from:${Long.MAX_VALUE}"
            dao.setState(BACK, back)
        }
        dao.setState(VERSIONS, now)
    }

    private suspend fun pull() {
        var ask = now()
        while (true) {
            _state.first { it.there }
            catchUp()
            val knew = version
            ask++
            val lost = again.toList()
            val question = LinkMsg.Pull(ask, seq.value, back, lost)
            var answer: LinkMsg.Rows? = null
            // The same question again changes nothing, should the answer be on its way.
            while (answer == null) {
                _state.first { it.there }
                road?.send(question)
                answer = withTimeoutOrNull(if (back == LinkCopy.DONE) 40_000 else 20_000) { var r = rows.receive(); while (r.ask != ask) r = rows.receive(); r }
                if (answer == null && (again.size != lost.size || version != knew)) break
            }
            val r = answer ?: continue
            val taken = try {
                copy.take(r.data, mapOf(SEQ to r.seq.toString(), BACK to r.back, LEFT to r.left.toString()))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { delay(5_000); continue }
            again -= lost.toSet()
            seq.value = r.seq
            back = r.back
            _state.update { it.copy(left = if (r.back == LinkCopy.DONE) null else r.left) }
            scope.launch { pictures(taken) }
            engine.activeConversation?.let { open -> if (taken.any { it.part.name == "messages" && it["conversationId"] == open }) scope.launch { engine.markRead(open) } }
        }
    }

    private suspend fun pictures(taken: List<com.fetch.core.database.LinkRow>) = copy.missing(taken).forEach { (conversation, kind, value) -> load(kind, conversation)?.let { copy.fill(conversation, kind, value, it) } }

    private val loads = ConcurrentHashMap<Long, CompletableDeferred<ByteArray?>>()
    private var loadNumber = now()

    override suspend fun load(kind: String, id: String): ByteArray? {
        if (!there) return null
        val n = synchronized(loads) { ++loadNumber }
        val d = CompletableDeferred<ByteArray?>()
        loads[n] = d
        return try {
            withTimeoutOrNull(60_000) {
                repeat(3) { road?.send(LinkMsg.Want(n, kind, id)); withTimeoutOrNull(20_000) { d.await(); true }?.let { return@withTimeoutOrNull d.await() } }
                null
            }
        } finally { loads.remove(n) }
    }

    // ── doing things ──

    private val answers = ConcurrentHashMap<String, CompletableDeferred<LinkMsg.Done>>()
    private val more = Channel<Unit>(Channel.CONFLATED)

    override suspend fun ask(act: Act): String {
        if (!there) throw FetchException(OFFLINE)
        // Somebody waits for this, and relays let only so much through at once.
        road?.connect()
        val done = withTimeoutOrNull(60_000) { carry(MessagingEngine.newId(), act) { there } } ?: throw FetchException(if (there) "Your phone didn't answer. See whether it worked." else OFFLINE)
        done.error?.let { throw FetchException(it) }
        // What comes next on the screen expects to find it.
        withTimeoutOrNull(15_000) { seq.first { it >= done.seq } }
        return done.value
    }

    /** Asks until there is an answer. The phone does it once, however often it is asked. */
    private suspend fun carry(id: String, act: Act, go: () -> Boolean): LinkMsg.Done? {
        val d = CompletableDeferred<LinkMsg.Done>()
        answers[id] = d
        try {
            while (go()) {
                road?.send(LinkMsg.Do(id, act))
                withTimeoutOrNull(6_000) { d.await() }?.let { return it }
                // No answer: find out whether anybody is there at all.
                wake.trySend(Unit)
            }
            return null
        } finally { answers.remove(id) }
    }

    override suspend fun tell(act: Act, message: String?) {
        dao.wait(LinkWaitingEntity(id = MessagingEngine.newId(), actJson = WireJson.encodeToString(Act.serializer(), act), messageId = message, createdAt = now()))
        more.trySend(Unit)
    }

    override fun say(m: LinkMsg) { if (there) scope.launch { road?.send(m) } }

    /** One after another, in the order they were done here. */
    private suspend fun deliver() {
        while (true) {
            val w = dao.waiting().firstOrNull()
            if (w == null) { more.receive(); continue }
            _state.first { it.there }
            val act = runCatching { WireJson.decodeFromString(Act.serializer(), w.actJson) }.getOrNull()
            if (act == null) { dao.dropWaiting(w.id); continue }
            if (active) road?.connect()
            val done = carry(w.id, act) { there } ?: continue
            if (done.error != null) {
                w.messageId?.let { engine.failed(it) }
                engine.showError(done.error!!)
                // Shown here as done, but it isn't: back to how it really is.
                again += touched(act)
            }
            dao.dropWaiting(w.id)
            // What the phone said about the account in the meantime was passed over; greeting it brings that again.
            if (act.aboutMe()) wake.trySend(Unit)
        }
    }

    private fun touched(a: Act): List<String> {
        fun row(part: String, vararg key: String) = (listOf(part) + key).joinToString(LinkTables.SEP.toString())
        return when (a) {
            is Act.Edit -> listOf(row("messages", a.message))
            is Act.DeleteForAll -> listOf(row("messages", a.message))
            is Act.DeleteForMe -> listOf(row("messages", a.message))
            is Act.React -> listOf(row("reactions", a.message, identity.me.sign, a.emoji))
            is Act.Mute -> listOf(row("conversations", a.conversation))
            is Act.Pin -> listOf(row("conversations", a.conversation))
            is Act.Background -> listOf(row("conversations", a.conversation))
            is Act.UseShared -> listOf(row("conversations", a.conversation))
            is Act.DeleteChat -> listOf(row("conversations", a.conversation))
            is Act.Verified -> listOf(row("contacts", a.id))
            is Act.Nickname -> listOf(row("contacts", a.id))
            is Act.Notify -> listOf(row("servers", a.server))
            is Act.Later -> listOf(row("scheduled", a.id))
            is Act.DropLater -> listOf(row("scheduled", a.id))
            is Act.DropSticker -> listOf(row("stickers", a.id))
            is Act.Favourite -> listOf(row("stickers", a.id))
            is Act.DropClip -> listOf(row("clips", a.id))
            is Act.RenameClip -> listOf(row("clips", a.id))
            is Act.ForgetCall -> listOf(row("calls", a.id))
            is Act.PostStory -> listOf(row("stories", a.story.id))
            is Act.LikeStory -> listOf(row("stories", a.id))
            is Act.Comment -> listOf(row("story_notes", a.id))
            is Act.DropComment -> listOf(row("story_notes", a.id))
            else -> emptyList()
        }
    }

    // ── what the account is ──

    private val mirroring = Mutex()

    private class Mine(val profile: ProfileW, val banner: ByteArray?, val motion: ByteArray?, val status: String, val password: String, val prefs: PrefsW) {
        fun hash(vararg parts: Any?) = sha256(parts.joinToString("|") { p -> when (p) { is ByteArray -> sha256(p).toHex(); null -> "-"; else -> p.toString() } }.toByteArray()).toHex().take(16)
        val looks get() = hash(WireJson.encodeToString(ProfileW.serializer(), profile))
        val pictures get() = hash(banner, motion)
        fun print() = listOf(looks, pictures, hash(status), hash(password), hash(WireJson.encodeToString(PrefsW.serializer(), prefs)))
    }

    private suspend fun mine(): Mine? = identity.identity.value?.let { id ->
        Mine(identity.profileW(), id.profile.banner, id.profile.motion, id.profile.status.name, id.contactPassword, settings.current().shared(calls.turnPassword.value))
    }

    /** Takes over what the phone says, unless something set here is still on its way there. */
    private suspend fun mirror(m: LinkMsg.Me) = mirroring.withLock {
        // The same may come several times while the first is still being taken over.
        if (m.mark == mark) return@withLock
        // A change made here a moment ago comes first, or it would be written over before anybody noticed it.
        noticeNow()
        if (dao.waiting().any { w -> runCatching { WireJson.decodeFromString(Act.serializer(), w.actJson) }.getOrNull().aboutMe() }) return@withLock
        val before = settings.current().shared(calls.turnPassword.value)
        withContext(Dispatchers.IO) {
            identity.mirror(m.profile, m.status, m.banner, m.motion, m.password)
            if (calls.turnPassword.value != m.prefs.turnPassword) calls.setTurnPassword(m.prefs.turnPassword)
        }
        var changed = false
        settings.update { s -> changed = identity.linked && s.shared(before.turnPassword) != before; if (changed) s else s.with(m.prefs) }
        dao.setState(RELAYS, m.prefs.relays.joinToString("\n"))
        engine.pool.setRelays(throughRelays(m.prefs.relays))
        // What was set in this very moment stays, and differs from the print, so the phone gets it next.
        mine()?.let { dao.setState(PRINT, it.print().let { p -> if (changed) p.dropLast(1) + "changed" else p }.joinToString(",")) }
        if (changed) scope.launch { notice() }
        mark = m.mark
        dao.setState(MARK, mark)
        wake.trySend(Unit)
    }

    /** Something about the account was set on this computer: the phone gets it. */
    private suspend fun notice() = mirroring.withLock { noticeNow() }

    private fun Act?.aboutMe() = this is Act.Profile || this is Act.Status || this is Act.Password || this is Act.Prefs

    private suspend fun noticeNow() {
        val last = dao.state(PRINT)?.split(',')?.takeIf { it.size == 5 } ?: return
        val m = mine() ?: return
        val now = m.print()
        if (now == last) return
        if (now[0] != last[0] || now[1] != last[1]) (now[1] != last[1]).let { heavy -> tell(Act.Profile(m.profile, if (heavy) m.banner else null, if (heavy) m.motion else null, heavy)) }
        if (now[2] != last[2]) tell(Act.Status(m.status))
        if (now[3] != last[3]) tell(Act.Password(m.password))
        if (now[4] != last[4]) tell(Act.Prefs(m.prefs))
        dao.setState(PRINT, now.joinToString(","))
    }

    // ── news ──

    private suspend fun onNews(n: LinkMsg.News) {
        when (n.kind) {
            LinkMsg.News.Kind.SEEN -> return n.story.let { if (it != null) notifier.cancelStory(it, n.heart) else notifier.cancel(n.id) }
            LinkMsg.News.Kind.SERVER_SEEN -> return notifier.cancelServer(n.id)
            else -> Unit
        }
        val s = settings.current()
        if (!s.notificationsEnabled) return
        when (n.kind) {
            LinkMsg.News.Kind.MESSAGE -> if (engine.activeConversation != n.id) {
                val c = db.conversations().get(n.id)
                val picture = c?.avatar ?: c?.peerId?.let { db.contacts().get(it)?.avatar }
                notifier.message(n.id, n.title, if (s.notificationPreview) n.text else "New message", picture, n.thread)
            }
            LinkMsg.News.Kind.CONTACT -> notifier.contactRequest(n.id, n.title)
            LinkMsg.News.Kind.JOIN -> notifier.joinRequest(n.id, n.title, n.text)
            LinkMsg.News.Kind.SERVER -> notifier.serverNews(n.id, n.title, n.text)
            LinkMsg.News.Kind.STORY -> (n.story ?: n.id).let { if (engine.reading != it to n.heart) notifier.story(it, n.title, if (s.notificationPreview) n.text else "Open Fetch to see it", n.heart) }
            else -> Unit
        }
    }

    // ── calls and files ──

    private val others = object : OtherDevices {
        override fun busy(): String? = if (!there) OFFLINE else if (phoneBusy) "You're in a call on another device" else null
        override suspend fun onSignal(from: IdentityW, signal: CallSignal) = true
        override suspend fun onVoice(conversationId: String, who: IdentityW, tag: String, inside: Boolean) = Unit
        override suspend fun onProbe(serverId: String) = Unit
    }

    private val own = object : OwnDevices {
        override val here: List<Party> get() = if (there) listOf(Party(identity.me, "your phone", null)) else emptyList()
        override suspend fun send(to: Party, signal: PeerSignal): Boolean {
            road?.send(if (to.id == identity.me.sign) LinkMsg.Peer(signal) else LinkMsg.Peer(signal, to.identity, to.room))
            return true
        }
        override suspend fun pass(from: IdentityW, signal: PeerSignal) = Unit
    }

    companion object {
        const val OFFLINE = "Your phone is offline"
        private const val SIGN = "link_sign"
        private const val DH = "link_dh"
        private const val INBOX = "link_inbox"
        private const val SEQ = "seq"
        private const val BACK = "back"
        private const val LEFT = "left"
        private const val MARK = "mark"
        private const val VERSIONS = "versions"
        private const val PRINT = "print"
        private const val NAME = "name"
        private const val RELAYS = "relays"
        private const val SEEN = "seen"
        private const val DOOR = "fetch-door"
        private const val LINE = "fetch-line"
        private val KINDS = listOf(NostrEvent.KIND_WRAP, Transport.KIND_FLEETING)
        private const val ANSWER = 9_000L
        private const val OFTEN = 30_000L
        private const val SELDOM = 150_000L
        private const val AWAY = 15_000L
    }
}
