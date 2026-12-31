package com.fetch.core.designsystem

import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** How long the bar with the clock stays after a finger pulled it down. */
private const val CLOCK_STAYS = 3_000L

/**
 * Puts away the bar with the clock and the battery. A finger from the very top brings it back for a moment, and
 * [BelowClock] makes room for it meanwhile. Every window has to do this for itself: Android asks the one in front.
 */
fun Window.putClockAway() {
    if (Build.VERSION.SDK_INT >= 28) attributes = attributes.apply {
        // Without the bar Android would leave a black stripe next to the camera.
        layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
    val bars = WindowCompat.getInsetsController(this, decorView)
    bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
    bars.hide(WindowInsetsCompat.Type.statusBars())
    val away = Runnable { bars.hide(WindowInsetsCompat.Type.statusBars()) }
    var there = false
    ViewCompat.setOnApplyWindowInsetsListener(decorView) { v, insets ->
        val now = insets.isVisible(WindowInsetsCompat.Type.statusBars())
        if (now != there) { there = now; v.removeCallbacks(away); if (now) v.postDelayed(away, CLOCK_STAYS) }
        ViewCompat.onApplyWindowInsets(v, insets)
    }
}

/** For what opens in a window of its own, like a sheet or a dialog. */
@Composable
internal fun ClockStaysAway() {
    val view = LocalView.current
    DisposableEffect(view) {
        (view.parent as? DialogWindowProvider)?.window?.putClockAway()
        onDispose { }
    }
}

/** Everything there is on the screen. It gets smaller while the clock is there, which stands on black. */
@Composable
fun BelowClock(content: @Composable () -> Unit) = Column(Modifier.fillMaxSize()) {
    Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Color.Black))
    Box(Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(WindowInsets.statusBars)) { content() }
}

/** Where the front camera is in the upper edge, in pixels of the window. */
@Composable
internal fun cameraHole(): IntRect? {
    val view = LocalView.current
    // Read so that this runs again once the window knows.
    val top = WindowInsets.displayCutout.getTop(LocalDensity.current)
    return remember(view, top) {
        if (Build.VERSION.SDK_INT < 29 || top == 0) null
        else view.rootWindowInsets?.displayCutout?.boundingRectTop?.takeIf { !it.isEmpty }?.let { IntRect(it.left, it.top, it.right, it.bottom) }
    }
}
