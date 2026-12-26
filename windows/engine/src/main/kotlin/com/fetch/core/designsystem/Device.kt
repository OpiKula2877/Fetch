package com.fetch.core.designsystem

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fetch.windows.Files
import com.fetch.windows.Shield
import java.io.File

/** What Fetch runs on: the Windows half of the phone's file of the same name. */
object Device {
    const val PC = true
    const val NAME = "computer"
    const val SYSTEM = "Windows"
    const val KEYSTORE = "Windows' own key protection"
    const val TAP = "Click"
    const val HOLD = "Right-click"

    /** There is no other app to hand a text to, so it goes to the clipboard. */
    fun share(context: Context, text: String, title: String) {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null)
    }

    /** Puts a copy of a picture or a film into the downloads and says where that is. Nothing there is ever replaced. */
    fun keep(context: Context, file: File, name: String, mime: String): String? {
        val dir = Files.downloads.apply { mkdirs() }
        val free = generateSequence(1) { it + 1 }.map { n -> File(dir, if (n == 1) name else "${name.substringBeforeLast('.')} ($n).${name.substringAfterLast('.')}") }.first { !it.exists() }
        try { file.copyTo(free) } catch (e: Exception) { free.delete(); throw e }
        return "Downloads"
    }

    fun openNotificationSettings(context: Context) {
        runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI("ms-settings:notifications")) }
    }
}

/**
 * How many things lie over a whole window, its title bar included. Windows would take a press up there for moving the
 * window, and never pass it on to a button that is drawn over the bar.
 */
class Covers {
    private val open = java.util.concurrent.atomic.AtomicInteger()
    val any: Boolean get() = open.get() > 0
    @Composable fun Cover() = DisposableEffect(this) { open.incrementAndGet(); onDispose { open.decrementAndGet() } }
}

val LocalCovers = staticCompositionLocalOf { Covers() }

/** Something that takes the whole window until it is closed. What is [secret] stays out of screenshots and recordings. */
@Composable
fun WholeScreen(onDismiss: () -> Unit, secret: Boolean = false, content: @Composable () -> Unit) {
    if (LocalLocked.current) return
    LocalCovers.current.Cover()
    if (secret) DisposableEffect(Unit) { Shield.raise(); onDispose { Shield.lower() } }
    // Pages of the window go without a way back when there is nothing behind them. Here there always is.
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) { CompositionLocalProvider(LocalBackShown provides true, content) }
}

/** The right button does what holding a finger does on a phone. */
fun Modifier.rightClick(run: (() -> Unit)?): Modifier = if (run == null) this else composed {
    val latest by rememberUpdatedState(run)
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent()
                if (e.type == PointerEventType.Press && e.button == PointerButton.Secondary && e.changes.none { it.isConsumed }) { e.changes.forEach { it.consume() }; latest() }
            }
        }
    }
}
