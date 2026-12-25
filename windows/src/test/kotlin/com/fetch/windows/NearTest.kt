package com.fetch.windows

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When Fetch locks itself, and how it is opened again. */
@OptIn(ExperimentalTestApi::class)
class NearTest {
    @Test fun `from one window of Fetch to another is not leaving`() = runBlocking {
        val active = MutableStateFlow(true); var ours = true
        val told = mutableListOf<Boolean>()
        val job = launch { near(active) { ours }.collect { told += it } }
        delay(50)
        // The chat loses the focus, a moment later the call has it.
        active.value = false; delay(60); active.value = true; delay(400)
        assertEquals(listOf(true), told)
        // A window that Windows drew for us, such as the choice of a file: Java knows none, Windows does.
        active.value = false; delay(900)
        assertEquals(listOf(true), told)
        // On to another program from there.
        ours = false; delay(900)
        assertEquals(listOf(true, false), told)
        active.value = true; delay(100)
        assertEquals(listOf(true, false, true), told)
        job.cancel()
    }

    @Test fun `the backdrop rests while the user is in another program`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        runBlocking { ada.parts.settings.update { it.copy(scene = "leaf", sceneStrength = 160, sceneSpeed = 200) } }
        stage(desk, 900, 600) {
            waitText("Messages")
            fun look(): IntArray { ui.waitForIdle(); val p = ui.captureToImage().toAwtImage(); return p.getRGB(0, 0, p.width, p.height, null, 0, p.width) }
            fun moves(): Boolean { val before = look(); rest(1_500); return !before.contentEquals(look()) }
            assertTrue("before it was ever in front", moves())
            desk.front(true); rest(300); assertTrue("in front", moves())
            desk.front(false); rest(2_000); assertTrue("just left", moves())
            rest(4_000); assertFalse("left for good", moves())
            desk.front(true); rest(300); assertTrue("back again", moves())
        }
    }

    /** With real windows, which come up for a moment: -Dfetch.windows=true. */
    @Test fun `two real windows`() = runBlocking {
        org.junit.Assume.assumeTrue(System.getProperty("fetch.windows") == "true")
        val told = mutableListOf<Boolean>()
        val job = launch(kotlinx.coroutines.Dispatchers.Default) { near(activeWindow(), Win::inFront).collect { told += it } }
        val two = List(2) { i -> javax.swing.JFrame("Fetch test $i").apply { setBounds(80 + 260 * i, 80, 240, 120) } }
        two.forEach { f -> javax.swing.SwingUtilities.invokeAndWait { f.isVisible = true; f.toFront() }; delay(700) }
        repeat(2) { two.forEach { f -> javax.swing.SwingUtilities.invokeAndWait { f.toFront(); f.requestFocus() }; delay(500) } }
        println("NEAR while open $told")
        val open = told.toList()
        javax.swing.SwingUtilities.invokeAndWait { two.forEach { it.dispose() } }; delay(1_200)
        println("NEAR after closing $told")
        job.cancel()
        assertTrue("never away between two of ours", open.dropWhile { !it }.all { it } && true in open)
        assertFalse(told.last())
    }

    @Test fun `a call in its own window keeps the chats open, another program locks them`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        runBlocking {
            ada.parts.settings.update { it.copy(appLockDelaySeconds = 0) }
            ada.parts.lock.setPin("2468")
            desk.near(true); desk.front(true); delay(200)
            // The main window is no longer in front, the call is.
            desk.front(false); delay(200); desk.front(true); delay(300)
            assertFalse(ada.parts.lock.locked.value)
            desk.front(false); desk.near(false); delay(200); desk.near(true); desk.front(true)
            until("it is locked") { ada.parts.lock.locked.value }
        }
        stage(desk, 1000, 700) {
            waitText("// locked")
            type(listOf(Key.Two, Key.NumPad4)); shot("lock/typed"); type(listOf(Key.Nine, Key.Backspace))
            assertTrue(ada.parts.lock.locked.value)
            type(listOf(Key.NumPad6, Key.Eight))
            wait("it is open") { !ada.parts.lock.locked.value }
        }
    }

    @Test fun `a new PIN can be typed too`() = World().use { w ->
        val desk = w.desk("Ada"); val lock = desk.current.value!!.parts.lock
        stage(desk, 1000, 700) {
            waitText("Messages"); rest(300); keys.go(Paths.settings(com.fetch.feature.settings.SettingsPage.SECURITY)); rest(500); shot("lock/page")
            click("Lock with PIN"); waitText("Choose a PIN")
            type(listOf(Key.One, Key.NumPad3, Key.Five, Key.Seven, Key.Nine, Key.Enter)); waitText("Confirm")
            type(listOf(Key.NumPad1, Key.Three, Key.NumPad5, Key.NumPad7, Key.NumPad9, Key.NumPadEnter))
            wait("the PIN is set") { lock.hasPin }
            assertEquals(5, lock.pinLength)
        }
    }
}
