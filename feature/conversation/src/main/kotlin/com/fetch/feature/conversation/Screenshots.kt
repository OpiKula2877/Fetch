package com.fetch.feature.conversation

import android.app.Activity
import android.os.Build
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
