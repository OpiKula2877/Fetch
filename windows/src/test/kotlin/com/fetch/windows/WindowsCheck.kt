package com.fetch.windows

import com.fetch.core.call.CallPhase
import kotlinx.coroutines.runBlocking
import java.awt.Frame
import java.io.File
import java.awt.Window
import javax.swing.SwingUtilities
import kotlin.concurrent.thread
import kotlin.system.measureTimeMillis

/** Goes through the real windows of the app one after another. Run by hand: `<picture script> <folder for pictures>`, with `-Dfetch.fakeMedia=true`. */
object WindowsCheck { @JvmStatic fun main(args: Array<String>) = check(args) }

private fun check(args: Array<String>) {
    val w = World()
    val home = w.folder("home")
    val bruno = w.account("Bruno")
    val toAda = Desk(home, { Quiet }).let { d -> runBlocking { val a = d.current.value!!; w.settle(a, "Ada"); val r = befriend(a, bruno).second; d.close(); r } }
    fun look(name: String) {
        println("$name: " + Window.getWindows().filter { it.isShowing }.joinToString { "${(it as? Frame)?.title} ${it.bounds.let { b -> "${b.x},${b.y} ${b.width}x${b.height}" }}" })
        ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", args[0], "-ProcId", ProcessHandle.current().pid().toString(), "-Out", File(args[1], name).path).inheritIO().start().waitFor()
    }
    fun tell(text: String) = runBlocking { bruno.parts.engine.sendText(toAda, text) }
    fun waitFor(what: String, check: () -> Boolean) = runBlocking { until(what) { check() } }
    thread {
        try {
            waitFor("the window") { Frame.getFrames().any { it.isShowing } }
            Thread.sleep(5_000)
            // Without the focus, as if somebody worked elsewhere.
            SwingUtilities.invokeAndWait { Frame.getFrames().first { it.isShowing }.state = Frame.ICONIFIED }
            Thread.sleep(800)
            tell("are you there?"); tell("one more"); Thread.sleep(1_500); look("card")
            println("call"); runBlocking { bruno.parts.calls.start(toAda, true) }
            waitFor("the ringing window") { Frame.getFrames().count { it.isShowing && it.width in 300..700 && it.height > 500 } > 0 }
            Thread.sleep(1_200); look("ringing"); Thread.sleep(1_500); look("ringing-b"); Thread.sleep(700); look("ringing-c")
            val ada = checkNotNull(running).current.value!!
            println("answered in " + measureTimeMillis { runBlocking { ada.parts.calls.accept(true) } })
            waitFor("the call") { ada.parts.calls.state.value?.phase == CallPhase.ACTIVE }
            Thread.sleep(3_000); look("call")
            SwingUtilities.invokeAndWait { Frame.getFrames().first { it.isShowing && it.title.startsWith("Fetch ·") }.let { it.dispatchEvent(java.awt.event.WindowEvent(it, java.awt.event.WindowEvent.WINDOW_CLOSING)) } }
            Thread.sleep(2_000); look("small")
            runBlocking { bruno.parts.calls.hangUp() }; Thread.sleep(3_500); look("after")
        } catch (e: Throwable) { e.printStackTrace() }
        w.close()
        Runtime.getRuntime().halt(0)
    }
    System.setProperty("fetch.home", home.path)
    Class.forName("com.fetch.windows.Start").getMethod("main", Array<String>::class.java).invoke(null, emptyArray<String>())
}
