package com.fetch.core.call

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.PeerSignal
import com.fetch.core.protocol.Pieces
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Random

/** Files over real WebRTC, both phones in one process. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class RtcPipesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "pipes").apply { deleteRecursively(); mkdirs() }
    private val job = SupervisorJob()
    private val phones = HashMap<String, Phone>()

    @After fun tearDown() { job.cancel(); dir.deleteRecursively() }

    private inner class Phone(val name: String, val size: Long, val has: File?) : Shelf {
        val scope = CoroutineScope(job + Dispatchers.Default.limitedParallelism(1))
        val pipes = RtcPipes(context)
        val party = Party(IdentityW(name, name, name), name, null)
        val got = File(dir, "$name.part")
        @Volatile var done = 0L
        @Volatile var finished = false
        val starts = mutableListOf<Long>()
        val mine = java.util.concurrent.CopyOnWriteArrayList<Pipe>()
        val core: ShareCore = ShareCore(
            this, { to, s: PeerSignal -> phones.getValue(to.id).let { p -> p.scope.launch { p.core.onSignal(party.identity, s) } } },
            { _, o, e -> pipes.open(o, e).also { mine += it } }, scope, patience = ShareCore.Patience(again = 1_000),
        )
        init { phones[name] = this }
        override suspend fun sources(hash: String) = phones.values.filter { it !== this }.map { Shelf.Source(it.party, "") }
        override suspend fun give(from: IdentityW, hash: String, conversation: String) = has?.let { Shelf.Gift(phones.getValue(from.sign).party, it) }
        override suspend fun part(hash: String) = Shelf.Part(got, size, done).also { starts += done }
        override suspend fun progress(hash: String, done: Long) { this.done = done }
        override suspend fun finished(hash: String) { finished = true }
    }

    private suspend fun until(what: String, ms: Long, test: () -> Boolean) {
        runCatching { withTimeout(ms) { while (!test()) delay(20) } }.onFailure { throw AssertionError("Timed out: $what") }
    }

    @Test fun aFileGetsThereEvenWhenTheConnectionBreaks() = runBlocking {
        val size = 24 * 1024 * 1024 + 333
        val file = File(dir, "a.bin").apply { writeBytes(ByteArray(size).also { Random(3).nextBytes(it) }) }
        val sum = file.inputStream().use { Pieces.copy(it, null) }
        Phone("a", size.toLong(), file)
        val b = Phone("b", size.toLong(), null)
        val start = System.currentTimeMillis()
        b.scope.launch { b.core.want(sum.root) }
        until("first third", 30_000) { b.done > size / 3 }
        b.scope.launch { b.mine.last().close(); b.core.nudge() }
        until("everything", 60_000) { b.finished }
        android.util.Log.i("RtcPipesTest", "${size / 1024} KB in ${System.currentTimeMillis() - start} ms, from ${b.starts}")
        assertEquals(sum.root, b.got.inputStream().use { Pieces.copy(it, null) }.root)
        assertTrue("went on instead of starting over: ${b.starts}", b.starts.size == 2 && b.starts[1] > size / 4)
        phones.values.forEach { it.pipes.dispose() }
    }
}
