package com.fetch.windows

import androidx.compose.ui.test.ExperimentalTestApi
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Walks through the window and leaves pictures of it in build/shots. */
@OptIn(ExperimentalTestApi::class)
class LookTest {
    @Test fun `the window`() = World().use { w ->
        val desk = w.desk("Ada")
        val ada = desk.current.value!!
        val bruno = w.account("Bruno")
        val mia = w.account("Mia")
        runBlocking {
            val (a, b) = befriend(ada, bruno)
            befriend(ada, mia)
            a.let { chat ->
                bruno.parts.engine.sendText(b, "ahoj, jsi na pc?")
                until("first") { ada.texts(chat).size == 1 }
                ada.parts.engine.sendText(chat, "jo, právě jsem si to nainstalovala")
                ada.parts.engine.sendText(chat, "volám ti za chvíli")
                until("mine") { bruno.texts(b).size == 3 }
                bruno.parts.engine.sendText(b, "dobře, dodělám kafe a jsem tam. Mám ti toho hodně co říct, takže si na to udělej aspoň hodinu času")
                until("last") { ada.texts(chat).size == 4 }
            }
            ada.parts.engine.createGroup("Crew", listOf(bruno.me, mia.me))
            val server = ada.parts.servers.create("Night Shift", 0xFF7C5CFF)
        }
        stage(desk) {
            waitText("Bruno"); rest(800); shot("1-home")
            click("Bruno"); waitText("volám ti za chvíli"); rest(1200); shot("2-chat")
            keys.left(); rest(500); shot("3-no-list")
            keys.right(); rest(500); shot("4-only-chat")
            keys.left(); keys.right(); rest(400)
            press("Night Shift"); rest(800); shot("5-server")
            click("general"); rest(900); shot("6-room")
            press("Accounts"); rest(300); shot("7-accounts"); keys.up()
        }
        stage(desk, 1180, 760) {
            menu("Bruno"); shot("8-menu")
        }
        stage(desk, 1180, 760) {
            click("Bruno"); rest(400); menu("volám ti za chvíli"); rest(300); shot("9-message-menu")
        }
        stage(desk, 1180, 760) {
            waitText("Bruno"); press("Settings"); rest(400); shot("10-settings"); click("Appearance"); rest(500); shot("11-appearance")
        }
        stage(desk, 560, 760) {
            waitText("Bruno"); rest(300); shot("12-narrow"); click("Bruno"); rest(500); shot("13-narrow-chat")
        }
    }
}
