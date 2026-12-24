package com.fetch.windows

import kotlinx.coroutines.runBlocking
import java.awt.EventQueue
import java.awt.Frame
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.io.File
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

/**
 * Opens the real program, a chat in it, and stops, while Java writes down which classes that takes: see HeadStart.
 * Part of making the installer. It needs `-Dfetch.home` and talks to nobody.
 */
object Rehearsal {
    @JvmStatic fun main(args: Array<String>) {
        val home = File(System.getProperty("fetch.home"))
        home.deleteRecursively()
        runBlocking {
            val a = Account("trial", File(home, "accounts/trial"), Quiet)
            a.parts.settings.update { it.copy(relays = listOf("ws://127.0.0.1:9"), checkUpdates = false) }
            a.parts.identity.create("Rehearsal")
            a.parts.engine.sendText(a.parts.engine.openSaved(), "A **first** line, https://example.com")
            a.close()
        }
        // By name: the tests have a main of their own.
        thread { Class.forName("com.fetch.windows.Start").getMethod("main", Array<String>::class.java).invoke(null, emptyArray<String>()) }
        // The program stays open whatever happens here, so this has to end it, or the build would wait for good.
        val fine = runCatching {
            val end = System.nanoTime() + 180_000_000_000
            while (Frame.getFrames().none { it.isVisible && it.title == "Fetch" }) { check(System.nanoTime() < end) { "no window" }; Thread.sleep(200) }
            Thread.sleep(10_000)
            // The only chat, a little below the search field.
            tap(200, 165)
            Thread.sleep(6_000)
        }.onFailure { it.printStackTrace() }.isSuccess
        Runtime.getRuntime().halt(if (fine) 0 else 1)
    }

    fun tap(x: Int, y: Int) = EventQueue.invokeAndWait {
        val f = Frame.getFrames().first { it.isVisible && it.title == "Fetch" }
        val c = SwingUtilities.getDeepestComponentAt(f, x, y)
        val p = SwingUtilities.convertPoint(f, x, y, c)
        val t = System.currentTimeMillis()
        listOf(
            MouseEvent(c, MouseEvent.MOUSE_MOVED, t, 0, p.x, p.y, 0, false),
            MouseEvent(c, MouseEvent.MOUSE_PRESSED, t + 20, InputEvent.BUTTON1_DOWN_MASK, p.x, p.y, 1, false, MouseEvent.BUTTON1),
            MouseEvent(c, MouseEvent.MOUSE_RELEASED, t + 90, 0, p.x, p.y, 1, false, MouseEvent.BUTTON1),
        ).forEach(Toolkit.getDefaultToolkit().systemEventQueue::postEvent)
    }
}
