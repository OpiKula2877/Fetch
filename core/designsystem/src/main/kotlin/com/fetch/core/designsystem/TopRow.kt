package com.fetch.core.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.onConsumedWindowInsetsChanged
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Leaves the space of the clock and of a camera in the upper edge, for what would lie under them. */
@Composable
fun Modifier.belowCamera(): Modifier = windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout.only(WindowInsetsSides.Top)))

/**
 * The uppermost row of a screen. It goes right up to the edge, next to a camera there. Only when the camera would cover
 * something, the row moves below it. [reach]: how much of its place [middle] really fills, in pixels. Null: all of it.
 */
@Composable
fun TopRow(
    start: @Composable RowScope.() -> Unit,
    end: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 52.dp,
    reach: Int? = null,
    middle: @Composable () -> Unit = {},
) {
    val hole = cameraHole()
    // What somebody above already left free. Read while measuring: it changes as the clock comes and goes.
    var taken by remember { mutableStateOf(WindowInsets(0)) }
    Layout(
        {
            Row(verticalAlignment = Alignment.CenterVertically, content = start)
            Box(contentAlignment = Alignment.CenterStart, propagateMinConstraints = false) { middle() }
            Row(verticalAlignment = Alignment.CenterVertically, content = end)
        },
        modifier.fillMaxWidth().onConsumedWindowInsetsChanged { taken = it },
    ) { (a, b, c), limits ->
        val high = height.roundToPx()
        val width = limits.maxWidth
        val loose = Constraints(maxWidth = width, maxHeight = high)
        val last = c.measure(loose)
        val first = a.measure(loose.copy(maxWidth = (width - last.width).coerceAtLeast(0)))
        val room = (width - first.width - last.width).coerceAtLeast(0)
        val between = b.measure(Constraints(minWidth = room, maxWidth = room, maxHeight = high))
        val used = first.width + (reach ?: room).coerceAtMost(room)
        val covered = hole != null && (hole.left < used || hole.right > width - last.width)
        val down = if (covered) (hole!!.bottom - taken.getTop(this)).coerceAtLeast(0) else 0
        layout(width, high + down) {
            first.placeRelative(0, down + (high - first.height) / 2)
            between.placeRelative(first.width, down + (high - between.height) / 2)
            last.placeRelative(width - last.width, down + (high - last.height) / 2)
        }
    }
}
