package com.fetch.windows

import com.fetch.core.model.RelayState
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a phone in a pocket does, with whole accounts and four relays. */
class PocketTest {
    private val Account.up get() = parts.engine.relayStatus.value.count { it.state == RelayState.CONNECTED }

    private class Four : AutoCloseable {
        val world = World()
        val more = List(3) { TestRelay() }
        val urls = listOf(world.relay.url) + more.map { it.url }
        fun account(name: String): Account = runBlocking {
            val a = world.account(name)
            a.parts.engine.saves = true
            a.parts.settings.update { it.copy(relays = urls) }
            until("$name has four") { a.parts.engine.relayStatus.value.count { it.state == RelayState.CONNECTED } == 4 }
            a
        }
        override fun close() { world.close(); more.forEach { it.close() } }
    }

    private suspend fun pocket(vararg all: Account) {
        all.forEach { it.parts.engine.setForeground(true) }; delay(100); all.forEach { it.parts.engine.setForeground(false) }
        until("some relays rest", 45) { all.all { it.up == 2 } }
    }

    @Test fun `messages between two pockets arrive at once, both ways`() = runBlocking {
        Four().use { w ->
            val a = w.account("Ada"); val b = w.account("Bruno")
            val (ab, ba) = befriend(a, b)
            pocket(a, b)
            a.parts.engine.sendText(ab, "from a pocket"); until("the first") { "from a pocket" in b.texts(ba) }
            b.parts.engine.sendText(ba, "to a pocket"); until("the answer") { "to a pocket" in a.texts(ab) }
            until("it says delivered") { a.parts.database.messages().sendingIds(ab).isEmpty() }
            a.parts.engine.setForeground(true)
            until("everybody is back when somebody looks", 5) { a.up == 4 }
        }
    }

    @Test fun `a phone that talks or hosts keeps more`() = runBlocking {
        Four().use { w ->
            val a = w.account("Ada")
            pocket(a)
            a.parts.engine.talking.value = true; until("all for a call", 5) { a.up == 4 }
            a.parts.engine.talking.value = false; a.parts.engine.hosting.value = true
            until("three for a server", 45) { a.up == 3 }
        }
    }

    @Test fun `what only a resting relay has comes with the next round`() = runBlocking {
        Four().use { w ->
            val a = w.account("Ada"); val b = w.account("Bruno")
            val (ab, ba) = befriend(a, b)
            pocket(b)
            val rests = b.parts.engine.relayStatus.value.filter { it.state == RelayState.RESTING }.map { it.url }
            assertEquals(2, rests.size)
            // Ada reaches only the two that rest for Bruno.
            a.parts.settings.update { it.copy(relays = rests) }; until("Ada has two") { a.up == 2 }
            a.parts.engine.sendText(ab, "the long way"); delay(1_500)
            assertTrue("the long way" !in b.texts(ba))
            b.parts.engine.tend(now = true)
            until("it came with the round") { "the long way" in b.texts(ba) }
            a.parts.engine.sendText(ab, "and now directly"); until("the relay that knew more stays") { "and now directly" in b.texts(ba) }
        }
    }
}
