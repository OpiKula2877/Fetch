package com.fetch.windows

import androidx.compose.ui.test.ExperimentalTestApi
import com.fetch.core.model.MessageKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** A server that lives on a computer: made, filled and run with the mouse and keyboard. */
@OptIn(ExperimentalTestApi::class)
class ServerFeaturesTest {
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
