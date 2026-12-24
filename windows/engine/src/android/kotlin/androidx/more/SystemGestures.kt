package androidx.compose.foundation

import androidx.compose.ui.Modifier

/** There are no swipes from the edge to keep away on a computer. */
fun Modifier.systemGestureExclusion(): Modifier = this
