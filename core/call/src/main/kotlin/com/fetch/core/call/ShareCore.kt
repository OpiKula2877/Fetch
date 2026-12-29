package com.fetch.core.call

import com.fetch.core.protocol.Pieces
import com.fetch.core.protocol.Handover
import com.fetch.core.protocol.IceW
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.PeerSignal
import com.fetch.core.protocol.SdpCodec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

/** A road for bytes between two phones. Implemented with WebRTC, and by a fake in tests. */
interface Pipe {
    suspend fun offer(): String
    suspend fun answer(offer: String): String
    suspend fun accept(answer: String)
    fun candidates(list: List<IceW>)
    /** Waits while the road is full. False once it is closed. */
    suspend fun send(data: ByteArray): Boolean
    fun close()
}

interface PipeEvents {
    fun candidate(ice: IceW)
    fun open()
    fun message(data: ByteArray)
    fun closed()
}

/** The files on this phone, and who else may have or get them. */
interface Shelf {
    /** People to ask, whoever sent it first. With the chat as we call it. */
    suspend fun sources(hash: String): List<Source>
    /** The finished file, if we have it and [from] may get it. [conversation] as it stands in the signal. */
    suspend fun give(from: IdentityW, hash: String, conversation: String): Gift?
    suspend fun part(hash: String): Part?
    suspend fun progress(hash: String, done: Long)
    suspend fun finished(hash: String)

    data class Source(val party: Party, val conversation: String)
    data class Gift(val to: Party, val file: File)
    data class Part(val file: File, val size: Long, val done: Long)
}

/** Who a file is coming from right now. */
data class Loading(val from: String)

/** Somebody has the file, but there is no connection yet. [failed]: it was tried, and didn't work. */
data class Reaching(val whom: String, val failed: Boolean)

/**
 * Passing files on. The one who wants a file asks around in its chat ("who has it?"), takes the first who answers,
 * opens a direct connection and gets the pieces in order. Every piece is checked against the fingerprint in the
 * message, so after a dropout, or with somebody else, it simply goes on where it stopped.
 */
class ShareCore(
    private val shelf: Shelf,
    private val send: suspend (Party, PeerSignal) -> Unit,
    private val open: (with: Party, offerer: Boolean, PipeEvents) -> Pipe,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val patience: Patience = Patience(),
) {
    data class Patience(
        /** For the sender alone, before everybody else is asked. */
        val first: Long = 2_500, val answer: Long = 6_000, val connect: Long = 25_000, val stall: Long = 20_000,
        val again: Long = 20_000, val longest: Long = 600_000,
    )

    private class Fetch(val hash: String) {
        /** Asked, by id: nobody else's offer counts. */
        val asked = HashMap<String, Shelf.Source>()
        val offers = Channel<Shelf.Source>(Channel.UNLIMITED)
        val wake = Channel<Unit>(Channel.CONFLATED)
        var job: Job? = null
        var pull: Side? = null
    }

    /** One end of one connection. */
    private inner class Side(val session: String, val with: Party, val hash: String, val conversation: String, offerer: Boolean) : PipeEvents {
        val opened = CompletableDeferred<Boolean>()
        val inbox = Channel<ByteArray>(Channel.UNLIMITED)
        private val waiting = mutableListOf<IceW>()
        private var described = false
        private var sending: Job? = null
        val pipe = open(with, offerer, this)

        override fun candidate(ice: IceW) { scope.launch { waiting += ice; flush() } }
        override fun open() { opened.complete(true) }
        override fun message(data: ByteArray) { inbox.trySend(data) }
        override fun closed() { opened.complete(false); inbox.close() }

        /** Candidates go together: relays only take a few messages a second. */
        private fun flush() {
            if (!described || sending?.isActive == true || waiting.isEmpty()) return
            sending = scope.launch {
                delay(250)
                val all = waiting.toList()
                waiting.clear()
                send(with, PeerSignal.Ice(hash, session, all))
            }
        }

        suspend fun describe(offer: Boolean, sdp: String) {
            send(with, PeerSignal.Sdp(hash, session, offer, SdpCodec.pack(sdp), conversation))
            described = true
            flush()
        }

        fun shut() { opened.complete(false); inbox.close(); pipe.close() }
    }

    private val fetches = HashMap<String, Fetch>()
    private val gifts = LinkedHashMap<String, Side>()
    /** Candidates that overtook the description they belong to. */
    private val early = object : LinkedHashMap<String, MutableList<IceW>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableList<IceW>>?) = size > 16
    }

    private val _loading = MutableStateFlow<Map<String, Loading>>(emptyMap())
    val loading: StateFlow<Map<String, Loading>> = _loading.asStateFlow()
    private val _reaching = MutableStateFlow<Map<String, Reaching>>(emptyMap())
    val reaching: StateFlow<Map<String, Reaching>> = _reaching.asStateFlow()
    /** Files we are passing on at the moment. */
    val giving: Int get() = gifts.size

    // ───────────────────────── wanting ─────────────────────────

    /** Goes on until the file is here or [cancel] is called. */
    fun want(hash: String) {
        fetches[hash]?.let { it.wake.trySend(Unit); return }
        val f = Fetch(hash)
        fetches[hash] = f
        f.job = scope.launch {
            try { run(f) } finally { withContext(NonCancellable) { f.pull?.shut(); fetches.remove(hash, f); _loading.update { it - hash }; _reaching.update { it - hash } } }
        }
    }

    fun cancel(hash: String) { fetches[hash]?.job?.cancel() }

    /** Somebody came online, or the network is back. */
    fun nudge() = fetches.values.forEach { it.wake.trySend(Unit) }

    private suspend fun run(f: Fetch) {
        var pause = patience.again
        val bad = HashSet<String>()
        var late: Shelf.Source? = null
        while (true) {
            val source = late ?: f.offers.tryReceive().getOrNull() ?: ask(f, bad)
            late = null
            if (source == null) {
                // An answer may take longer than we wait for it, or come much later, once somebody has the file again.
                late = select {
                    f.offers.onReceive { it }
                    f.wake.onReceive { pause = patience.again; null }
                    onTimeout(pause) { pause = (pause * 2).coerceAtMost(patience.longest); null }
                }
                continue
            }
            if (source.party.id in bad) continue
            when (runCatchingAlive { pull(f, source) } ?: Outcome.LOST) {
                Outcome.DONE -> { shelf.finished(f.hash); return }
                // It doesn't get another chance to waste our time.
                Outcome.FORGED -> bad += source.party.id
                Outcome.LOST -> delay(500)
                Outcome.UNWANTED -> return
            }
            pause = patience.again
        }
    }

    private suspend fun ask(f: Fetch, bad: Set<String>): Shelf.Source? {
        val all = shelf.sources(f.hash).filter { it.party.id !in bad }
        if (all.isEmpty()) return null
        suspend fun ask(s: Shelf.Source) { f.asked[s.party.id] = s; send(s.party, PeerSignal.Want(f.hash, s.conversation)) }
        ask(all.first())
        withTimeoutOrNull(patience.first) { f.offers.receive() }?.let { return it }
        all.drop(1).forEach { ask(it); delay(60) }
        return withTimeoutOrNull(patience.answer) { f.offers.receive() }
    }

    private enum class Outcome { DONE, LOST, FORGED, UNWANTED }

    private suspend fun pull(f: Fetch, source: Shelf.Source): Outcome {
        val part = shelf.part(f.hash) ?: return Outcome.UNWANTED
        val side = Side(UUID.randomUUID().toString().take(13), source.party, f.hash, source.conversation, true)
        f.pull = side
        // Trying once more doesn't make it look better than it is.
        _reaching.update { it + (f.hash to Reaching(source.party.name, it[f.hash]?.let { r -> r.failed && r.whom == source.party.name } == true)) }
        try {
            side.describe(true, side.pipe.offer())
            if (withTimeoutOrNull(patience.connect) { side.opened.await() } != true) {
                _reaching.update { it + (f.hash to Reaching(source.party.name, true)) }
                return Outcome.LOST
            }
            _reaching.update { it - f.hash }
            _loading.update { it + (f.hash to Loading(source.party.name)) }
            return receive(side, f.hash, part)
        } finally {
            f.pull = null
            side.shut()
            _loading.update { it - f.hash }
        }
    }

    private suspend fun receive(side: Side, hash: String, part: Shelf.Part): Outcome = withContext(io) {
        val count = Pieces.count(part.size)
        var next = (part.done / Pieces.SIZE).toInt().coerceIn(0, count)
        part.file.parentFile?.mkdirs()
        RandomAccessFile(part.file, "rw").use { out ->
            // What was checked before is kept, but only if it is really still there.
            next = minOf(next, (out.length() / Pieces.SIZE).toInt())
            out.setLength(next.toLong() * Pieces.SIZE)
            out.seek(out.length())
            if (!side.pipe.send(Handover.from(next))) return@withContext Outcome.LOST
            val map = ByteArrayOutputStream()
            val piece = ByteArrayOutputStream(Pieces.SIZE)
            var known: ByteArray? = null
            var told = 0L
            try { while (next < count) {
                val data = withTimeoutOrNull(patience.stall) { side.inbox.receiveCatching().getOrNull() } ?: return@withContext Outcome.LOST
                val m = known
                if (m == null) {
                    if (!Handover.isMap(data)) return@withContext Outcome.FORGED
                    map.write(data, 1, data.size - 1)
                    if (map.size() > count * Pieces.HASH) return@withContext Outcome.FORGED
                    if (map.size() == count * Pieces.HASH) {
                        known = map.toByteArray()
                        if (Pieces.root(part.size, known!!) != hash) return@withContext Outcome.FORGED
                    }
                    continue
                }
                if (!Handover.isPiece(data)) return@withContext Outcome.FORGED
                piece.write(data, 1, data.size - 1)
                val full = minOf(Pieces.SIZE.toLong(), part.size - next.toLong() * Pieces.SIZE).toInt()
                if (piece.size() < full) continue
                val bytes = piece.toByteArray()
                if (bytes.size > full || !Pieces.fits(m, next, bytes)) return@withContext Outcome.FORGED
                out.write(bytes)
                piece.reset()
                next++
                val now = System.nanoTime() / 1_000_000
                if (now - told > 300 || next == count) { told = now; shelf.progress(hash, out.filePointer) }
            } } finally {
                // However it ends: what is checked and written stays ours.
                withContext(NonCancellable) { shelf.progress(hash, out.filePointer) }
            }
        }
        Outcome.DONE
    }

    // ───────────────────────── giving ─────────────────────────

    private fun give(side: Side, file: File) = scope.launch {
        try {
            if (withTimeoutOrNull(patience.connect) { side.opened.await() } != true) return@launch
            val from = withTimeoutOrNull(patience.stall) { side.inbox.receiveCatching().getOrNull() }?.let(Handover::start) ?: return@launch
            withContext(io) {
                val map = maps.getOrPut(side.hash) { file.inputStream().use { Pieces.copy(it, null).map } }
                var at = 0
                while (at < map.size) {
                    val n = minOf(Handover.STEP, map.size - at)
                    if (!side.pipe.send(Handover.map(map.copyOfRange(at, at + n)))) return@withContext
                    at += n
                }
                val buf = ByteArray(Handover.STEP)
                RandomAccessFile(file, "r").use { f ->
                    f.seek(from.toLong().coerceAtLeast(0) * Pieces.SIZE)
                    while (true) {
                        val n = f.read(buf)
                        if (n < 0) break
                        // Steps never straddle two pieces: a piece is a whole number of steps.
                        if (n > 0 && !side.pipe.send(Handover.piece(buf, 0, n))) return@withContext
                    }
                }
                // The other side hangs up once it has everything.
                withTimeoutOrNull(patience.stall * 3) { side.inbox.receiveCatching() }
            }
        } finally {
            gifts.remove(side.session, side)
            side.shut()
        }
    }

    /** Working out the pieces of a large file takes a while; the last few are remembered. */
    private val maps = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, ByteArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > 8
    })

    // ───────────────────────── signals ─────────────────────────

    /** Must run on [scope]. */
    suspend fun onSignal(from: IdentityW, s: PeerSignal) {
        when (s) {
            is PeerSignal.Want -> {
                if (gifts.size >= MAX_GIFTS) return
                val g = shelf.give(from, s.hash, s.conversation) ?: return
                send(g.to, PeerSignal.Have(s.hash))
            }
            is PeerSignal.Have -> fetches[s.hash]?.let { f -> f.asked[from.sign]?.let { f.offers.trySend(it) } }
            is PeerSignal.Sdp -> {
                if (!s.offer) {
                    val side = fetches[s.hash]?.pull?.takeIf { it.session == s.session && it.with.id == from.sign } ?: return
                    runCatchingAlive { side.pipe.accept(SdpCodec.unpack(s.data)); early.remove(s.session)?.let(side.pipe::candidates); true } ?: side.shut()
                    return
                }
                if (gifts.size >= MAX_GIFTS || s.session in gifts) return
                val g = shelf.give(from, s.hash, s.conversation) ?: return
                val side = Side(s.session, g.to, s.hash, s.conversation, false)
                gifts[s.session] = side
                give(side, g.file)
                scope.launch {
                    runCatchingAlive {
                        val answer = side.pipe.answer(SdpCodec.unpack(s.data))
                        early.remove(s.session)?.let(side.pipe::candidates)
                        side.describe(false, answer)
                    } ?: side.shut()
                }
            }
            is PeerSignal.Ice -> {
                val side = gifts[s.session] ?: fetches[s.hash]?.pull?.takeIf { it.session == s.session }
                if (side == null) { if (s.candidates.size <= 40) early.getOrPut(s.session) { mutableListOf() }.let { if (it.size < 80) it += s.candidates } }
                else if (side.with.id == from.sign) runCatching { side.pipe.candidates(s.candidates) }
            }
        }
    }

    fun stop() {
        fetches.values.toList().forEach { it.job?.cancel() }
        gifts.values.toList().forEach { it.shut() }
    }

    private companion object {
        const val MAX_GIFTS = 3
    }
}

/** Like runCatching, but being cancelled still ends the coroutine. */
private suspend fun <T : Any> runCatchingAlive(block: suspend () -> T): T? =
    try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
