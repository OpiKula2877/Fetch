package com.fetch.windows

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import com.fetch.core.designsystem.BurstMenu
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.LocalMotion
import com.fetch.core.designsystem.MenuItem
import com.fetch.core.model.CallSide
import com.fetch.core.model.Unfold
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import com.fetch.core.call.CallPhase
import com.fetch.core.model.PresenceStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Calls between two accounts, with made up sound and pictures. */
@OptIn(ExperimentalTestApi::class)
class CallTest {
    private fun Account.phase() = parts.calls.state.value?.phase

    @Test fun `video, screen and hanging up`() = World().use { w ->
        val ada = w.account("Ada"); val bruno = w.account("Bruno")
        val (toBruno, _) = runBlocking { befriend(ada, bruno) }
        lateinit var keys: (androidx.compose.ui.input.key.KeyEvent) -> Boolean
        stageOf(ada, 980, 640, { CallInside(ada, remembered, {}, { keys = it }) }) {
            runBlocking { ada.parts.calls.start(toBruno, true) }
            wait("the ring") { bruno.phase() == CallPhase.INCOMING }
            rest(600); shot("call/outgoing")
            runBlocking { bruno.parts.calls.accept(true) }
            wait("the call", 25) { ada.phase() == CallPhase.ACTIVE && bruno.phase() == CallPhase.ACTIVE }
            wait("Bruno's picture", 25) { ada.parts.calls.state.value!!.people.single().media.camera }
            rest(2500); shot("call/video")
            press("Call controls"); rest(900); shot("call/video-folded"); assertTrue("folded, the controls are still there", !has("Mute"))
            press("Call controls"); rest(900); assertTrue(has("Mute"))
            press("Share"); rest(500); shot("call/picker"); click("Screen 1")
            wait("our screen at Bruno's") { bruno.parts.calls.state.value!!.people.single().media.screen }
            runBlocking { bruno.parts.calls.startScreen(com.fetch.core.call.ScreenGrant(0, false)) }
            wait("Bruno's screen") { ada.parts.calls.state.value!!.people.single().media.screen }
            rest(2500); shot("call/screen")
            val m = runBlocking { ada.parts.calls.measured() }
            println("measured: $m")
            assertTrue("no pictures came: $m", m.values.single().framesIn > 5)
            hover(300f, 300f); press("Mute"); wait("silence") { !bruno.parts.calls.state.value!!.people.single().media.mic }
            press("Call controls"); rest(900); hover(300f, 300f); shot("call/screen-folded"); assertTrue("nobody can tell that we are muted", told("Microphone off, Sharing your screen"))
            rest(6500); shot("call/screen-quiet"); press("Call controls"); rest(900)
            press("Sounds"); rest(600); shot("call/sounds"); escape()
            press("End"); wait("the end") { bruno.phase() == CallPhase.ENDED || bruno.phase() == null }
            wait("quiet") { ada.phase() == null }
            assertEquals(1, runBlocking { ada.parts.calls.history.first() }.size)
        }
    }

    /** Every way of unfolding has to end with all of the controls in reach, on both sides and on a narrow window. */
    @Test fun `the one button`() = World().use { w ->
        val ada = w.account("Ada")
        val style = mutableStateOf(Unfold.GLITCH); val side = mutableStateOf(CallSide.MIDDLE); val still = mutableStateOf(true)
        val open = mutableStateOf(false); val pressed = mutableListOf<String>()
        stageOf(ada, 348, 300, {
            CompositionLocalProvider(LocalMotion provides still.value) {
                Box(Modifier.fillMaxSize().padding(12.dp)) {
                    BurstMenu(listOf("Mute", "Camera", "Share", "Sounds", "End").map { l -> MenuItem(FetchIcons.Mic, l, ends = l == "End") { pressed += l } }, open.value, { open.value = it }, side.value, style.value, muted = true)
                }
            }
        }) {
            for (move in listOf(true, false)) for (u in Unfold.entries) for (p in CallSide.entries) {
                still.value = move; style.value = u; side.value = p; pressed.clear(); rest(100)
                val name = "$u $p motion $move"
                assertTrue(name, !has("End") && told("Microphone off, Folded"))
                press("Call controls"); rest(800)
                listOf("Mute", "Camera", "Share", "Sounds", "End").forEach { press(it) }
                assertEquals(name, listOf("Mute", "Camera", "Share", "Sounds", "End"), pressed.toList())
                press("Call controls"); rest(600)
            }
        }
    }

    @Test fun `ringing, and busy in another account`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        val second = desk.add(); runBlocking { w.settle(second, "Ada at work") }
        val bruno = w.account("Bruno"); val cleo = w.account("Cleo")
        val (_, toAda) = runBlocking { befriend(ada, bruno) }
        val (_, toWork) = runBlocking { befriend(second, cleo) }
        stageOf(ada, 348, 596, { CallInside(ada, remembered, {}, {}) }) {
            runBlocking { bruno.parts.calls.start(toAda, false) }
            wait("the ring") { ada.phase() == CallPhase.INCOMING }
            rest(700); shot("call/incoming")
            press("Answer"); wait("the call", 25) { ada.phase() == CallPhase.ACTIVE }
            rest(700); shot("call/voice")
            runBlocking { cleo.parts.calls.start(toWork, false) }
            wait("busy") { cleo.parts.calls.state.value?.ended == com.fetch.core.call.EndReason.BUSY }
            assertEquals(null, second.phase())
            press("End"); wait("quiet") { ada.phase() == null }
        }
    }

    @Test fun `cards of news`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        val news = News(Tones()) { true }
        stageOf(ada, 372, 480, {
            Box(Modifier.fillMaxSize().padding(12.dp)) { NewsCards(desk, news, {}, { _, _ -> }) }
        }) {
            val n = news.notifier(ada.id)
            n.message("dm:x", "Bruno", "are you coming tonight?", null); n.message("dm:x", "Bruno", "we start at eight, the usual place, and somebody has to bring the cards", null)
            n.joinRequest("s", "Night Shift", "Cleo")
            n.contactRequest("c", "Dan")
            rest(600); shot("news/cards")
            press("Reply"); rest(400); shot("news/reply")
            n.cancel("dm:x"); rest(400); assertTrue(!sees("Bruno"))
            hover(2f, 2f); wait("they leave", 20) { news.items.value.isEmpty() }
        }
        assertEquals(PresenceStatus.ONLINE, ada.parts.identity.identity.value!!.profile.status)
    }
}
