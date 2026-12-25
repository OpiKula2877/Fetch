package com.fetch.windows

import androidx.compose.ui.test.ExperimentalTestApi
import com.fetch.feature.contacts.PickMode
import com.fetch.feature.servers.ServerPage
import com.fetch.feature.settings.SettingsPage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import com.fetch.core.model.AppSettings
import com.fetch.core.model.CallSide
import com.fetch.core.model.ProfileLook
import com.fetch.core.model.Unfold

/** Opens every page there is and leaves a picture of each in build/shots/pages. */
@OptIn(ExperimentalTestApi::class)
class PagesTest {
    @Test fun `what is new in the settings is kept`() = World().use { w ->
        val ada = w.account("Ada")
        runBlocking {
            val fresh = ada.parts.settings.settings.first()
            assertEquals(null, fresh.callOpen); assertEquals(85, fresh.plate); assertEquals(false, fresh.callFold)
            fun AppSettings.changed() = copy(scene = "leaf", sceneStrength = 140, sceneSpeed = 0, sceneTinted = true, callSide = CallSide.RIGHT, callUnfold = Unfold.CRT, callOpen = false, plate = 70, callFold = true, linkPreviews = false)
            ada.parts.settings.update { it.changed() }
            val s = ada.parts.settings.settings.first()
            assertEquals(s.changed(), s)
            ada.parts.settings.update { it.copy(callOpen = null) }
            assertEquals(null, ada.parts.settings.settings.first().callOpen)
        }
    }

    @Test fun `every page opens`() = World().use { w ->
        val desk = w.desk("Ada")
        val ada = desk.current.value!!
        val bruno = w.account("Bruno")
        val paths = mutableListOf<Pair<String, String>>()
        runBlocking {
            befriend(ada, bruno)
            bruno.parts.identity.updateProfile("Bruno", "night trams and strong coffee", com.fetch.core.data.IdentityRepository.Pictures(null), ProfileLook(banner = "cat"))
            bruno.parts.engine.broadcastProfile()
            until("Bruno's banner") { ada.parts.chats.contact(bruno.me).first()?.look?.banner == "cat" }
            val group = ada.parts.engine.createGroup("Crew", listOf(bruno.me))
            val id = ada.parts.servers.create("Night Shift", 0xFF7C5CFF)
            until("rooms") { ada.parts.servers.server(id).first()?.rooms?.isNotEmpty() == true }
            val server = ada.parts.servers.server(id).first()!!
            val bot = ada.parts.servers.createBot(id, "Clerk", 0xFF7C5CFF, emptyList())
            SettingsPage.entries.forEach { paths += "settings-${it.name}" to Paths.settings(it) }
            PickMode.entries.forEach { paths += "pick-${it.name}" to Paths.pick(it, group.takeIf { _ -> it == PickMode.ADD_TO_GROUP }) }
            ServerPage.entries.forEach { page ->
                val item = when (page) {
                    ServerPage.ROOM -> server.rooms.first().room.id
                    ServerPage.MEMBER, ServerPage.RIGHTS -> ada.me
                    ServerPage.ROLE -> server.state!!.roles.first().id
                    ServerPage.BOT -> bot
                    else -> null
                }
                if (page != ServerPage.RULE) paths += "server-${page.name}" to Paths.server(id, page, item)
            }
            paths += "contact" to Paths.contact(bruno.me)
            paths += "group" to Paths.group(group)
            paths += "add-contact" to Paths.ADD_CONTACT
            paths += "my-code" to Paths.MY_CODE
            paths += "create-server" to Paths.CREATE_SERVER
            paths += "join-server" to Paths.JOIN_SERVER
            paths += "saved" to Paths.conversation(com.fetch.core.data.engine.MessagingEngine.SAVED)
            server.rooms.firstOrNull { it.room.kind == com.fetch.core.protocol.RoomKind.FORUM }?.let { paths += "forum" to Paths.forum(it.conversationId) }
        }
        // Over the scene that makes text the hardest to read.
        runBlocking { ada.parts.settings.update { it.copy(scene = "leaf", sceneStrength = 160, sceneSpeed = 0, plate = 85) } }
        stage(desk, 1000, 1300) {
            waitText("Bruno")
            paths.forEach { (name, path) ->
                println("page $name")
                ui.runOnUiThread { keys.go(path) }
                rest(500)
                shot("pages/$name")
            }
        }
    }
}
