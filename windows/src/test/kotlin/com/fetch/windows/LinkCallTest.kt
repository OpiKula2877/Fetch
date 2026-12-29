package com.fetch.windows

import android.net.Uri
import com.fetch.core.call.CallPhase
import com.fetch.core.call.EndReason
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** Calls and files of an account that lives on a phone, taken on the computer. */
class LinkCallTest {
    @Before fun pretend() = assumeTrue("needs -Dfetch.fakeMedia=true", com.fetch.core.call.Media.fake)

    private fun Account.phase() = parts.calls.state.value?.phase

    private class Three(val phone: Account, val pc: Account, val bruno: Account, val chat: String, val his: String)

    private fun World.three(): Three = runBlocking {
        val ada = account("Ada"); val bruno = account("Bruno")
        val (a, b) = befriend(ada, bruno)
        val pc = link(ada)
        until("the chat") { pc.parts.chats.conversations().first().any { it.id == a } && pc.parts.guest.state.value.left == null }
        Three(ada, pc, bruno, a, b)
    }

    @Test fun `it rings on both and the computer takes it`() = World().use { w ->
        val t = w.three()
        runBlocking {
            t.bruno.parts.calls.start(t.his, false)
            until("the ring on both") { t.phone.phase() == CallPhase.INCOMING && t.pc.phase() == CallPhase.INCOMING }
            t.pc.parts.calls.accept(false)
            until("the call", 30) { t.pc.phase() == CallPhase.ACTIVE && t.bruno.phase() == CallPhase.ACTIVE }
            until("the phone to fall silent") { t.phone.phase() == null }
            assertEquals("You're in a call on your computer", runCatching { t.phone.parts.calls.start(t.chat, false) }.exceptionOrNull()?.message)
            delay(1_500)
            assertEquals(CallPhase.ACTIVE, t.pc.phase())
            t.bruno.parts.calls.hangUp()
            until("quiet") { t.pc.phase() == null }
            until("one line on the phone") { t.phone.parts.calls.history.first().size == 1 }
            until("the same line here") { t.pc.parts.calls.history.first().size == 1 }
            until("both agree on how it was") { t.phone.parts.database.calls().observeAll().first().single().outcome == t.pc.parts.database.calls().observeAll().first().single().outcome }
            // And the phone is free again.
            t.phone.parts.calls.start(t.chat, false)
            until("it rings at Bruno's") { t.bruno.phase() == CallPhase.INCOMING }
            t.phone.parts.calls.hangUp()
            until("over") { t.bruno.phase() == null }
        }
    }

    @Test fun `the phone takes it, or it is turned down`() = World().use { w ->
        val t = w.three()
        runBlocking {
            t.bruno.parts.calls.start(t.his, false)
            until("the ring on both") { t.phone.phase() == CallPhase.INCOMING && t.pc.phase() == CallPhase.INCOMING }
            t.phone.parts.calls.accept(false)
            until("the call", 30) { t.phone.phase() == CallPhase.ACTIVE && t.bruno.phase() == CallPhase.ACTIVE }
            until("the computer to fall silent") { t.pc.phase() == null }
            until("the computer to know") { runCatching { t.pc.parts.calls.start(t.chat, false) }.exceptionOrNull()?.message == "You're in a call on another device" }
            t.phone.parts.calls.hangUp()
            until("quiet") { t.bruno.phase() == null && t.phone.phase() == null }

            t.bruno.parts.calls.start(t.his, false)
            until("the second ring") { t.phone.phase() == CallPhase.INCOMING && t.pc.phase() == CallPhase.INCOMING }
            t.pc.parts.calls.decline()
            until("Bruno hears no") { t.bruno.parts.calls.state.value?.ended == EndReason.DECLINED }
            until("nothing rings") { t.phone.phase() == null && t.pc.phase() == null }

            until("Bruno is free") { t.bruno.phase() == null }
            t.bruno.parts.calls.start(t.his, false)
            until("the third ring") { t.phone.phase() == CallPhase.INCOMING && t.pc.phase() == CallPhase.INCOMING }
            t.bruno.parts.calls.hangUp()
            until("both stop") { t.phone.phase() == null && t.pc.phase() == null }
            until("missed once on both") { listOf(t.phone, t.pc).all { it.parts.calls.unseen.first() == 1 } }
            t.pc.parts.calls.markSeen()
            until("seen on the phone") { t.phone.parts.calls.unseen.first() == 0 }
        }
    }

    @Test fun `calling from the computer`() = World().use { w ->
        val t = w.three()
        runBlocking {
            t.pc.parts.calls.start(t.chat, true)
            until("it rings at Bruno's") { t.bruno.phase() == CallPhase.INCOMING }
            assertNull(t.phone.phase())
            t.bruno.parts.calls.accept(true)
            until("the call", 30) { t.pc.phase() == CallPhase.ACTIVE && t.bruno.phase() == CallPhase.ACTIVE }
            until("a picture") { t.pc.parts.calls.state.value!!.people.single().media.camera }
            t.pc.parts.calls.hangUp()
            until("quiet") { t.bruno.phase() == null && t.pc.phase() == null }
            until("the phone's list") { t.phone.parts.calls.history.first().size == 1 }
        }
    }

    @Test fun `a voice room from the computer`() = World().use { w ->
        val t = w.three()
        runBlocking {
            val s = t.phone.parts.servers.create("Crew", 0xFF8CC8FF)
            until("the computer to see it") { t.pc.parts.servers.server(s).first() != null }
            t.pc.parts.servers.invite(s, 0, 3_600_000)
            until("a code") { t.pc.parts.servers.server(s).first()!!.invites.any { it.code != null } }
            t.bruno.parts.servers.join(t.pc.parts.servers.server(s).first()!!.invites.first { it.code != null }.code!!)
            until("somebody at the door") { t.pc.parts.servers.server(s).first()!!.requests.isNotEmpty() }
            t.pc.parts.servers.admin(s, com.fetch.core.protocol.ServerOp.Decide(t.pc.parts.servers.server(s).first()!!.requests.single().id, true))
            until("Bruno is in") { t.bruno.parts.servers.server(s).first()?.rooms?.any { it.room.kind.name == "VOICE" } == true }
            until("the computer has it") { t.pc.parts.servers.server(s).first()?.members?.size == 2 }
            val room = t.pc.parts.servers.server(s).first()!!.rooms.first { it.room.kind.name == "VOICE" }.conversationId
            t.bruno.parts.calls.start(room, false)
            until("Bruno sits there") { t.bruno.phase() != null }
            t.pc.parts.calls.start(room, false)
            until("they hear each other", 40) { t.pc.phase() == CallPhase.ACTIVE && t.bruno.phase() == CallPhase.ACTIVE && t.pc.parts.calls.state.value!!.people.any { it.id != t.pc.me } }
            assertNull(t.phone.phase())
            t.pc.parts.calls.hangUp()
            until("Bruno is alone") { t.bruno.parts.calls.state.value?.people.orEmpty().isEmpty() }
        }
    }

    @Test fun `files in both directions`() = World().use { w ->
        val t = w.three()
        runBlocking {
            fun doc(name: String, n: Int) = File(w.folder("docs").apply { mkdirs() }, name).apply { writeBytes(Random(n).nextBytes(700_000 + n)) }
            suspend fun Account.has(hash: String) = parts.database.files().get(hash)?.takeIf { it.state == "READY" }?.path?.let { File(it).readBytes() }
            val one = doc("from the computer.bin", 1)
            t.pc.parts.media.sendFile(t.chat, Uri.fromFile(one), null)
            until("Bruno hears of it") { t.bruno.texts(t.his).isNotEmpty() }
            val m = t.bruno.parts.chats.timeline(t.his).first().first { it.attachment != null }
            val hash = t.pc.parts.database.files().observeAll().first().single().hash
            t.bruno.parts.files.want(m.id)
            until("Bruno has it", 60) { t.bruno.has(hash)?.contentEquals(one.readBytes()) == true }
            until("the phone keeps a copy", 60) { t.phone.has(hash)?.contentEquals(one.readBytes()) == true }

            val two = doc("from Bruno.bin", 2)
            t.bruno.parts.media.sendFile(t.his, Uri.fromFile(two), null)
            val his = t.bruno.parts.database.files().observeAll().first().first { it.hash != hash }.hash
            until("the computer hears of it") { t.pc.parts.chats.timeline(t.chat).first().count { it.attachment != null } == 2 }
            t.pc.parts.files.want(t.pc.parts.chats.timeline(t.chat).first().first { !it.mine && it.attachment != null }.id)
            until("the computer has it", 60) { t.pc.has(his)?.contentEquals(two.readBytes()) == true }
            assertTrue(t.phone.texts(t.chat).isNotEmpty())
        }
    }

    private suspend fun Account.whole(hash: String) = parts.database.files().get(hash)?.takeIf { it.state == "READY" }?.path?.let { File(it).readBytes() }

    /**
     * The computer sends a film into [chat], as it is called there, and Bruno asks for it in [his]. On mobile data the phone
     * keeps no copy, so everything has to come from the computer, with the phone only passing words on.
     */
    private suspend fun World.film(t: Three, chat: String, his: String, before: suspend () -> Unit = {}, after: suspend () -> Unit = {}, /** Whether the phone has to load it after all. */ helps: Boolean = false, seconds: Int = 45) {
        val film = File(folder("docs").apply { mkdirs() }, "film.mp4").apply { writeBytes(Random(3).nextBytes(3_000_000)) }
        t.phone.parts.files.metered = { true }
        t.pc.parts.media.sendFile(chat, Uri.fromFile(film), null)
        until("Bruno hears of it") { t.bruno.parts.chats.timeline(his).first().any { it.attachment != null } }
        val m = t.bruno.parts.chats.timeline(his).first().first { it.attachment != null }
        val hash = t.pc.parts.database.files().observeAll().first().single().hash
        before()
        val since = System.currentTimeMillis()
        t.bruno.parts.files.want(m.id)
        after()
        until("Bruno has it", seconds) { t.bruno.whole(hash)?.contentEquals(film.readBytes()) == true }
        println("took ${System.currentTimeMillis() - since} ms")
        if (!helps) assertNull("the phone has none", t.phone.parts.database.files().get(hash)?.path)
    }

    @Test fun `a film from the computer while the phone has none of it`() = World().use { w -> val t = w.three(); runBlocking { w.film(t, t.chat, t.his) } }

    @Test fun `a film from the computer through slow relays`() = World().use { w -> val t = w.three(); runBlocking { w.film(t, t.chat, t.his, before = { w.relay.lag = 1_500 }) } }

    @Test fun `a film from the computer in a group`() = World().use { w ->
        val t = w.three()
        runBlocking {
            val g = t.phone.parts.engine.createGroup("Trio", listOf(t.bruno.me))
            until("the group everywhere") { t.pc.parts.database.conversations().get(g) != null && t.bruno.parts.database.conversations().get(g) != null }
            w.film(t, g, g)
        }
    }

    @Test fun `a film from the computer on a server`() = World().use { w ->
        val t = w.three()
        runBlocking {
            val s = t.phone.parts.servers.create("Crew", 0xFF8CC8FF)
            until("the server on the computer") { t.pc.parts.servers.server(s).first() != null }
            t.pc.parts.servers.invite(s, 0, 3_600_000)
            until("a code") { t.pc.parts.servers.server(s).first()!!.invites.any { it.code != null } }
            t.bruno.parts.servers.join(t.pc.parts.servers.server(s).first()!!.invites.first { it.code != null }.code!!)
            until("somebody at the door") { t.pc.parts.servers.server(s).first()!!.requests.isNotEmpty() }
            t.pc.parts.servers.admin(s, com.fetch.core.protocol.ServerOp.Decide(t.pc.parts.servers.server(s).first()!!.requests.single().id, true))
            until("Bruno is in", 40) { t.bruno.parts.servers.server(s).first()?.rooms?.isNotEmpty() == true }
            val room = t.bruno.parts.servers.server(s).first()!!.rooms.first { it.room.kind.name == "TEXT" }.conversationId
            until("the room on the computer") { t.pc.parts.database.conversations().get(room) != null }
            w.film(t, room, room)
        }
    }

    @Test fun `there is no way from the computer to Bruno, so the phone helps out`() = World().use { w ->
        val t = w.three()
        runBlocking { w.film(t, t.chat, t.his, before = { t.pc.parts.files.reaches = { it != t.bruno.me } }, after = {
            until("Bruno is told why", 40) { t.bruno.parts.files.states.first().values.any { it.noWay && it.from == "Ada" } }
        }, helps = true, seconds = 75) }
    }

    @Test fun `a film is asked for while the computer sleeps`() = World().use { w ->
        val t = w.three()
        runBlocking {
            w.film(t, t.chat, t.his, before = { w.close("pc") }, after = { delay(12_000); w.reopen("pc") }, seconds = 10)
        }
    }
}
