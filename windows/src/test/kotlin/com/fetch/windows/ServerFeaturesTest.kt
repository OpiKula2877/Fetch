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
