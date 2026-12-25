package com.fetch.feature.stories

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fetch.core.designsystem.Fetch

internal val WheelRed = Color(0xFFC8323A)
internal val WheelBlack = Color(0xFF17171A)

private const val PARTS = 18
private const val PART = 360f / PARTS

/** How far to turn from [from] so that the pointer ends in the middle of a red or black part, after a few rounds. */
fun landing(from: Float, red: Boolean): Float {
    // Red parts are the even ones, and part 0 is under the pointer when nothing is turned.
    val end = -(if (red) 0 else 1) * PART
    val round = (((end - from) % 360f) + 360f) % 360f
    return from + 4 * 360f + round
}

/** Which colour the pointer shows when the wheel is turned by [angle]. */
fun redAt(angle: Float): Boolean = Math.floorMod(Math.round(-angle / PART), PARTS) % 2 == 0

/** Red and black in turns. It goes round while [turning], and comes to rest on [red] once that is known. */
@Composable
internal fun Wheel(turning: Boolean, red: Boolean?, onRest: () -> Unit, modifier: Modifier = Modifier) {
    val c = Fetch.colors
    val angle = remember { Animatable(0f) }
    val rest by rememberUpdatedState(onRest)
    LaunchedEffect(turning, red) {
        if (red != null) {
            angle.animateTo(landing(angle.value, red), tween(4_200, easing = CubicBezierEasing(0.12f, 0.7f, 0.18f, 1f)))
            rest()
        } else if (turning) while (true) angle.animateTo(angle.value + 360f, tween(900, easing = LinearEasing))
    }
    Canvas(modifier.aspectRatio(1f).semantics { contentDescription = if (red == null) "The wheel" else if (turning) "The wheel is turning" else "The wheel stopped on ${if (red) "red" else "black"}" }) {
        val r = size.minDimension / 2; val mid = Offset(r, r); val line = r * 0.02f
        repeat(PARTS) { i ->
            drawArc(if (i % 2 == 0) WheelRed else WheelBlack, -90f - PART / 2 + i * PART + angle.value, PART, true, Offset(r * 0.06f, r * 0.06f), Size(r * 1.88f, r * 1.88f))
        }
        drawCircle(c.strokeStrong, r * 0.94f, mid, style = Stroke(line * 1.5f))
        drawCircle(c.surfaceHigh, r * 0.46f, mid)
        drawCircle(c.strokeStrong, r * 0.46f, mid, style = Stroke(line))
        drawPath(Path().apply { moveTo(r - r * 0.1f, 0f); lineTo(r + r * 0.1f, 0f); lineTo(r, r * 0.2f); close() }, c.text)
    }
}
