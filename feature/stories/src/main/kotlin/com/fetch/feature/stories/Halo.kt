package com.fetch.feature.stories

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchColors
import com.fetch.core.designsystem.LocalMotion
import com.fetch.core.designsystem.rememberSlowTicker

/** How long the light takes once around, in ms. */
private const val ROUND = 3_600L

/** What nobody should miss: the accent that is set, or green as long as that is only a shade of grey, like the usual one. */
internal val FetchColors.calling: List<Color> get() = listOfNotNull(accent, accent2).filter { maxOf(it.red, it.green, it.blue) - minOf(it.red, it.green, it.blue) > 0.12f }.ifEmpty { listOf(live) }

/**
 * A ring around a picture, one part for each thing its owner shows. Parts that are [fresh] have the colour and a light
 * that runs around them; those we have seen are thin and grey. Without any there is no ring.
 */
@Composable
internal fun Modifier.halo(fresh: List<Boolean>): Modifier {
    if (fresh.isEmpty()) return this
    val seen = SolidColor(Fetch.colors.strokeStrong)
    val colours = Fetch.colors.calling
    val rest = remember(colours) { if (colours.size > 1) Brush.linearGradient(colours) else SolidColor(colours[0]) }
    val light = remember(colours) {
        val c = colours[0]; val tip = lerp(c, Color.White, 0.55f)
        Brush.sweepGradient(0f to c.copy(alpha = 0f), 0.45f to c.copy(alpha = 0f), 0.85f to c, 0.97f to tip, 1f to tip.copy(alpha = 0f))
    }
    val now = if (LocalMotion.current && fresh.any { it }) rememberSlowTicker() else null
    return drawBehind {
        val w = 2.5.dp.toPx(); val n = fresh.size
        // Many parts leave no room for gaps as wide as those between two.
        val gap = if (n == 1) 0f else (150f / n).coerceAtMost(14f)
        val one = 360f / n
        fun DrawScope.part(i: Int, brush: Brush, wide: Float, alpha: Float = 1f, turned: Float = 0f) =
            drawArc(brush, -90f + i * one + gap / 2 - turned, one - gap, false, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), alpha, Stroke(wide, cap = StrokeCap.Round))
        fresh.forEachIndexed { i, new -> if (new) part(i, rest, w, if (now == null) 1f else 0.5f) else part(i, seen, w * 0.6f) }
        if (now == null) return@drawBehind
        val turn = now.value % ROUND * 360f / ROUND
        rotate(turn) { fresh.forEachIndexed { i, new -> if (new) { part(i, light, w * 2.2f, 0.22f, turn); part(i, light, w, 1f, turn) } } }
    }
}
