package com.fetch.windows

import androidx.compose.ui.test.ExperimentalTestApi
import com.fetch.core.link.Joining
import com.fetch.core.link.Linking
import com.fetch.core.protocol.LinkCode
import com.fetch.feature.settings.SettingsPage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Linking a phone with the mouse, and everything the window says about it. */
@OptIn(ExperimentalTestApi::class)
class LinkLookTest {
    @Test fun `linking, working through the phone and being let go`() = World().use { w ->
        val ada = w.account("Ada"); val bruno = w.account("Bruno")
        val chat = runBlocking { val c = befriend(ada, bruno); bruno.parts.engine.sendText(c.second, "are you there?"); until("it") { ada.texts(c.first).isNotEmpty() }; c.first }
        val desk = w.desk("Home")
        stage(desk, 1000, 720) {
            desk.front(true)
            press("Accounts"); rest(300); shot("link/switcher"); click("Link my phone")
            val pc = desk.current.value!!
            pc.parts.guest.meeting = listOf(w.relay.url)
            wait("a code") { pc.parts.guest.joining.value is Joining.Showing }
            // Asked for before the test could say where to meet: once more with the test's own relay.
            pc.parts.guest.stop(); pc.parts.guest.offer()
            wait("the code again") { pc.parts.guest.joining.value is Joining.Showing && pc.parts.engine.relayStatus.value.any { it.state.name == "CONNECTED" } }
            rest(700); shot("link/code")
            ada.parts.host.meeting = listOf(w.relay.url); ada.parts.host.name = "Ada's phone"
            ada.parts.host.look((pc.parts.guest.joining.value as Joining.Showing).code)
            wait("found") { ada.parts.host.linking.value is Linking.Found }
            rest(700); shot("link/asked")
            ada.parts.host.confirm()
            try { waitText("Bruno") } catch (e: AssertionError) { shot("link/bad"); println("DBG ${ada.parts.host.linking.value} ${pc.parts.guest.joining.value} ${pc.parts.guest.state.value} linked=${pc.parts.identity.linked} chats=${runBlocking { pc.parts.chats.conversations().first().map { it.title } }}"); throw e }; rest(900); shot("link/linked")
            click("Bruno"); rest(400); say("yes, on a computer")
            wait("Bruno has it") { runBlocking { "yes, on a computer" in bruno.texts("dm:${ada.me}") } }
            rest(700); shot("link/chat")
            keys.go(Paths.settings(SettingsPage.STORAGE)); rest(500); assertTrue(sees("Unlink this computer")); assertTrue(!sees("Export encrypted backup")); shot("link/storage")
            keys.go(Paths.settings(SettingsPage.ROOT)); rest(400); assertTrue("only on a phone", !sees("Linked computers"))
            press("Accounts"); rest(400); shot("link/accounts"); escape()
            // The phone goes out of reach.
            w.close("Ada")
            wait("it to be noticed", 60) { !pc.parts.guest.state.value.there }
            keys.go(Paths.conversation(chat)); rest(300); say("for later"); rest(900); shot("link/offline")
            val again = w.reopen("Ada")
            wait("the phone is back", 60) { pc.parts.guest.state.value.there }
            wait("it left", 40) { runBlocking { "for later" in bruno.texts("dm:${again.me}") } }
            runBlocking { again.parts.host.remove(again.parts.host.linked.first().single().id) }
            waitText("Ada was unlinked"); rest(400); shot("link/gone"); click("OK")
            wait("only the other account is left", 20) { desk.accounts.value.size == 1 }
            assertEquals("Home", desk.current.value!!.parts.identity.identity.value!!.profile.displayName)
        }
    }

    @Test fun `on the phone`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        ada.parts.host.meeting = listOf(w.relay.url); ada.parts.host.name = "Ada's phone"
        stageOf(ada, 400, 760, { androidx.compose.foundation.layout.Box { com.fetch.feature.settings.SettingsScreen(SettingsPage.COMPUTERS, {}, {}, {}, {}) } }) {
            rest(500); shot("link/phone-empty")
            click("Link a computer"); rest(400); click("Type it"); rest(300); shot("link/phone-type")
            val pc = w.empty("pc"); pc.parts.guest.meeting = listOf(w.relay.url); pc.parts.guest.offer()
            wait("a code") { pc.parts.guest.joining.value is Joining.Showing && pc.parts.engine.relayStatus.value.any { it.state.name == "CONNECTED" } }
            fill("xxxx xxxx xxxx xxxx xxxx xxxx xxxx", LinkCode.spoken((pc.parts.guest.joining.value as Joining.Showing).code)); rest(200)
            click("Look for it"); wait("found") { ada.parts.host.linking.value is Linking.Found }
            rest(400); shot("link/phone-confirm")
            click("Link it"); wait("done", 30) { pc.parts.guest.joining.value is Joining.Linked }
            rest(2500); shot("link/phone-list")
            press("Remove ${runBlocking { ada.parts.host.linked.first().single().name }}"); rest(300); shot("link/phone-remove"); click("Remove")
            wait("gone") { pc.parts.guest.gone.value }
        }
    }
}
