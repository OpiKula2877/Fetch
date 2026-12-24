@file:OptIn(ExperimentalComposeUiApi::class)

package com.fetch.windows

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.DefaultWindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import kotlinx.coroutines.delay
import java.awt.EventQueue
import java.io.File
import java.time.LocalDateTime

/**
 * Keeps the window alive. When something in it breaks, or it stops drawing, it is built anew; chats, calls and hosted
 * servers live outside of it and go on. What happened stays in a small file on this computer.
 */
class Pulse(home: File, private val patience: Int = 6, private val beat: Long = 5_000, private val present: () -> Boolean = Win::present) {
    /** Changes when the windows have to be built again. */
    var life by mutableStateOf(0)
        private set

    private val log = File(home, "errors.txt")
    private val rebuilt = ArrayDeque<Long>()
    @Volatile private var missed = 0
    @Volatile private var drew = false

    val broken = WindowExceptionHandlerFactory { window ->
        WindowExceptionHandler { e ->
            note(e)
            // Whatever breaks again and again has to say so and end.
            if (!again()) DefaultWindowExceptionHandlerFactory.exceptionHandler(window).onException(e)
        }
    }

    init {
        Thread.setDefaultUncaughtExceptionHandler { thread, e -> e.printStackTrace(); note(e, thread.name) }
    }

    /** Runs in the window: only a window that draws gets past every turn. */
    suspend fun draw() { drew = false; while (true) { withFrameNanos { }; drew = true; missed = 0; delay(beat) } }

    /** Runs outside of it, while the window can be seen. */
    suspend fun watch(seen: () -> Boolean) {
        missed = 0
        while (true) {
            delay(beat)
            // Counted in turns and not in time, or a computer waking up would look like a window that stopped.
            if (!seen() || !present()) missed = 0
            // A new window that hasn't drawn either would not be helped by another one.
            else if (++missed >= patience && drew) { missed = 0; note(IllegalStateException("The window stopped drawing")); again() }
        }
    }

    private fun again(): Boolean {
        val now = System.nanoTime()
        synchronized(rebuilt) {
            while (rebuilt.isNotEmpty() && now - rebuilt.first() > 60_000_000_000) rebuilt.removeFirst()
            if (rebuilt.size >= 3) return false
            rebuilt += now
        }
        EventQueue.invokeLater { life++ }
        return true
    }

    /** Kinds and places only. What an error says could hold a piece of a message. */
    @Synchronized private fun note(e: Throwable, thread: String = "window") = runCatching {
        if (log.length() > 200_000) log.writeText("")
        log.appendText(buildString {
            appendLine("${LocalDateTime.now().withNano(0)} Fetch ${Updates.installed}, $thread")
            generateSequence(e) { it.cause }.take(5).forEach { c -> appendLine("  ${c.javaClass.name}"); c.stackTrace.take(30).forEach { appendLine("    at $it") } }
        })
    }
}
