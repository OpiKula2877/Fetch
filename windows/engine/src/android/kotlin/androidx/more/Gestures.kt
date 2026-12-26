package androidx.compose.foundation

import androidx.compose.ui.Modifier

/** Nothing on Windows waits for a swipe from the edge of the screen. */
fun Modifier.systemGestureExclusion(): Modifier = this
