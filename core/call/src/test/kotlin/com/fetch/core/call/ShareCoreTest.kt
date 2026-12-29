package com.fetch.core.call

import com.fetch.core.protocol.Handover
import com.fetch.core.protocol.IceW
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.PeerSignal
import com.fetch.core.protocol.Pieces
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** Phones in one process, joined by a fake road that can break or lie. */
@OptIn(ExperimentalCoroutinesApi::class)
class ShareCoreTest {
    private val dir = File.createTempFile("share", "").let { it.delete(); it.mkdirs(); it }
    private val job = SupervisorJob()
    private val phones = ConcurrentHashMap<String, Phone>()
    private val offers = ConcurrentHashMap<String, Road>()
    private val content = ByteArray(Pieces.SIZE * 5 + 1234).also { Random(7).nextBytes(it) }
    private val summary = Pieces.of(content)
    private val hash = summary.root

    @After fun tearDown() { job.cancel(); dir.deleteRecursively() }

    private inner class Road(val owner: Phone, val events: PipeEvents) : Pipe {
        var other: Road? = null
        @Volatile var closed = false
        var sent = 0
        override suspend fun offer(): String = "road-${offers.size}".also { offers[it] = this }
        override suspend fun answer(offer: String): String {
            val o = offers.getValue(offer)
            other = o; o.other = this
            return "ok"
        }
        override suspend fun accept(answer: String) { events.open(); other!!.events.open() }
        override fun candidates(list: List<IceW>) = Unit
        override suspend fun send(data: ByteArray): Boolean {
            if (closed || other?.closed != false) return false
            if (Handover.isPiece(data)) {
                sent += data.size - 1
                if (owner.breaksAfter in 1..sent) { owner.breaksAfter = 0; close(); return false }
            }
            other!!.events.message(if (owner.lies && Handover.isPiece(data)) data.copyOf().also { it[9] = (it[9] + 1).toByte() } else data)
            return true
        }
        override fun close() {
            if (closed) return
            closed = true
            other?.let { if (!it.closed) it.events.closed() }
        }
    }

    private inner class Phone(val name: String, has: Boolean = false, val friends: List<String> = emptyList(), again: Long = 300) : Shelf {
        val scope = CoroutineScope(job + Dispatchers.Default.limitedParallelism(1))
        val party = Party(IdentityW(name, "$name-dh", "$name-in"), name, null)
        val file = File(dir, name).also { if (has) it.writeBytes(content) }
        @Volatile var there = true
        @Volatile var has = has
        @Volatile var breaksAfter = 0
        @Volatile var lies = false
        /** How long what it says is on its way. */
        @Volatile var lag = 0L
        @Volatile var strangers = emptySet<String>()
        @Volatile var done = 0L
        @Volatile var finished = false
        val asked = CopyOnWriteArrayList<String>()
        val starts = CopyOnWriteArrayList<Long>()

        val core: ShareCore = ShareCore(
            this, { to, s -> phones[to.id]?.takeIf { it.there && there }?.let { p -> p.scope.launch { delay(lag); if (s is PeerSignal.Want) p.asked += name; p.core.onSignal(party.identity, s) } } },
            { _, _, e -> Road(this, e) }, scope,
            patience = ShareCore.Patience(first = 150, answer = 300, connect = 600, stall = 600, again = again, longest = again * 2),
        )

        init { phones[name] = this }

        override suspend fun sources(hash: String) = friends.map { Shelf.Source(phones.getValue(it).party, "") }
        override suspend fun give(from: IdentityW, hash: String, conversation: String) =
            if (has && from.sign !in strangers) Shelf.Gift(phones.getValue(from.sign).party, file) else null
        override suspend fun part(hash: String) = Shelf.Part(file, summary.size, done).also { starts += done }
        override suspend fun progress(hash: String, done: Long) { this.done = done }
        override suspend fun finished(hash: String) { finished = true; has = true }
        fun want() { scope.launch { core.want(hash) } }
    }

    private suspend fun until(what: String, ms: Long = 8_000, test: () -> Boolean) {
        runCatching { withTimeout(ms) { while (!test()) delay(10) } }.onFailure { throw AssertionError("Timed out: $what") }
    }

    @Test fun comesFromTheSenderWithoutBotheringTheRest() = runBlocking {
        Phone("a", has = true); val c = Phone("c", has = true)
        val b = Phone("b", friends = listOf("a", "c"))
        b.want()
        until("file") { b.finished }
        assertArrayEquals(content, b.file.readBytes())
        assertTrue(c.asked.isEmpty())
        assertTrue(b.core.loading.value.isEmpty())
    }

    @Test fun aLateAnswerIsTakenAtOnce() = runBlocking {
        Phone("a", has = true).lag = 500
        val b = Phone("b", friends = listOf("a"), again = 20_000)
        b.want()
        until("file", 4_000) { b.finished }
        assertArrayEquals(content, b.file.readBytes())
    }

    @Test fun somebodyElseHelpsOutWhenTheSenderIsAway() = runBlocking {
        Phone("a", has = true).there = false
        Phone("c", has = true)
        val b = Phone("b", friends = listOf("a", "c"))
        b.want()
        until("file") { b.finished }
        assertArrayEquals(content, b.file.readBytes())
    }

    @Test fun goesOnWhereItBroke() = runBlocking {
        val a = Phone("a", has = true)
        a.breaksAfter = Pieces.SIZE * 3 + 100
        val b = Phone("b", friends = listOf("a"))
        b.want()
        until("file") { b.finished }
        assertArrayEquals(content, b.file.readBytes())
        assertEquals(listOf(0L, Pieces.SIZE * 3L), b.starts.toList())
    }

    @Test fun aLiarIsDroppedAndAnotherTakesOver() = runBlocking {
        Phone("a", has = true).lies = true
        Phone("c", has = true)
        val b = Phone("b", friends = listOf("a", "c"))
        b.want()
        until("file") { b.finished }
        assertArrayEquals(content, b.file.readBytes())
        assertEquals(2, b.starts.size)
    }

    @Test fun waitsUntilSomebodyHasIt() = runBlocking {
        val a = Phone("a", has = true)
        a.there = false
        val b = Phone("b", friends = listOf("a"))
        b.want()
        delay(900)
        assertFalse(b.finished)
        a.there = true
        b.core.nudge()
        until("file") { b.finished }
    }

    @Test fun strangersGetNothing() = runBlocking {
        val a = Phone("a", has = true)
        a.strangers = setOf("b")
        val b = Phone("b", friends = listOf("a"))
        b.want()
        until("question") { a.asked.isNotEmpty() }
        delay(700)
        assertFalse(b.finished)
        // Not even when it skips the question.
        a.scope.launch { a.core.onSignal(b.party.identity, PeerSignal.Sdp(hash, "x", true, com.fetch.core.protocol.SdpCodec.pack("road-0"))) }
        delay(200)
        assertEquals(0, a.core.giving)
    }

    @Test fun cancelStopsIt() = runBlocking {
        val a = Phone("a", has = true)
        a.there = false
        val b = Phone("b", friends = listOf("a"))
        b.want()
        delay(100)
        b.scope.launch { b.core.cancel(hash) }
        delay(100)
        a.there = true
        delay(900)
        assertFalse(b.finished)
    }
}
