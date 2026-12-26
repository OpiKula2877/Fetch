package com.fetch.windows

import androidx.compose.ui.test.ExperimentalTestApi
import com.fetch.core.model.MessageKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** A server that lives on a computer: made, filled and run with the mouse and keyboard. */
@OptIn(ExperimentalTestApi::class)
class ServerFeaturesTest {
    @Test fun `a server is turned off and on again`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!; val bruno = w.account("Bruno")
        val id = runBlocking {
            befriend(ada, bruno)
            val id = ada.parts.servers.create("Night Shift", 0)
            ada.parts.servers.invite(id, 5, 3_600_000L)
            until("a code") { ada.parts.servers.server(id).first()!!.invites.any { it.code != null } }
            bruno.parts.servers.join(ada.parts.servers.server(id).first()!!.invites.first().code!!)
            until("at the door", 25) { ada.parts.servers.server(id).first()!!.requests.isNotEmpty() }
            ada.parts.servers.admin(id, com.fetch.core.protocol.ServerOp.Decide(bruno.me, true))
            until("inside", 25) { bruno.parts.servers.servers().first().any { it.status == com.fetch.core.data.ServerStatus.ACTIVE } }
            id
        }
        fun his() = runBlocking { bruno.parts.servers.servers().first().single() }
        stage(desk, 1180, 860) {
            press("Night Shift"); waitText("hosted here", part = true)
            press("Server settings"); waitText("Server is on"); rest(400); shot("server/power")
            click("Server is on"); waitText("Turn Night Shift off?"); shot("server/turnoff"); click("Turn off")
            waitText("Messages wait until you turn it on"); wait("he sees it") { his().let { it.paused && !it.hostOnline } }
            assertEquals("nothing hosted any more", 0, runBlocking { ada.parts.servers.hosted.first() })
            waitText("You turned this server off. Messages wait until it is on again."); rest(300); shot("server/off")
            click("Turn on"); wait("on again", 25) { his().let { !it.paused && it.hostOnline } }
            wait("the note is gone") { !sees("You turned this server off. Messages wait until it is on again.") }
        }
    }

    @Test fun `a member hosts a server that is off, and its owner gets everything`() = World().use { w ->
        val ada = w.account("Ada"); val desk = w.desk("Bruno"); val bruno = desk.current.value!!; val cleo = w.account("Cleo")
        val id = runBlocking {
            val id = ada.parts.servers.create("Night Shift", 0)
            ada.parts.servers.invite(id, 5, 3_600_000L)
            until("a code") { ada.parts.servers.server(id).first()!!.invites.any { it.code != null } }
            listOf(bruno, cleo).forEach { g ->
                g.parts.servers.join(ada.parts.servers.server(id).first()!!.invites.first().code!!)
                until("at the door", 25) { ada.parts.servers.server(id).first()!!.requests.isNotEmpty() }
                ada.parts.servers.admin(id, com.fetch.core.protocol.ServerOp.Decide(g.me, true))
                until("inside", 25) { g.parts.servers.servers().first().any { it.status == com.fetch.core.data.ServerStatus.ACTIVE } }
            }
            id
        }
        val room = runBlocking { ada.parts.servers.server(id).first()!!.rooms.first { it.room.kind == com.fetch.core.protocol.RoomKind.TEXT }.conversationId }
        fun Account.view() = runBlocking { parts.servers.server(id).first()!! }
        fun Account.said() = runBlocking { texts(room) }.reversed() // the newest comes first
        fun Account.state(text: String) = runBlocking { parts.chats.timeline(room).first().first { it.body == text }.state.name }
        val all = listOf(ada, bruno, cleo)
        runBlocking {
            ada.parts.engine.sendText(room, "one"); until("one") { all.all { it.said() == listOf("one") } }
            ada.parts.servers.pause(id, true); until("off for them") { listOf(bruno, cleo).all { it.view().paused && !it.view().up } }
            cleo.parts.engine.sendText(room, "anybody?")
        }
        stage(desk, 1180, 860) {
            press("Night Shift, unread"); waitText("Host it yourself", part = true); rest(300); shot("server/host_it")
            assertEquals("it waits", listOf("one"), bruno.said())
            click("Host it"); waitText("You keep this server going", part = true); waitText("hosted here", part = true)
            wait("Cleo sees who") { cleo.view().let { it.standIn == "Bruno" && it.up && !it.standing && !it.hostOnline } }
            wait("what waited is there") { bruno.said() == listOf("one", "anybody?") }
            wait("and she knows", 20) { cleo.state("anybody?") == "DELIVERED" }
            runBlocking { bruno.parts.engine.sendText(room, "come in") }
            wait("everybody reads it, the owner too") { all.all { it.said() == listOf("one", "anybody?", "come in") } }
            assertEquals("DELIVERED", bruno.state("come in"))
            assertEquals("Bruno's PC counts as a host", 1, runBlocking { bruno.parts.servers.hosted.first() })
            rest(300); shot("server/hosting")
            val told = ada.view(); assertEquals("Bruno", told.standIn); org.junit.Assert.assertTrue(told.paused && !told.hostOnline)

            // The owner turns it on again.
            runBlocking { ada.parts.servers.pause(id, false) }
            wait("the owner hosts", 30) { listOf(bruno, cleo).all { p -> p.view().let { it.hostOnline && it.standIn == null && !it.standing } } }
            wait("the note is gone") { !sees("You keep this server going", part = true) }
            wait("all of it is filed", 30) { runBlocking { all.all { p -> p.parts.database.servers().waiting(id).isEmpty() && p.parts.chats.timeline(room).first().filter { it.kind != MessageKind.SYSTEM }.let { l -> l.map { it.body }.reversed() == listOf("one", "anybody?", "come in") } } } }
            runBlocking { cleo.parts.engine.sendText(room, "welcome back") }
            wait("and it goes on") { all.all { it.said().last() == "welcome back" } }
        }
    }

    @Test fun `a server from nothing to a poll`() = World().use { w ->
        val desk = w.desk("Ada")
        val ada = desk.current.value!!
        val bruno = w.account("Bruno")
        runBlocking { befriend(ada, bruno) }
        stage(desk, 1180, 860) {
            waitText("Bruno")
            press("Add a server or a group"); rest(200); shot("server/add"); click("Create a server"); rest(400)
            fill("The Den", "Night Shift"); click("Create server"); waitText("Night Shift")
            wait("the server") { runBlocking { ada.parts.servers.servers().first().isNotEmpty() } }
            val id = runBlocking { ada.parts.servers.servers().first().first().id }
            rest(500); click("Invite"); rest(500); shot("server/invite")
            val code = runBlocking { ada.parts.servers.invite(id, 5, 3_600_000L); until("a code") { ada.parts.servers.server(id).first()!!.invites.any { it.code != null } }; ada.parts.servers.server(id).first()!!.invites.first { it.code != null }.code!! }
            runBlocking { bruno.parts.servers.join(code) }
            escape(); rest(300)
            wait("somebody at the door", 25) { runBlocking { ada.parts.servers.server(id).first()!!.requests.isNotEmpty() } }
            rest(700); shot("server/door")
            press("Let Bruno in")
            wait("Bruno is in", 25) { runBlocking { bruno.parts.servers.servers().first().any { it.status == com.fetch.core.data.ServerStatus.ACTIVE } } }
            rest(600); keys.go("nothing"); rest(300)
            click("general"); say("hello **server** :)")
            val room = runBlocking { ada.parts.servers.server(id).first()!!.rooms.first { it.room.name == "general" }.conversationId }
            wait("the message", 25) { runBlocking { bruno.texts(room).any { "hello" in it } } }
            plus("Poll"); fill("What are we playing?", "Tonight?"); fill("Answer 1", "yes"); fill("Answer 2", "no"); shot("server/poll"); click("Start poll"); rest(800)
            wait("the poll", 25) { runBlocking { bruno.parts.chats.timeline(room).first().any { it.kind == MessageKind.POLL } } }
            shot("server/room")
        }
    }
}
