package com.fetch.feature.conversation

import androidx.compose.runtime.Composable

/** Windows doesn't tell apps about screenshots, so there is nothing to pass on. */
@Composable
fun ScreenshotWatcher(enabled: Boolean, onScreenshot: () -> Unit) = Unit
