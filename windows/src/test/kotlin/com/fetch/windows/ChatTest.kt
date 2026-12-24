package com.fetch.windows

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatTest {
    private suspend fun Account.say(chat: String, text: String) = parts.engine.sendText(chat, text)

    @Test fun `two accounts write to each other`() = runBlocking {
        World().use { w ->
            val a = w.account("Ada"); val b = w.account("Bruno")
            val (ab, ba) = befriend(a, b)
            for (i in 1..5) { a.say(ab, "a$i"); b.say(ba, "b$i") }
            until("everything in both chats") { a.texts(ab).size == 10 && b.texts(ba).size == 10 }
            assertEquals(a.texts(ab).toSet(), b.texts(ba).toSet())
        }
    }

    @Test fun `new contacts see each other online at once`() = runBlocking {
        World().use { w ->
            val a = w.account("Ada"); val b = w.account("Bruno")
            a.parts.engine.setForeground(true); b.parts.engine.setForeground(true)
            befriend(a, b)
            until("Ada online") { b.parts.database.contacts().get(a.me)?.presence == "ONLINE" }
            until("Bruno online") { a.parts.database.contacts().get(b.me)?.presence == "ONLINE" }
        }
    }

    @Test fun `a chat survives closing and opening`() = runBlocking {
        World().use { w ->
            val a = w.account("Ada"); var b = w.account("Bruno")
            val (ab, ba) = befriend(a, b)
            a.say(ab, "one"); until("one") { "one" in b.texts(ba) }
            w.close("Bruno")
            a.say(ab, "two")
            b = w.account("Bruno")
            until("two") { "two" in b.texts(ba) }
            b.say(ba, "three"); until("three") { "three" in a.texts(ab) }
        }
    }

    /** What a restored backup, or a phone put back to an earlier state, does to a chat. */
    @Test fun `a chat goes on after one side went back in time`() = runBlocking {
        World().use { w ->
            val a = w.account("Ada"); var b = w.account("Bruno")
            val (ab, ba) = befriend(a, b)
            a.say(ab, "a1"); b.say(ba, "b1")
            until("the first ones") { a.texts(ab).size == 2 && b.texts(ba).size == 2 }
            w.close("Bruno"); w.copy("Bruno", "Before"); b = w.account("Bruno")
            for (i in 2..4) { a.say(ab, "a$i"); until("a$i") { "a$i" in b.texts(ba) }; b.say(ba, "b$i"); until("b$i") { "b$i" in a.texts(ab) } }
            w.close("Bruno"); w.copy("Before", "Bruno"); b = w.account("Bruno")
            b.say(ba, "after b")
            a.say(ab, "after a")
            until("the new one from Bruno", 40) { "after b" in a.texts(ab) }
            until("the new one from Ada", 40) { "after a" in b.texts(ba) }
            until("Ada's lost ones", 40) { b.texts(ba).containsAll(listOf("a2", "a3", "a4")) }
            for (i in 5..7) { a.say(ab, "a$i"); b.say(ba, "b$i") }
            until("later ones") { b.texts(ba).containsAll(listOf("a5", "a6", "a7")) && a.texts(ab).containsAll(listOf("b5", "b6", "b7")) }
        }
    }
}
