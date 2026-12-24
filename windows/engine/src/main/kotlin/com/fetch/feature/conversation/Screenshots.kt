package com.fetch.feature.conversation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.fetch.windows.Shield

/** Windows doesn't tell apps about screenshots, so there is nothing to pass on. */
@Composable
fun ScreenshotWatcher(enabled: Boolean, onScreenshot: () -> Unit) = Unit

/** Keeps screenshots and recordings out while something burns: they show the window as black. */
@Composable
internal fun NoScreenshots() {
    DisposableEffect(Unit) { Shield.raise(); onDispose { Shield.lower() } }
}
