package com.fetch.core.link

import com.fetch.core.call.Pipe
import com.fetch.core.call.PipeEvents
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.toHex
import com.fetch.core.protocol.IceW
import com.fetch.core.protocol.LinkCodec
import com.fetch.core.protocol.LinkMsg
import com.fetch.core.protocol.PeerSignal
import com.fetch.core.protocol.SdpCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One end of the line between a phone and a computer. Small things go through the relays, large ones over a direct
 * connection that is opened for them and closed when nothing needs it any more, so the phone can rest. Without a way
 * to connect directly everything still gets through, only slower.
 *
 * Nothing here is certain to arrive. Whoever needs an answer asks again.
 *
 * [scope] must run one thing at a time.
 */
class LinkRoad(
    private val scope: CoroutineScope,
    /** The computer opens the connection, the phone only answers. */
    private val offers: Boolean,
    private val relay: suspend (piece: ByteArray, stored: Boolean) -> Boolean,
    private val open: suspend (offerer: Boolean, PipeEvents) -> Pipe,
    private val timing: Timing = Timing(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val hear: suspend (LinkMsg) -> Unit,
) {
    data class Timing(val connect: Long = 15_000, val idle: Long = 180_000, /** After a failed attempt the relays have to do. */ val sulk: Long = 90_000, /** Signals can get lost on the way: said once more after this. */ val again: Long = 4_000)

    private inner class Side(val session: String) : PipeEvents {
        lateinit var pipe: Pipe
        val since = clock()
        var used = clock()
        var up = false
        val answered = CompletableDeferred<Unit>()
        private val inbox = Channel<ByteArray>(Channel.UNLIMITED)
        private val waiting = mutableListOf<IceW>()
        private val found = mutableListOf<IceW>()
        private var said: PeerSignal? = null
        private var sending: Job? = null
        val jobs = mutableListOf<Job>()

        override fun candidate(ice: IceW) { scope.launch { waiting += ice; flush() } }
        override fun open() { scope.launch { if (side === this@Side) { up = true; used = clock(); sulkUntil = 0; _direct.value = true } } }
        override fun message(data: ByteArray) { inbox.trySend(data) }
        override fun closed() { scope.launch { shut(this@Side) } }

        fun listen() { jobs += scope.launch { for (piece in inbox) onPiece(piece) } }

        private fun flush() {
            if (said == null || sending?.isActive == true || waiting.isEmpty()) return
            sending = scope.launch {
                delay(250)
                val all = waiting.toList()
                waiting.clear()
                found += all
                signal(PeerSignal.Ice(LinkCodec.ROAD, session, all))
            }
        }

        suspend fun describe(offer: Boolean, sdp: String) {
            val s = PeerSignal.Sdp(LinkCodec.ROAD, session, offer, SdpCodec.pack(sdp), "")
            signal(s)
            said = s
            flush()
            if (offer) jobs += scope.launch { delay(timing.again); if (!up && !answered.isCompleted) repeat() }
        }

        /** Everything said so far, for when it didn't arrive. */
        suspend fun repeat() {
            signal(said ?: return)
            if (found.isNotEmpty()) signal(PeerSignal.Ice(LinkCodec.ROAD, session, found.takeLast(40)))
        }

        fun end() { jobs.forEach { it.cancel() }; inbox.close(); runCatching { pipe.close() } }
    }

    private var side: Side? = null
    private var sulkUntil = 0L
    private var asked = 0L
    private val joiner = LinkCodec.Joiner()
    private val early = LinkedHashMap<String, MutableList<IceW>>()
    private val _direct = MutableStateFlow(false)
    /** Whether the two are connected straight to each other. */
    val direct: StateFlow<Boolean> = _direct.asStateFlow()

    /** False if it surely didn't leave. [stored]: relays keep it for when the other side comes back. */
    suspend fun send(m: LinkMsg, stored: Boolean = false): Boolean = scope.async {
        val data = LinkCodec.pack(m)
        if (!stored) {
            var s = side?.takeIf { it.up }
            if (s == null && data.size > LARGE && clock() >= sulkUntil) {
                connect()
                if (withTimeoutOrNull(timing.connect) { _direct.first { it } } == null) sulkUntil = clock() + timing.sulk
                s = side?.takeIf { it.up }
            }
            if (s != null) {
                if (m.matters) s.used = clock()
                if (LinkCodec.cut(data, LinkCodec.PIPE_PIECE).all { s.pipe.send(it) }) return@async true
            }
        }
        if (data.size > MOST_BY_RELAY) return@async false
        LinkCodec.cut(data, LinkCodec.RELAY_PIECE).all { relay(it, stored) }
    }.await()

    /** Being there is said all the time, and is no reason to stay connected. */
    private val LinkMsg.matters get() = this !is LinkMsg.Hello && this !is LinkMsg.Here

    /** Something came, through a relay or over the connection. */
    suspend fun onPiece(piece: ByteArray) {
        val m = runCatching { joiner.add(piece)?.let(LinkCodec::unpack) }.getOrNull() ?: return
        if (m.matters) side?.used = clock()
        if (m is LinkMsg.Peer && m.with == null && m.signal.hash == LinkCodec.ROAD) { scope.launch { onSignal(m.signal) }; return }
        hear(m)
    }

    /** Opens the direct connection, or asks the computer to. Returns at once. */
    fun connect() {
        scope.launch {
            val now = clock()
            side?.let { if (it.up || now - it.since < timing.connect) return@launch }
            if (!offers) {
                if (now - asked > timing.connect / 2) { asked = now; signal(PeerSignal.Want(LinkCodec.ROAD, "")) }
                return@launch
            }
            val s = begin(Rand.bytes(8).toHex(), true) ?: return@launch
            alive { s.describe(true, s.pipe.offer()) } ?: shut(s)
        }
    }

    private suspend fun begin(session: String, offerer: Boolean): Side? {
        side?.let(::shut)
        val s = Side(session)
        s.pipe = alive { open(offerer, s) } ?: return null
        side = s
        s.listen()
        s.jobs += scope.launch {
            delay(timing.connect)
            if (!s.up) { sulkUntil = clock() + timing.sulk; shut(s); return@launch }
            // The computer hangs up; the phone waits longer, in case the computer just vanished.
            while (clock() - s.used < if (offers) timing.idle else timing.idle * 2) delay(timing.idle / 6)
            shut(s)
        }
        return s
    }

    private suspend fun onSignal(p: PeerSignal) {
        when (p) {
            is PeerSignal.Want -> if (offers) connect()
            is PeerSignal.Have -> Unit
            is PeerSignal.Sdp -> if (p.offer) {
                if (offers) return
                // Asked twice: our answer got lost.
                side?.takeIf { it.session == p.session }?.let { if (!it.up) it.repeat(); return }
                val s = begin(p.session, false) ?: return
                alive {
                    val answer = s.pipe.answer(SdpCodec.unpack(p.data))
                    early.remove(p.session)?.let(s.pipe::candidates)
                    s.describe(false, answer)
                } ?: shut(s)
            } else {
                val s = side?.takeIf { it.session == p.session && it.answered.complete(Unit) } ?: return
                alive { s.pipe.accept(SdpCodec.unpack(p.data)); early.remove(p.session)?.let(s.pipe::candidates) ?: Unit } ?: shut(s)
            }
            is PeerSignal.Ice -> side?.takeIf { it.session == p.session }?.pipe?.candidates(p.candidates.take(40)) ?: run {
                if (early.size > 4) early.remove(early.keys.first())
                early.getOrPut(p.session) { mutableListOf() }.let { if (it.size < 80) it += p.candidates.take(40) }
            }
        }
    }

    private suspend fun signal(p: PeerSignal) { LinkCodec.cut(LinkCodec.pack(LinkMsg.Peer(p)), LinkCodec.RELAY_PIECE).forEach { relay(it, false) } }

    private fun shut(s: Side) {
        s.end()
        if (side === s) { side = null; _direct.value = false }
    }

    fun close() { scope.launch { side?.let(::shut) } }

    /** As [close], but over when it returns. */
    suspend fun end() = withContext(scope.coroutineContext) { side?.let(::shut) ?: Unit }

    private suspend fun <T : Any> alive(block: suspend () -> T): T? = try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    private companion object {
        /** Worth a connection of its own. */
        const val LARGE = 48 * 1024
        /** About a minute through throttled relays. */
        const val MOST_BY_RELAY = 1_600_000
    }
}
