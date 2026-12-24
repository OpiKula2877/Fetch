package com.fetch.core.designsystem

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.DialogProperties

/** What Fetch runs on: the Windows half of the phone's file of the same name. */
object Device {
    const val PC = true
    const val NAME = "computer"
    const val SYSTEM = "Windows"
    const val KEYSTORE = "Windows' own key protection"
    const val TAP = "Click"
    const val HOLD = "Right-click"

    /** For dialogs that take the whole window. */
    val wholeScreen = DialogProperties(usePlatformDefaultWidth = false)

    /** There is no other app to hand a text to, so it goes to the clipboard. */
    fun share(context: Context, text: String, title: String) {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null)
    }

    fun openNotificationSettings(context: Context) {
        runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI("ms-settings:notifications")) }
    }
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
