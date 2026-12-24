package com.fetch.feature.conversation

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/** Android 14+ tells apps when the user screenshots them; we tell the other side. */
@Composable
fun ScreenshotWatcher(enabled: Boolean, onScreenshot: () -> Unit) {
    if (Build.VERSION.SDK_INT < 34 || !enabled) return
    val activity = LocalContext.current as? Activity ?: return
    DisposableEffect(activity) {
        val cb = Activity.ScreenCaptureCallback { onScreenshot() }
        runCatching { activity.registerScreenCaptureCallback(activity.mainExecutor, cb) }
        onDispose { runCatching { activity.unregisterScreenCaptureCallback(cb) } }
    }
}

/** Keeps screenshots and recordings out while something burns. */
private object Secrecy { var open = 0 }

@Composable
internal fun NoScreenshots() {
    val window = (LocalContext.current as? Activity)?.window ?: return
    DisposableEffect(window) {
        if (Secrecy.open++ == 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (--Secrecy.open == 0) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}
