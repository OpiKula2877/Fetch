package com.fetch.core.link

import android.content.Context
import com.fetch.core.call.CallManager
import com.fetch.core.call.CallPhase
import com.fetch.core.call.EndReason
import com.fetch.core.call.FileShare
import com.fetch.core.call.OtherDevices
import com.fetch.core.call.OwnDevices
import com.fetch.core.call.Party
import com.fetch.core.call.RtcPipes
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.LibraryRepository
import com.fetch.core.data.LinkCopy
import com.fetch.core.data.LocalIdentity
import com.fetch.core.data.PhoneLine
import com.fetch.core.data.UpdateRepository
import com.fetch.core.data.engine.ComputerLink
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.data.engine.ServerEngine
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.LinkDoneEntity
import com.fetch.core.database.LinkedComputerEntity
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.AppSettings
import com.fetch.core.model.LookCode
import com.fetch.core.protocol.Act
import com.fetch.core.protocol.CallSignal
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.LinkCode
import com.fetch.core.protocol.LinkCodec
import com.fetch.core.protocol.LinkMsg
import com.fetch.core.protocol.PeerSignal
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** A computer that shows this account. */
data class LinkedComputer(val id: String, val name: String, val system: String, val version: String, val addedAt: Long, val lastSeen: Long, val there: Boolean, val direct: Boolean)

/** Linking a new computer, step by step. */
sealed interface Linking {
    data object Idle : Linking
    data object Looking : Linking
    /** Found, and waiting for the user to say yes. */
    data class Found(val name: String, val system: String) : Linking
    data object Joining : Linking
    data class Done(val name: String) : Linking
    data class Failed(val why: String) : Linking
}

/**
 * The phone's side of linked computers: gives them their copy, does what they ask for and passes calls and files on.
 * It listens only to computers the user has linked, and they get neither keys nor the state of encrypted chats.
 */
@Singleton
class LinkHost @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: FetchDatabase,
    private val engine: MessagingEngine,
    private val servers: ServerEngine,
    private val identity: IdentityRepository,
    private val settings: SettingsStore,
    private val library: LibraryRepository,
    private val copy: LinkCopy,
    private val calls: CallManager,
    private val files: FileShare,
    private val acts: LinkActs,
    private val updates: UpdateRepository,
    private val line: PhoneLine,
) {
    // Whatever goes wrong with a computer must not take the phone's app down.
    private val calm = CoroutineExceptionHandler { _, _ -> }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1) + calm)
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO + calm)
    private val dao = db.link()
    private val pipes = lazy { RtcPipes(context) }

    private inner class Computer(val row: LinkedComputerEntity) {
        val who = IdentityW(row.id, row.dhKey, row.inboxKey)
        val road = LinkRoad(scope, false, { piece, stored -> engine.sendPiece(who, piece, stored) }, { offerer, events -> direct(); pipes.value.open(offerer, events) }) { hear(this, it) }
        @Volatile var heard = 0L
        @Volatile var active = false
        @Volatile var busy = false
        @Volatile var mark = ""
        @Volatile var version = row.version
        var noted = 0L
        var pull: Job? = null
        var asked = 0L
        val there: Boolean get() = now() - heard < if (active || busy) GONE else GONE_IDLE
        fun tell(m: LinkMsg) { scope.launch { road.send(m) } }
    }

    /** Our own devices may know each other's address, also when others may not. */
    private suspend fun direct() { pipes.value.ice = calls.setup(settings.current()).copy(relayOnly = false) }

    private val computers = ConcurrentHashMap<String, Computer>()
    private val removed = ConcurrentHashMap<String, LinkedComputerEntity>()
    private val present: List<Computer> get() = computers.values.filter { it.there }
    private val changed = MutableStateFlow(0)
    private var started = false

    /** What this phone is called on the computer. */
    var name = "Phone"
    /** Where a computer that knows nothing yet can be met. */
    var meeting: List<String> = AppSettings.DEFAULT_RELAYS

    val linked: Flow<List<LinkedComputer>> = combine(dao.observeComputers(), changed) { rows, _ ->
        rows.map { r -> val c = computers[r.id]; LinkedComputer(r.id, r.name, r.system, c?.version ?: r.version, r.addedAt, maxOf(r.lastSeen, c?.heard ?: 0), c?.there == true, c?.road?.direct?.value == true) }
    }.distinctUntilChanged()

    private fun now() = System.currentTimeMillis()

    // ───────────────────────── life ─────────────────────────

    fun start() {
        scope.launch {
            if (started || !identity.hasIdentity || identity.linked) return@launch
            started = true
            // After going back to a backup the computers are ahead of us, and their numbers mean nothing here.
            if (identity.takeUnlinked()) { dao.removeAll(now()); dao.dropChanges() }
            dao.computers().forEach { if (it.removedAt == null) computers[it.id] = Computer(it) else removed[it.id] = it }
            engine.computers = object : ComputerLink { override fun onPiece(from: IdentityW, data: ByteArray) { scope.launch { runCatching { receive(from, data) } } } }
            line.news = { n -> present.forEach { it.tell(n) } }
            line.farewell = { computers.values.map { c -> work.launch { c.road.send(LinkMsg.Removed, stored = true) } }.joinAll() }
            calls.others = others
            files.own = own
            launch { combine(identity.identity, settings.settings, calls.turnPassword) { id, s, turn -> id?.let { about(it, s, turn) } }.collect { if (it != null) tellAbout(it) } }
            launch { engine.typing.collect { busyNow(online = false) } }
            launch { servers.online.collect { busyNow(online = true) } }
            launch { calls.state.map { it?.call to it?.phase }.distinctUntilChanged().collect { (call, phase) -> onOwnCall(call, phase) } }
            launch { while (true) { if (seenThere.isEmpty()) stir.receive() else delay(LOOK); lookAround() } }
            launch { while (true) { runCatching { dao.pruneDone(now() - 60L * 86_400_000) }; delay(86_400_000) } }
        }
    }

    fun close() {
        runBlocking { withTimeoutOrNull(2_000) { computers.values.forEach { it.road.end() } } }
        scope.cancel()
        work.cancel()
        if (pipes.isInitialized()) runCatching { pipes.value.dispose() }
    }

    private var seenThere: Set<String> = emptySet()
    /** A computer said something. Without one there is nothing to look after. */
    private val stir = Channel<Unit>(Channel.CONFLATED)

    /** Notices who came and who went without a word. */
    private suspend fun lookAround() {
        val here = present.mapTo(HashSet()) { it.row.id }
        (seenThere - here).forEach { id -> owners.values.removeAll { it.id == id }; computers[id]?.let { it.active = false; it.busy = false; it.pull?.cancel(); it.road.close() } }
        if (here != seenThere) { seenThere = here; changed.value++ }
        engine.setElsewhere(present.any { it.active })
        // Somebody may go on writing for a long time without anything changing.
        if (engine.typing.first().isNotEmpty()) busyNow(online = false)
    }

    // ───────────────────────── linking ─────────────────────────

    private val _linking = MutableStateFlow<Linking>(Linking.Idle)
    val linking: StateFlow<Linking> = _linking.asStateFlow()
    private var search: Job? = null
    private var wanted: String? = null
    private var found: LinkMsg.Card? = null
    private val stranger = LinkCodec.Joiner()

    /** [code] as it stands on the computer's screen, or what its picture says. */
    fun look(code: String) {
        search?.cancel()
        if (!LinkCode.looksRight(code)) { _linking.value = Linking.Failed("That isn't a code from Fetch on a computer"); return }
        _linking.value = Linking.Looking
        search = scope.launch {
            found = null
            wanted = code
            relays(also = meeting)
            val there = LinkCode.meeting(code).identity
            val knock = LinkCodec.pack(LinkMsg.Knock(name))
            repeat(20) {
                LinkCodec.cut(knock, LinkCodec.RELAY_PIECE).forEach { engine.sendPiece(there, it) }
                delay(3_000)
            }
            wanted = null
            relays()
            _linking.value = Linking.Failed("Couldn't find that computer. Is the code still on its screen?")
        }
    }

    /** The user has seen the name of the computer and wants it. */
    fun confirm() {
        val card = found ?: return
        search?.cancel()
        _linking.value = Linking.Joining
        search = scope.launch {
            val row = LinkedComputerEntity(card.identity.sign, card.identity.dh, card.identity.inbox, card.name.take(60), card.system.take(60), "", now(), now())
            removed.remove(row.id)
            dao.put(row)
            val c = Computer(row)
            computers[row.id] = c
            // The computer can't make them itself, and without them its list of sounds would be empty.
            work.launch { runCatching { library.makeOwn() } }
            val welcome = LinkMsg.Welcome(settings.current().relays)
            c.road.send(welcome, stored = true)
            var tries = 0
            while (c.heard == 0L && tries++ < 20) { delay(3_000); if (c.heard == 0L) c.road.send(welcome) }
            relays()
            found = null
            _linking.value = Linking.Done(row.name)
        }
    }

    fun cancel() {
        val open = _linking.value is Linking.Looking || _linking.value is Linking.Found
        if (open) { search?.cancel(); wanted = null; found = null; scope.launch { relays() } }
        _linking.value = Linking.Idle
    }

    private suspend fun onStranger(from: IdentityW, data: ByteArray) {
        val code = wanted ?: return
        val card = runCatching { stranger.add(data)?.let(LinkCodec::unpack) }.getOrNull() as? LinkMsg.Card ?: return
        // The code is a fingerprint of the computer's keys: nobody else can answer in its place.
        if (card.identity != from || !LinkCode.fits(code, card)) return
        search?.cancel()
        wanted = null
        found = card
        _linking.value = Linking.Found(card.name.take(60), card.system.take(60))
    }

    /** The computer loses its copy as soon as it hears of it. */
    suspend fun remove(id: String) = withContext(scope.coroutineContext) {
        val c = computers.remove(id) ?: return@withContext
        dao.remove(id, now())
        removed[id] = c.row
        owners.values.removeAll { it.computer === c }
        c.pull?.cancel()
        c.road.send(LinkMsg.Removed, stored = true)
        c.road.close()
        if (computers.isEmpty()) dao.dropChanges()
        changed.value++
    }

    // ───────────────────────── listening ─────────────────────────

    private val refused = HashMap<String, Long>()

    private suspend fun receive(from: IdentityW, data: ByteArray) {
        computers[from.sign]?.let { return it.road.onPiece(data) }
        val gone = removed[from.sign] ?: return onStranger(from, data)
        // It still thinks it belongs here.
        if (now() - (refused[from.sign] ?: 0) < 60_000) return
        refused[from.sign] = now()
        LinkCodec.cut(LinkCodec.pack(LinkMsg.Removed), LinkCodec.RELAY_PIECE).forEach { engine.sendPiece(IdentityW(gone.id, gone.dhKey, gone.inboxKey), it, stored = true) }
    }

    private suspend fun hear(c: Computer, m: LinkMsg) {
        if (computers[c.row.id] !== c) return
        when (m) {
            is LinkMsg.Hello -> onHello(c, m)
            is LinkMsg.Pull -> if (m.ask != c.asked || c.pull?.isActive != true) {
                c.asked = m.ask
                c.pull?.cancel()
                c.pull = work.launch { answer(c, m) }
            }
            is LinkMsg.Want -> work.launch {
                val bytes = runCatching { copy.file(m.kind, m.id)?.readBytes() }.getOrNull()
                if (!c.road.send(LinkMsg.Loaded(m.ask, bytes))) c.road.send(LinkMsg.Loaded(m.ask))
            }
            is LinkMsg.Do -> work.launch { carryOut(c, m) }
            is LinkMsg.Typing -> work.launch { runCatching { engine.setTyping(m.conversation, m.active) } }
            is LinkMsg.Peer -> onPeer(c, m)
            is LinkMsg.CallOut -> onCallOut(c, m)
            is LinkMsg.VoiceOut -> onVoiceOut(c, m)
            is LinkMsg.Probe -> work.launch { runCatching { servers.probe(m.server) } }
            else -> Unit
        }
    }

    private suspend fun onHello(c: Computer, m: LinkMsg.Hello) {
        val new = !c.there
        c.heard = now()
        stir.trySend(Unit)
        c.active = m.active
        c.version = m.version.take(20)
        if (c.busy != m.busy) { c.busy = m.busy; present.filter { it !== c }.forEach { it.tell(here(it, null)) } }
        // A greeting from just before a call began may come after it.
        if (!m.busy) owners.entries.removeAll { (_, o) -> o.computer === c && now() - o.since > 15_000 }
        if (now() - c.noted > 60_000) { c.noted = now(); dao.seen(c.row.id, now(), c.version) }
        c.tell(here(c, servers.online.first()))
        c.mark = m.mark
        me?.let { if (it.mark != m.mark) c.tell(it) }
        settleRelays()
        if (new) changed.value++
        // One that was away only for a moment wasn't missed here.
        if (new || m.fresh) files.again()
        lookAround()
    }

    // ───────────────────────── the copy ─────────────────────────

    /** Held until there is something to say. A computer that hears nothing for a while asks again. */
    private suspend fun answer(c: Computer, m: LinkMsg.Pull) {
        while (true) {
            val b = copy.next(m.seq, m.back, m.again)
            if (b != null) { c.road.send(LinkMsg.Rows(m.ask, b.data, b.seq, b.back, b.left)); return }
            dao.observeLast().first { it > m.seq }
            // One action changes several rows. Through relays every message counts, so there a few actions go together.
            delay(if (c.road.direct.value) 60 else 400)
        }
    }

    // ───────────────────────── doing things ─────────────────────────

    private val doing = ConcurrentHashMap.newKeySet<String>()

    private suspend fun carryOut(c: Computer, m: LinkMsg.Do) {
        if (m.act is Act.Bye) return onBye(c)
        suspend fun reply(d: LinkDoneEntity) { c.road.send(LinkMsg.Done(m.id, d.value, d.error, dao.last())) }
        dao.done(m.id)?.let { if (m.id !in doing) reply(it); return }
        if (!doing.add(m.id)) return
        try {
            // Should the phone stop halfway, it is better not done, and said so, than done twice. Messages carry their own number.
            if (m.act !is Act.Send) dao.putDone(LinkDoneEntity(m.id, "", "Your phone stopped in the middle of this. See whether it worked.", now()))
            val d = try { LinkDoneEntity(m.id, acts.run(m.act), null, now()) } catch (e: CancellationException) { throw e } catch (e: Exception) { LinkDoneEntity(m.id, "", e.message ?: "Your phone couldn't do that", now()) }
            dao.putDone(d)
            if (m.act is Act.Called) owners.remove(m.act.let { (it as Act.Called).call })
            reply(d)
        } finally { doing.remove(m.id) }
    }

    private suspend fun onBye(c: Computer) {
        withContext(scope.coroutineContext) {
            if (!computers.remove(c.row.id, c)) return@withContext
            dao.remove(c.row.id, now())
            c.pull?.cancel()
            c.road.close()
            if (computers.isEmpty()) dao.dropChanges()
            changed.value++
        }
    }

    // ───────────────────────── what the account is ─────────────────────────

    @Volatile private var me: LinkMsg.Me? = null

    private fun about(id: LocalIdentity, s: AppSettings, turn: String): LinkMsg.Me {
        val m = LinkMsg.Me(identity.profileW(), id.profile.status.name, id.profile.banner, id.profile.motion, id.contactPassword, s.shared(turn), LookCode.of(s).write())
        return m.copy(mark = sha256(LinkCodec.pack(m)).toHex().take(16))
    }

    private suspend fun tellAbout(m: LinkMsg.Me) {
        if (m.mark == me?.mark) return
        me = m
        settleRelays()
        present.forEach { it.tell(m) }
    }

    private var alsoFor: List<String> = emptyList()

    private suspend fun relays(also: List<String> = emptyList()) { alsoFor = also; settleRelays() }

    /** Until every computer knows which relays we moved to, the old ones stay in use as well. Otherwise it could never find out. */
    private suspend fun settleRelays() {
        val now = me?.prefs?.relays ?: return
        val old = dao.state(KNOWN_RELAYS)?.split('\n').orEmpty()
        val told = computers.values.all { it.mark == me?.mark }
        if (told && old != now) dao.setState(KNOWN_RELAYS, now.joinToString("\n"))
        engine.alsoThrough((alsoFor + if (told) emptyList() else old) - now.toSet())
    }

    // ───────────────────────── who is there ─────────────────────────

    private suspend fun here(to: Computer, online: Map<String, Set<String>>?) = LinkMsg.Here(
        updates.installed, busyFor(to), engine.typing.first(), online?.mapValues { it.value.toList() },
    )

    private suspend fun busyNow(online: Boolean) {
        val list = present
        if (list.isEmpty()) return
        val people = if (online) servers.online.first() else null
        list.forEach { it.tell(here(it, people)) }
    }

    // ───────────────────────── files ─────────────────────────

    /** Which computer deals with a file somebody asked us for, or that it asked somebody for. */
    private val hands = object : LinkedHashMap<String, Computer>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Computer>?) = size > 64
    }

    private val own = object : OwnDevices {
        override val here: List<Party> get() = present.map { Party(it.who, it.row.name, null) }
        override suspend fun send(to: Party, signal: PeerSignal): Boolean {
            val c = computers[to.id] ?: return false
            c.road.send(LinkMsg.Peer(signal))
            return true
        }
        override suspend fun pass(from: IdentityW, signal: PeerSignal) {
            val asked = signal is PeerSignal.Want
            val one = synchronized(hands) { hands[signal.hash] }?.takeIf { it.there }
            (if (one != null && !asked) listOf(one) else if (asked) present else emptyList()).forEach { it.tell(LinkMsg.Peer(signal, from)) }
        }
    }

    private suspend fun onPeer(c: Computer, m: LinkMsg.Peer) {
        val to = m.with ?: return files.hear(c.who, m.signal)
        val other = synchronized(hands) { hands[m.signal.hash] }
        // Two computers have the same file: the first one that says so hands it over.
        if (m.signal is PeerSignal.Have && other != null && other !== c && other.there) return
        synchronized(hands) { hands[m.signal.hash] = c }
        work.launch { runCatching { engine.sendPeer(to, m.signal, keysIn(m.room)) } }
    }

    private suspend fun keysIn(room: String?) = room?.let { servers.keysIn(it) } ?: identity.keys()

    // ───────────────────────── calls ─────────────────────────

    private inner class Owner(val computer: Computer, val conversation: String, val since: Long = now()) { val id get() = computer.row.id }
    /** Calls and voice rooms somebody is in on a computer. This phone says who gets a call when several pick up. */
    private val owners = ConcurrentHashMap<String, Owner>()

    /** In a call on this phone. While it only rings, any device can still take it. */
    private val engaged: Boolean get() = calls.state.value?.let { it.phase != CallPhase.INCOMING && it.phase != CallPhase.ENDED } == true

    /** For one of the computers: a call goes on somewhere else. */
    private fun busyFor(c: Computer) = engaged || calls.elsewhere() || present.any { it !== c && it.busy } || owners.values.any { it.computer !== c }

    private val others = object : OtherDevices {
        override fun busy(): String? = if (present.any { it.busy } || owners.isNotEmpty()) "You're in a call on your computer" else null

        override suspend fun onSignal(from: IdentityW, signal: CallSignal): Boolean = withContext(scope.coroutineContext) {
            val here = present
            if (here.isEmpty()) return@withContext true
            val news = LinkMsg.CallIn(from, signal)
            val owner = owners[signal.call]
            if (owner != null) {
                owner.computer.tell(news)
                // Who sits in a group call or a room is shown here too.
                return@withContext !owner.conversation.startsWith("dm:") && (signal is CallSignal.Here || signal is CallSignal.Gone)
            }
            if (signal is CallSignal.Ring) {
                val conversation = signal.group ?: "dm:${from.sign}"
                // Both call each other at once: whoever is calling sorts it out.
                owners.values.firstOrNull { it.conversation == conversation }?.let { it.computer.tell(news); return@withContext false }
                val ringing = calls.state.value?.takeIf { it.phase == CallPhase.INCOMING }?.call
                if (busy() == null && !engaged && !calls.elsewhere() && (ringing == null || ringing == signal.call)) here.forEach { it.tell(news) }
                return@withContext true
            }
            val mine = calls.state.value?.let { it.call == signal.call && it.phase != CallPhase.INCOMING && it.phase != CallPhase.ENDED } == true
            if (!mine || !signal.call.isDirect(from) && (signal is CallSignal.Here || signal is CallSignal.Gone)) here.forEach { it.tell(news) }
            true
        }

        override suspend fun onVoice(conversationId: String, who: IdentityW, tag: String, inside: Boolean) = present.forEach { it.tell(LinkMsg.VoiceIn(conversationId, who, tag, inside)) }
        override suspend fun onProbe(serverId: String) = present.forEach { it.tell(LinkMsg.Probe(serverId)) }
    }

    private fun String.isDirect(with: IdentityW) = calls.state.value?.takeIf { it.call == this }?.conversationId?.let { it == "dm:${with.sign}" } ?: !startsWith("srv:")

    /** The first who takes a call has it; everywhere else it stops ringing. */
    private suspend fun claim(call: String, conversation: String, c: Computer): Boolean {
        owners[call]?.let { return it.computer === c }
        val own = calls.state.value
        if (own != null && own.phase != CallPhase.ENDED && !(own.call == call && own.phase == CallPhase.INCOMING)) return false
        if (busyFor(c) && own?.call != call) return false
        // Two calls that met become one, under another name.
        owners.entries.removeAll { it.value.computer === c }
        owners[call] = Owner(c, conversation)
        if (!call.startsWith("srv:")) {
            calls.taken(call)
            present.filter { it !== c }.forEach { it.tell(LinkMsg.Taken(call)) }
        }
        return true
    }

    /** What is on its way for a computer, by call. */
    private val passing = HashMap<String, List<Job>>()

    private suspend fun onCallOut(c: Computer, m: LinkMsg.CallOut) {
        val s = m.signal
        val conversation = when { s.call.startsWith("srv:") -> s.call; s is CallSignal.Ring && s.group != null -> s.group!!; s is CallSignal.Here && s.group != null -> s.group!!; else -> calls.state.value?.takeIf { it.call == s.call }?.conversationId ?: "dm:${m.to.sign}" }
        when (s) {
            is CallSignal.Ring, is CallSignal.Here, is CallSignal.Sdp -> if (!claim(s.call, conversation, c)) { c.tell(LinkMsg.Taken(s.call)); return }
            is CallSignal.Ice -> if (owners[s.call]?.computer !== c) return
            is CallSignal.Ringing -> if (owners[s.call] != null) return
            is CallSignal.Gone -> {
                val owner = owners[s.call]
                if (owner != null && owner.computer !== c) return
                if (owner == null) {
                    // One device being busy or in the way doesn't decide for the others.
                    if (s.reason == CallSignal.Reason.BUSY || calls.state.value?.let { it.call == s.call && it.phase != CallPhase.INCOMING } == true) return
                    calls.taken(s.call)
                    present.filter { it !== c }.forEach { it.tell(LinkMsg.Taken(s.call)) }
                }
            }
        }
        pass(s.call, last = s is CallSignal.Gone) { engine.sendCall(m.to, s, m.stored, keysIn(m.room)) }
    }

    /** Passes something about a call on. A goodbye waits for what was said before it, or the others would see somebody come back. */
    private fun pass(call: String, last: Boolean, send: suspend () -> Unit) {
        val before = passing[call].orEmpty().filter { it.isActive }
        val job = work.launch {
            if (last) withTimeoutOrNull(3_000) { before.joinAll() }
            runCatching { send() }
        }
        passing[call] = before + job
        if (passing.size > 20) passing.entries.removeAll { (_, jobs) -> jobs.none { it.isActive } }
    }

    private suspend fun onVoiceOut(c: Computer, m: LinkMsg.VoiceOut) {
        if (m.inside) { if (!claim(m.conversation, m.conversation, c)) { c.tell(LinkMsg.Taken(m.conversation)); return } }
        else { if (owners[m.conversation]?.computer !== c) return; owners.remove(m.conversation) }
        pass(m.conversation, last = !m.inside) { servers.sayVoice(m.conversation, m.tag, m.inside) }
    }

    /** Picked up or turned down on this phone. */
    private suspend fun onOwnCall(call: String?, phase: CallPhase?) {
        if (present.isEmpty()) return
        val s = calls.state.value
        val here = phase != CallPhase.ENDED || s?.ended == EndReason.DECLINED
        if (call != null && phase != CallPhase.INCOMING && s?.incoming == true && here && !owners.containsKey(call)) present.forEach { it.tell(LinkMsg.Taken(call)) }
        busyNow(online = false)
    }

    private companion object {
        /** Two greetings missed, and then some. */
        const val GONE = 75_000L
        const val GONE_IDLE = 225_000L
        const val LOOK = 5_000L
        const val KNOWN_RELAYS = "relays"
    }
}
