package com.fetch.windows

import kotlinx.coroutines.flow.first
import com.fetch.feature.settings.SettingsPage
import com.fetch.feature.servers.ServerPage
import com.fetch.core.protocol.ServerOp
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.Preset
import com.fetch.core.designsystem.SceneHost
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.plate
import com.fetch.core.designsystem.plated
import com.fetch.core.link.Joining
import com.fetch.core.link.Linking
import com.fetch.core.protocol.LinkCode
import com.fetch.feature.settings.SettingsScreen
import androidx.compose.ui.test.hasSetTextAction
import org.junit.Assert.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Frames that keep text readable over a moving background. */
@OptIn(ExperimentalTestApi::class)
class PlateTest {
    private val red = 0xFF0000
    private val surface = 0x0D0D0D

    @Test fun `a frame darkens what is behind it, and only while there is a scene`() = World().use { w ->
        val ada = w.account("Ada")
        val scene = mutableStateOf("leaf"); val dark = mutableIntStateOf(100); var at = Offset.Unspecified
        stageOf(ada, 200, 100, {
            val key by scene; val plate by dark
            SceneHost(key, 100, 0, false, plate, running = false, Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().background(Color.Red)) {
                    Box(Modifier.plate()) { Box(Modifier.fillMaxWidth().height(40.dp).onGloballyPositioned { at = it.positionInRoot() }) }
                }
            }
        }) {
            rest(100)
            assertEquals("nothing may shine through a frame at 100 %", surface, colourAt(100, 20))
            assertEquals("the sides belong to the scene", red, colourAt(2, 20))
            assertEquals("a corner is round", red, colourAt(7, 4))
            fun shine() = colourAt(100, 20) shr 16
            dark.intValue = 85; rest(100); val usual = shine()
            dark.intValue = 50; rest(100); val light = shine()
            assertTrue("$usual at 85 %, $light at 50 %", usual in 30..70 && light in 120..150)
            assertNotEquals(Offset.Zero, at)

            scene.value = Preset.NONE.key; rest(100)
            assertEquals("without a scene nothing moves", Offset.Zero, at)
            assertEquals(red, colourAt(100, 20)); assertEquals(red, colourAt(0, 20)); assertEquals(red, colourAt(100, 0))
        }
    }

    /** The list as people have it, also with a name that never ends and the largest letters. */
    @Test fun `every chat has a frame`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!; val bruno = w.account("Bruno")
        val (chat, _) = runBlocking { befriend(ada, bruno) }
        runBlocking { ada.parts.engine.sendText(chat, "see you at the tram"); ada.parts.settings.update { it.copy(scene = "leaf", sceneStrength = 160, sceneSpeed = 0, plate = 100, grain = false) } }
        stage(desk, 1180, 760) {
            waitText("Bruno"); rest(600); shot("plates/messages")
            fun row() = ui.onAllNodesWithTag("chat_row").onFirst().fetchSemanticsNode().boundsInRoot
            fun framed(why: String) = row().let { r -> assertEquals(why, surface, colourAt(r.right.toInt() - 10, r.center.y.toInt())); r }
            val r = framed("the chat lies on the scene")
            assertTrue("$r reaches the edge of its column", r.left >= 66f)
            val when_ = Regex("\\d\\d:\\d\\d")
            runBlocking { ada.parts.chats.setNickname(bruno.me, "Bartholomew of the endless night trams and strong coffee, the third"); ada.parts.settings.update { it.copy(textScale = 130) } }
            waitText("Bartholomew", part = true); rest(600); shot("plates/messages-large")
            val big = framed("large letters")
            val time = ui.onAllNodes(SemanticsMatcher("the time") { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { when_.matches(it.text) } }, useUnmergedTree = true).fetchSemanticsNodes(false).map { it.boundsInRoot }.filter { it.top >= big.top && it.bottom <= big.bottom }
            assertTrue("the time was pushed out: $time in $big", time.isNotEmpty() && time.all { it.right <= big.right - 8 })
            ui.runOnUiThread { keys.go(Paths.conversation(chat)) }; waitText("see you at the tram"); rest(500); shot("plates/chat")
        }
    }

    /** Rows of the settings, of the app and of a server, and what they share a page with. */
    @Test fun `settings lie in frames`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        val id = runBlocking {
            ada.parts.settings.update { it.copy(scene = "leaf", sceneStrength = 160, sceneSpeed = 0, plate = 100, grain = false) }
            ada.parts.servers.create("Night Shift", 0xFF7C5CFF).also { id -> until("rooms") { ada.parts.servers.server(id).first()?.rooms?.isNotEmpty() == true } }
        }
        stage(desk, 1000, 1240) {
            waitText("Messages")
            fun beside(text: String) = ui.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.maxBy { it.left }.let { r -> assertEquals("beside $text", surface, colourAt(r.right.toInt() + 8, r.center.y.toInt())) }
            ui.runOnUiThread { keys.go(Paths.settings(SettingsPage.CALLS)) }
            waitText("Controls"); rest(500); shot("plates/settings"); beside("Controls")
            ui.runOnUiThread { keys.go(Paths.server(id, ServerPage.ROOT, null)) }
            waitText("Emoji and stickers"); rest(500); shot("plates/server"); beside("Emoji and stickers"); beside("Delete server")
        }
    }

    /** What a server says about itself above its rooms. The end of a line is the part that lies furthest out. */
    @Test fun `the head of a server lies in frames`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        runBlocking {
            ada.parts.settings.update { it.copy(scene = "leaf", sceneStrength = 160, sceneSpeed = 0, plate = 100, grain = false) }
            val id = ada.parts.servers.create("Night Shift", 0xFF7C5CFF)
            until("rooms") { ada.parts.servers.server(id).first()?.rooms?.isNotEmpty() == true }
            ada.parts.servers.admin(id, ServerOp.EditServer("Night Shift", "Open after ten", 0xFF7C5CFF))
        }
        stage(desk, 1000, 1100) {
            press("Night Shift"); waitText("Open after ten"); rest(800); shot("plates/server-head")
            listOf("hosted here · 1 online", "Open after ten").forEach { text ->
                val r = ui.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
                assertEquals("beside $text", surface, colourAt(r.right.toInt() + 5, r.center.y.toInt()))
            }
        }
    }

    /** The colour of a frame right behind the end of these words. */
    private fun Stage.beside(text: String) {
        val r = ui.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }.maxBy { it.left }
        assertEquals("beside $text", surface, colourAt(r.right.toInt() + 5, r.center.y.toInt()))
    }

    /** They are solid themselves. On Windows they are another piece of code than on the phone. */
    @Test fun `a sheet has no frames in it`() = World().use { w ->
        val ada = w.account("Ada"); var page = false; var sheet = true
        stageOf(ada, 500, 400, {
            SceneHost("leaf", 100, 0, false, 85, running = false, Modifier.fillMaxSize()) {
                page = plated()
                FetchSheet({}) { sheet = plated() }
            }
        }) { rest(300); assertTrue("the page has some", page); assertFalse("the sheet has too", sheet) }
    }

    /** Otherwise a list moves right after the start and whenever the phone is turned. */
    @Test fun `frames are there from the first moment`() = World().use { w ->
        val ada = w.account("Ada"); val seen = mutableListOf<Boolean>()
        stageOf(ada, 300, 200, { SceneHost("leaf", 100, 0, false, 85, running = false, Modifier.fillMaxSize()) { seen += plated() } }) { rest(200); assertTrue("$seen", seen.isNotEmpty() && seen.all { it }) }
    }

    /** What somebody reads before handing a computer all of their chats. The page is only on a phone. */
    @Test fun `linking a computer lies in frames`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        ada.parts.host.meeting = listOf(w.relay.url); ada.parts.host.name = "Ada's phone"
        stageOf(ada, 400, 760, { SceneHost("leaf", 160, 0, false, 100, running = false, Modifier.fillMaxSize()) { SettingsScreen(SettingsPage.COMPUTERS, {}, {}, {}, {}) } }) {
            click("Link a computer"); rest(400); click("Type it"); rest(300); shot("plates/link-type"); beside("Code on the computer's screen")
            val pc = w.empty("pc"); pc.parts.guest.meeting = listOf(w.relay.url); pc.parts.guest.offer()
            wait("a code") { pc.parts.guest.joining.value is Joining.Showing && pc.parts.engine.relayStatus.value.any { it.state.name == "CONNECTED" } }
            fill("xxxx xxxx xxxx xxxx xxxx xxxx xxxx", LinkCode.spoken((pc.parts.guest.joining.value as Joining.Showing).code)); rest(200)
            click("Look for it"); wait("found") { ada.parts.host.linking.value is Linking.Found }
            rest(400); shot("plates/link-found")
            beside("Link ${(ada.parts.host.linking.value as Linking.Found).name}?")
            beside("Only go on if this is your own computer, and you are looking at it right now. Nobody from Fetch will ever ask you to scan a code.")
            click("Link it"); waitText("Your chats are on their way there."); shot("plates/link-done"); beside("Your chats are on their way there.")
        }
    }

    @Test fun `what is left on a page lies in frames too`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!; val bruno = w.account("Bruno")
        val id = runBlocking {
            befriend(ada, bruno); ada.parts.engine.blockContact(bruno.me)
            ada.parts.settings.update { it.copy(scene = "leaf", sceneStrength = 160, sceneSpeed = 0, plate = 100, grain = false) }
            ada.parts.servers.create("Night Shift", 0xFF7C5CFF).also { id -> until("rooms") { ada.parts.servers.server(id).first()?.rooms?.isNotEmpty() == true } }
        }
        stage(desk, 1000, 1100) {
            waitText("Messages")
            ui.runOnUiThread { keys.go(Paths.contact(bruno.me)) }
            waitText("Blocked. Their messages are dropped unread."); rest(500); shot("plates/blocked"); beside("Blocked. Their messages are dropped unread.")
            ui.runOnUiThread { keys.go(Paths.server(id, ServerPage.RULE, "new/MORNING")) }
            waitText("Bot's name"); rest(500); shot("plates/bot")
            val field = ui.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.left > 380 }.minBy { it.top }
            assertEquals("the field touches the end of its frame", surface, colourAt(field.center.x.toInt(), field.bottom.toInt() + 12))
        }
    }
}
