package com.fetch.core.call

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.fetch.core.common.SystemClock
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.MediaRepository
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.data.engine.PeerLink
import com.fetch.core.data.engine.ServerEngine
import com.fetch.core.database.FetchDatabase
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.PresenceStatus
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.PeerSignal
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** What is known about a file somebody sent. */
data class FileState(val stage: Stage, val done: Long = 0, val path: String? = null, /** Who it comes from, or who has it while we wait. */ val from: String? = null, /** There was no way to [from]. */ val noWay: Boolean = false) {
    enum class Stage { OFFERED, WAITING, LOADING, READY }
}

/** The other devices of the same person, where a file may be as well. A computer also reaches everybody else through them. */
interface OwnDevices {
    /** Those that are there right now. */
    val here: List<Party>
    /** Takes a signal on its way. False if [to] is somebody this device reaches by itself. */
    suspend fun send(to: Party, signal: PeerSignal): Boolean
    /** Something somebody else asked or answered that may concern another device of ours. */
    suspend fun pass(from: IdentityW, signal: PeerSignal)
}

/** Gets files from other phones, and passes ours on. The queue is the table of files, so it survives a restart. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@Singleton
class FileShare @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: FetchDatabase,
    private val engine: MessagingEngine,
    private val servers: ServerEngine,
    private val identity: IdentityRepository,
    private val settings: SettingsStore,
    private val calls: CallManager,
    private val book: PhoneBook,
    private val media: MediaRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val files = db.files()
    private val messages = db.messages()
    @Volatile private var pipes: RtcPipes? = null
    private var started = false
    @Volatile var own: OwnDevices? = null

    private val shelf = object : Shelf {
        override suspend fun sources(hash: String): List<Shelf.Source> {
            val s = settings.current()
            // Hidden address and nothing to hide behind: then there is no way to anybody.
            if (s.hideAddress && s.turnUrl.isBlank()) return emptyList()
            prepare()
            val seen = HashSet<String>()
            val out = mutableListOf<Shelf.Source>()
            for (m in messages.withFile(hash)) {
                val conv = m.conversationId
                own?.here?.forEach { if (seen.add(it.id)) out += Shelf.Source(it, conv) }
                val people = book.people(conv)
                val asWe = if (conv.startsWith("dm:")) "" else conv
                val there = if (conv.startsWith("srv:")) inRooms[conv.split(":").getOrNull(1)].orEmpty() else null
                val sender = people.filter { it.id == m.senderId }
                val rest = people.filter { it.id != m.senderId && (there == null || it.id in there) }.shuffled().take(MOST)
                (sender + rest).forEach { if (seen.add(it.id)) out += Shelf.Source(it, asWe) }
            }
            return out.take(MOST + 1)
        }

        override suspend fun give(from: IdentityW, hash: String, conversation: String): Shelf.Gift? {
            val file = files.get(hash)?.takeIf { it.state == READY }?.path?.let(::File)?.takeIf { it.exists() } ?: return null
            own?.here?.firstOrNull { it.id == from.sign }?.let { return if (messages.withFile(hash).isEmpty()) null else { prepare(); Shelf.Gift(it, file) } }
            val conv = conversation.ifEmpty { "dm:${from.sign}" }
            val here = messages.withFile(hash).filter { it.conversationId == conv }
            if (here.isEmpty()) return null
            val to = book.person(conv, from.sign) ?: return null
            val s = settings.current()
            if (s.hideAddress && s.turnUrl.isBlank()) return null
            // What we sent ourselves always goes out. Helping others along can wait for Wi-Fi.
            if (here.none { it.mine } && s.shareOnWifi && metered()) return null
            // Under another name, an address given away unasked could tell who is behind it.
            if (here.none { it.mine } && !s.hideAddress && to.room != null && servers.meIn(conv) != identity.me.sign) return null
            prepare()
            return Shelf.Gift(to, file)
        }

        override suspend fun part(hash: String): Shelf.Part? = files.get(hash)?.takeIf { it.state == WAITING || it.state == LOADING }?.let { Shelf.Part(media.partOf(hash), it.size, it.done) }
        override suspend fun progress(hash: String, done: Long) = files.progress(hash, done, SystemClock.now())
        // Once the file counts as ready nobody waits for it, and whoever got it is called off: that must not cut this short.
        override suspend fun finished(hash: String) = withContext(NonCancellable) {
            files.get(hash)?.let { media.arrived(it) }
            // Now we can help those who asked before.
            scope.launch { askers.values.filter { it.want.hash == hash }.forEach { a -> runCatching { core.onSignal(a.from, a.want) } } }
            Unit
        }
    }

    private val core: ShareCore = ShareCore(
        shelf,
        { to, signal -> if (own?.send(to, signal) != true) engine.sendPeer(to.identity, signal, to.room?.let { servers.keysIn(it) } ?: identity.keys()) },
        { with, offerer, events -> if (!reaches(with.id)) throw CallException("No way there"); pipes().open(offerer, events) },
        scope,
    )

    /** By hash. Files nobody asked for aren't in it. */
    val states: Flow<Map<String, FileState>> = combine(files.observeAll(), core.loading, core.reaching) { rows, live, reaching ->
        rows.associate { f ->
            val from = live[f.hash]?.from
            f.hash to when {
                f.state == READY -> FileState(FileState.Stage.READY, f.size, f.path)
                from != null -> FileState(FileState.Stage.LOADING, f.done, from = from)
                f.state == WAITING || f.state == LOADING -> FileState(FileState.Stage.WAITING, f.done, from = reaching[f.hash]?.whom, noWay = reaching[f.hash]?.failed == true)
                else -> FileState(FileState.Stage.OFFERED, f.done)
            }
        }
    }.distinctUntilChanged()

    private fun pipes() = pipes ?: synchronized(this) { pipes ?: RtcPipes(context).also { pipes = it } }

    private suspend fun prepare() { pipes().ice = calls.setup(settings.current()) }

    fun start() {
        if (started) return
        started = true
        engine.peers = object : PeerLink {
            override suspend fun onPeer(from: IdentityW, signal: PeerSignal) = hear(from, signal)
        }
        scope.launch {
            media.tidyFiles()
            files.observeAll().map { l -> l.filter { it.state == WAITING || it.state == LOADING }.mapTo(HashSet()) { it.hash } }.distinctUntilChanged().collect { wanted ->
                (wanted - running).forEach(core::want)
                (running - wanted).forEach(core::cancel)
                running = wanted
            }
        }
        // Whoever comes online may be the one who has it.
        scope.launch {
            combine(db.contacts().observeAll().map { l -> l.filter { it.presence == PresenceStatus.ONLINE.name }.mapTo(HashSet()) { it.id } }, servers.online, engine.connected) { c, s, up ->
                inRooms = s
                (c + s.values.flatten()) to up
            }.distinctUntilChanged().collect { (now, up) ->
                if (up && (now - online).isNotEmpty() || up && !connected) core.nudge()
                online = now; connected = up
            }
        }
        scope.launch { while (true) { delay(600_000); media.tidyFiles() } }
    }

    /** Somebody looks for a file, or has one. What this device can't help with goes on to the others. */
    fun hear(from: IdentityW, signal: PeerSignal) {
        scope.launch {
            runCatching {
                val away = own?.takeIf { o -> o.here.none { it.id == from.sign } }
                val asked = signal is PeerSignal.Want || signal is PeerSignal.Sdp && signal.offer
                val conversation = (signal as? PeerSignal.Want)?.conversation ?: (signal as? PeerSignal.Sdp)?.conversation.orEmpty()
                if (away != null && asked && shelf.give(from, signal.hash, conversation) == null) {
                    if (!remember(from, signal)) away.pass(from, signal)
                    return@runCatching
                }
                core.onSignal(from, signal)
                if (away != null && !asked) away.pass(from, signal)
            }
        }
    }

    /** Somebody who asked for a file that wasn't on this device. */
    private class Asker(val from: IdentityW, val want: PeerSignal.Want, val at: Long, /** How often another device of ours was to connect to them. */ val tries: Int, /** When this device began to get the file for them. */ val helped: Long = 0)

    /** Whoever gets no answer asks less and less often. So they are remembered, and hear from us once one of our devices has it. */
    private val askers = LinkedHashMap<String, Asker>()

    /** True if this device gets the file for them, so that nobody else has to answer. */
    private suspend fun remember(from: IdentityW, signal: PeerSignal): Boolean {
        val key = from.sign + signal.hash
        val now = SystemClock.now()
        askers.values.removeAll { now - it.at > REMEMBERED }
        val before = askers[key]
        if (signal !is PeerSignal.Want) { if (before != null) askers[key] = Asker(before.from, before.want, now, before.tries + 1, before.helped); return false }
        val about = messages.withFile(signal.hash)
        if (about.isEmpty()) return false
        fun note(tries: Int, helped: Long) {
            askers.remove(key)
            while (askers.size >= MOST_ASKERS) askers.remove(askers.keys.first())
            askers[key] = Asker(from, signal, now, tries, helped)
        }
        val tries = before?.tries ?: 0
        val helped = before?.helped ?: 0
        // Already on it. They hear from us when it is here.
        if (helped > 0 && (now - helped < SOON || signal.hash in core.loading.value)) { note(0, helped); return true }
        // They keep coming back, so there is no way between them and our computer. There may be one through here.
        val m = about.firstOrNull { it.mine }
        val help = tries >= TRIES && m != null && runCatching { if (metered()) media.wantFile(m.id, MOST_ON_MOBILE) else media.wantFile(m.id) }.isSuccess
        // Counted anew: should this fail as well, our computer gets its next chance.
        note(if (tries >= TRIES) 0 else tries, if (help) now else 0)
        return help
    }

    /** One of our own devices came, or has something new: whatever still waits is asked for again, by us and by others. */
    fun again() {
        scope.launch {
            core.nudge()
            val o = own ?: return@launch
            askers.values.filter { SystemClock.now() - it.at < REMEMBERED }.forEach { a -> runCatching { o.pass(a.from, a.want) } }
        }
    }

    /** A file one of our computers sent: a copy here, so people get it when that computer is off. Not over somebody's mobile data. */
    suspend fun keepCopy(messageId: String) { if (!metered()) runCatching { media.wantFile(messageId) } }

    private var running: Set<String> = emptySet()
    private var online: Set<String> = emptySet()
    /** Who is there right now, by server. */
    @Volatile private var inRooms: Map<String, Set<String>> = emptyMap()
    private var connected = false

    /** Asks around for the file of a message and gets it as soon as somebody has it. */
    suspend fun want(messageId: String) {
        val s = settings.current()
        if (s.hideAddress && s.turnUrl.isBlank()) throw CallException("Your address is hidden, but there is no TURN server to load files through. Set one up in Settings, Calls.")
        media.wantFile(messageId)
        scope.launch { core.nudge() }
    }

    suspend fun cancel(hash: String) = files.setState(hash, OFFERED, SystemClock.now())

    /** Whether there can be a direct way to somebody. Changed only by tests. */
    var reaches: (String) -> Boolean = { true }

    /** Whether this device is on somebody's mobile data. Changed only by tests. */
    var metered: () -> Boolean = {
        val m = context.getSystemService(ConnectivityManager::class.java)
        m.getNetworkCapabilities(m.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true
    }

    private companion object {
        const val OFFERED = "OFFERED"
        const val WAITING = "WAITING"
        const val LOADING = "LOADING"
        const val READY = "READY"
        /** Asking a crowd costs every relay on the way a message each. */
        const val MOST = 20
        const val REMEMBERED = 3_600_000L
        const val MOST_ASKERS = 64
        /** Connections break for other reasons too. */
        const val TRIES = 2
        /** How long getting it may take to begin. */
        const val SOON = 30_000L
        /** What a phone loads over mobile data only to pass it on. */
        const val MOST_ON_MOBILE = 200_000_000L
    }
}
