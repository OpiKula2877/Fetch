package com.fetch.core.designsystem

import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

val PlateShape: Shape = RoundedCornerShape(14.dp)

/** True inside whatever is solid itself, such as a sheet or a frame. No frame is drawn in there. */
val LocalOnPlate = staticCompositionLocalOf { false }

/** [on] instead of an if around it, so that what is inside keeps its state when the scene is switched on or off. */
@Composable
fun OnPlate(on: Boolean = true, content: @Composable () -> Unit) = CompositionLocalProvider(LocalOnPlate provides (on || LocalOnPlate.current), content = content)

/** Whether something moves behind the app, so that text needs a [plate] to be read on. */
@Composable
fun plated(): Boolean = !LocalOnPlate.current && LocalScene.current.let { it != null && it.preset != Preset.NONE }

/**
 * A frame that darkens the scene behind text, for whatever lies straight on it. Without a scene there is none, and
 * nothing moves. [gap] keeps it away from its neighbours. Goes before anything that can be pressed, to cut that to shape.
 */
@Composable
fun Modifier.plate(shape: Shape = PlateShape, gap: Boolean = true): Modifier {
    val s = LocalScene.current
    if (s == null || !plated()) return this
    val c = Fetch.colors
    // How dark it is gets read only while drawing, so that dragging the slider composes nothing again.
    return then(if (gap) Modifier.padding(horizontal = 6.dp, vertical = 3.dp) else Modifier).clip(shape).drawBehind { drawRect(c.surface.copy(alpha = s.plate)) }.border(0.5.dp, c.hairline, shape)
}

/** How far a card stays from the edge of the page: as far as the frames around it. */
@Composable
fun plateEdge(): Dp = if (plated()) 6.dp else 16.dp

/** One frame around everything on a page that is a form. The words stand where they do without it. */
@Composable
fun Modifier.framedPage(): Modifier =
    if (plated()) wrapContentHeight(Alignment.Top).padding(horizontal = 6.dp, vertical = 8.dp).plate(gap = false).padding(start = 10.dp, end = 10.dp, bottom = 14.dp) else padding(horizontal = 16.dp)

/** Words that stand alone on a page, in a frame that fits them. */
@Composable
fun Modifier.plateAround(horizontal: Dp = 16.dp, vertical: Dp = 12.dp): Modifier = if (plated()) plate(gap = false).padding(horizontal, vertical) else this
