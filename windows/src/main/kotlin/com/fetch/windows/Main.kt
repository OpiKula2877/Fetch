package com.fetch.windows

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import com.fetch.core.protocol.Releases
import kotlinx.coroutines.flow.MutableStateFlow
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.Taskbar
import java.awt.image.BufferedImage
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock

/** One Fetch at a time: two of them would fight over the same accounts. The second one asks the first to show itself. */
private class Only(private val home: File) {
    private var lock: FileLock? = null
    private val wish = File(home, "show")

    fun first(): Boolean {
        home.mkdirs()
        lock = runCatching { RandomAccessFile(File(home, "lock"), "rw").channel.tryLock() }.getOrNull()
        if (lock == null) {
            // There is nothing to wait for, so the bubble needn't come at all.
            Start.done()
            Win.letOthersInFront()
            wish.writeText("")
            // The right to come to the front ends with the one who gave it.
            repeat(20) { if (wish.exists()) Thread.sleep(100) }
            Thread.sleep(300)
        }
        return lock != null
    }

    fun asked(): Boolean = wish.exists() && wish.delete()
}

/** For trials that look at the running app from inside. */
internal var running: Desk? = null

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    val home = Desk.home()
    val only = Only(home)
    if (!only.first()) return
    only.asked()
    // What the libraries unpack stays in our folder, instead of all over the user's.
    val native = File(home, "native").apply { mkdirs() }.path
    listOf("org.sqlite.tmpdir", "jna.tmpdir", "org.bytedeco.javacpp.cachedir").forEach { System.setProperty(it, native) }
    val goals = MutableStateFlow<Pair<String, Goal>?>(null)
    val tones = Tones()
    val news = News(tones)
    val desk = Desk(home, notifier = news::notifier, remind = news::event)
    running = desk
    val pulse = Pulse(home)
    application(exitProcessOnExit = true) {
        var shown by remember { mutableStateOf("--hidden" !in args) }
        var raise by remember { mutableStateOf(0) }
        val stand = remember { CallStand() }
        fun show() { shown = true; raise++ }
        fun quit() { desk.close(); exitApplication() }
        LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(400); if (only.asked()) show() } }
        // The installer can't replace a program that runs.
        LaunchedEffect(Unit) { Updates.quit = { java.awt.EventQueue.invokeLater { quit() } } }
        LaunchedEffect(shown) {
            while (true) {
                val a = desk.accounts.value.firstOrNull { it.parts.settings.current().checkUpdates }
                a?.parts?.updates?.check(now = false, if (shown) Releases.WHEN_OPENED else Releases.IN_BACKGROUND)
                kotlinx.coroutines.delay(3_600_000)
            }
        }
        // In front of somebody the list of chats asks, otherwise a card in the corner.
        LaunchedEffect(Unit) {
            while (true) {
                val a = desk.current.value ?: desk.accounts.value.firstOrNull()
                if (a != null && !desk.isFront && a.parts.updates.due() && news.update(a.id)) a.parts.updates.told()
                kotlinx.coroutines.delay(20_000)
            }
        }
        // Not while somebody is waiting for the window.
        LaunchedEffect(Unit) { kotlinx.coroutines.delay(45_000); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { HeadStart.prepare(home) } } }
        LaunchedEffect(Unit) { near(activeWindow(), Win::inFront).collect(desk::near) }
        val waiting by desk.waiting.collectAsState()
        val tray = rememberTrayState()
        Tray(AppMark, tray, tooltip = if (waiting == 0) "Fetch" else "Fetch · $waiting unread", onAction = ::show, menu = {
            Item("Open Fetch", onClick = ::show)
            Item("Quit", onClick = ::quit)
        })
        val start = remember { desk.state.value }
        val window = rememberWindowState(
            placement = if (start.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            position = start.place(), size = DpSize(start.width.dp, start.height.dp),
        )
        LaunchedEffect(window) {
            snapshotFlow { Triple(window.placement, window.position, window.size) }.collect { (placement, at, size) ->
                desk.change { s ->
                    if (placement != WindowPlacement.Floating) s.copy(maximized = placement == WindowPlacement.Maximized)
                    else s.copy(maximized = false, x = (at as? WindowPosition.Absolute)?.x?.value?.toInt() ?: s.x, y = (at as? WindowPosition.Absolute)?.y?.value?.toInt() ?: s.y, width = size.width.value.toInt(), height = size.height.value.toInt())
                }
            }
        }
        val close = {
            if (!Computer.ways.value.tray) quit() else {
                shown = false
                if (!Computer.ways.value.trayTold) {
                    Computer.change { it.copy(trayTold = true) }
                    tray.sendNotification(Notification("Fetch is still here", "It waits next to the clock, so messages and calls reach you. Right-click it there to quit, or change this in Settings, Notifications."))
                }
            }
        }
        val keys = remember { Keys() }
        val grip = remember { Grip() }
        LaunchedEffect(shown, pulse.life) { if (shown) pulse.watch { !window.isMinimized } }
        CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides pulse.broken) { key(pulse.life) {
            CallWindows(desk, news, tones, stand, onApp = ::show)
            NewsWindow(desk, news) { account, goal -> desk.select(account); goals.value = account to goal; show() }
            Window(onCloseRequest = close, state = window, visible = shown, title = "Fetch", icon = AppMark, onKeyEvent = keys::press) {
                DisposableEffect(Unit) {
                    this@Window.window.minimumSize = Dimension(420, 480)
                    this@Window.window.background = java.awt.Color.BLACK
                    Files.owner = this@Window.window
                    runCatching { Chrome(this@Window.window).apply { free = grip::free; install() } }.onFailure { it.printStackTrace() }
                    val focus = object : java.awt.event.WindowAdapter() {
                        override fun windowGainedFocus(e: java.awt.event.WindowEvent?) = desk.front(true)
                        override fun windowLostFocus(e: java.awt.event.WindowEvent?) = desk.front(this@Window.window.let { it.isVisible && it.ownedWindows.any { w -> w.isFocused } })
                    }
                    this@Window.window.addWindowFocusListener(focus)
                    onDispose { this@Window.window.removeWindowFocusListener(focus) }
                }
                LaunchedEffect(Unit) { pulse.draw() }
                LaunchedEffect(shown) { if (shown) withFrameNanos { }; Start.done() }
                LaunchedEffect(shown) { if (!shown) desk.front(false) }
                LaunchedEffect(waiting) { runCatching { badge(this@Window.window, waiting) } }
                LaunchedEffect(raise) { if (raise > 0) { window.isMinimized = false; this@Window.window.toFront(); this@Window.window.requestFocus() } }
                Shell(
                    desk, keys, grip,
                    window.moves(close),
                    goals, onOpenCall = stand::show, intro = pulse.life == 0 && System.getProperty("fetch.nointro") == null, seen = shown && !window.isMinimized,
                )
            }
        } }
    }
}

/** Where the window was, if that place still exists: a screen may have been unplugged since. */
private fun DeskState.place(): WindowPosition {
    if (x == null || y == null) return WindowPosition.PlatformDefault
    val here = Rectangle(x, y, width, 60)
    val seen = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.any { it.defaultConfiguration.bounds.intersection(here).let { r -> r.width > 100 && r.height > 20 } }
    return if (seen) WindowPosition.Absolute(x.dp, y.dp) else WindowPosition.PlatformDefault
}

/** The number of chats that wait, on Fetch's button in the taskbar. */
private fun badge(window: java.awt.Window, n: Int) {
    if (!Taskbar.isTaskbarSupported() || !Taskbar.getTaskbar().isSupported(Taskbar.Feature.ICON_BADGE_IMAGE_WINDOW)) return
    val picture = if (n == 0) null else BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB).apply {
        createGraphics().run {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            color = java.awt.Color(0xEDEDED); fillOval(0, 0, 32, 32)
            color = java.awt.Color.BLACK
            val text = if (n > 9) "9+" else n.toString()
            font = java.awt.Font("Segoe UI", java.awt.Font.BOLD, if (n > 9) 18 else 23)
            drawString(text, (32 - fontMetrics.stringWidth(text)) / 2, (32 - fontMetrics.height) / 2 + fontMetrics.ascent)
            dispose()
        }
    }
    Taskbar.getTaskbar().setWindowIconBadge(window, picture)
}
