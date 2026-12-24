@file:OptIn(ExperimentalComposeUiApi::class)

package com.fetch.windows

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Component
import java.awt.Container
import java.awt.Window
import java.io.File
import java.nio.file.Files
import kotlin.concurrent.thread

/** Real little windows, because it is a real window that has to come back. */
class PulseTest {
    private var broken by mutableStateOf(0)
    private var over by mutableStateOf(false)
    @Volatile private var drawn = 0
    @Volatile private var window: Window? = null

    private fun open(pulse: Pulse) = thread {
        application(exitProcessOnExit = false) {
            LaunchedEffect(over) { if (over) exitApplication() }
            LaunchedEffect(pulse.life) { pulse.watch { true } }
            CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides pulse.broken) { key(pulse.life) {
                Window({}, rememberWindowState(size = DpSize(160.dp, 90.dp)), undecorated = true, focusable = false, title = "Pulse") {
                    LaunchedEffect(Unit) { this@PulseTest.window = this@Window.window; pulse.draw() }
                    if (broken == pulse.life + 1) error("a secret message")
                    SideEffect { drawn = pulse.life + 1 }
                    Box(androidx.compose.ui.Modifier)
                }
            } }
        }
    }

    private fun until(what: String, ok: () -> Boolean) { val end = System.currentTimeMillis() + 30_000; while (!ok()) { assertTrue("waited for $what", System.currentTimeMillis() < end); Thread.sleep(50) } }

    @Test fun `a window that breaks is built again and says nothing of what was in it`() {
        val home = Files.createTempDirectory("pulse").toFile()
        val pulse = Pulse(home, beat = 200, present = { true })
        val app = open(pulse)
        until("the window") { drawn == 1 }
        broken = 1
        until("the new window") { drawn == 2 }
        over = true; app.join(10_000)
        val said = File(home, "errors.txt").readText()
        assertTrue(said, "java.lang.IllegalStateException" in said && "PulseTest" in said)
        assertFalse(said, "secret" in said)
    }

    @Test fun `a window that stops drawing is built again, one that draws is left alone`() {
        val pulse = Pulse(Files.createTempDirectory("pulse").toFile(), patience = 10, beat = 200, present = { true })
        val app = open(pulse)
        until("the window") { drawn == 1 && window != null }
        Thread.sleep(5_000)
        assertEquals(0, pulse.life)
        java.awt.EventQueue.invokeAndWait { stopDrawing(window!!) }
        until("the new window") { drawn == 2 }
        Thread.sleep(4_000)
        assertEquals(1, pulse.life)
        over = true; app.join(10_000)
    }

    /** What a lost picture card does: nobody asks for the next frame any more. */
    private fun stopDrawing(w: Window) {
        fun all(c: Component): List<Component> = listOf(c) + if (c is Container) c.components.flatMap(::all) else emptyList()
        fun Any.piece(name: String): Any? = generateSequence<Class<*>>(javaClass) { it.superclass }.firstNotNullOfOrNull { k -> k.declaredFields.firstOrNull { it.name == name } }?.let { it.isAccessible = true; it.get(this) }
        val layer = all(w).first { it.piece("redrawerManager") != null }
        val redrawer = layer.piece("redrawerManager")!!.piece("redrawer")!!
        val frames = redrawer.piece("frameDispatcher")!!
        frames.javaClass.getMethod("cancel").invoke(frames)
    }
}
