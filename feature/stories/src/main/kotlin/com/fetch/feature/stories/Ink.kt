package com.fetch.feature.stories

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/** Runs through the middle between every two points, so that no corner is left of a quick finger. */
internal fun pathOf(p: FloatArray) = Path().apply {
    if (p.size < 2) return@apply
    moveTo(p[0], p[1])
    if (p.size == 2) { lineTo(p[0] + 0.1f, p[1]); return@apply }
    for (i in 2 until p.size - 2 step 2) quadraticTo(p[i], p[i + 1], (p[i] + p[i + 2]) / 2, (p[i + 1] + p[i + 3]) / 2)
    lineTo(p[p.size - 2], p[p.size - 1])
}

/** The two short lines at the end of an arrow. They point where its last stretch went, not where the finger trembled. */
internal fun headOf(p: FloatArray, wide: Float) = Path().apply {
    if (p.size < 4) return@apply
    val x = p[p.size - 2]; val y = p[p.size - 1]
    var i = p.size - 4
    while (i > 0 && hypot(x - p[i], y - p[i + 1]) < wide * 2.5f + 20f) i -= 2
    val a = atan2(y - p[i + 1], x - p[i]); val long = max(48f, wide * 3.4f)
    moveTo(x - cos(a - 0.6f) * long, y - sin(a - 0.6f) * long); lineTo(x, y); lineTo(x - cos(a + 0.6f) * long, y - sin(a + 0.6f) * long)
}

/** A drawing, in pixels of the story. The eraser only takes from the drawing, never from what is under it. */
internal fun DrawScope.drawing(lines: List<Line>) {
    if (lines.isEmpty()) return
    val rubbed = lines.any { it.nib == Nib.ERASER }
    if (rubbed) drawIntoCanvas { it.saveLayer(Rect(0f, 0f, WIDE, TALL), Paint()) }
    lines.forEach { l ->
        val c = Color(l.colour)
        fun stroke(k: Float) = Stroke(l.wide * k, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (l.nib) {
            Nib.FILL -> drawRect(c, Offset.Zero, Size(WIDE, TALL))
            Nib.PEN -> drawPath(l.path, c, style = stroke(1f))
            Nib.ARROW -> { drawPath(l.path, c, style = stroke(1f)); drawPath(l.head, c, style = stroke(1f)) }
            Nib.MARKER -> drawPath(l.path, c, alpha = 0.45f, style = Stroke(l.wide * 2.4f, cap = StrokeCap.Square, join = StrokeJoin.Round))
            Nib.NEON -> {
                drawPath(l.path, c, alpha = 0.13f, style = stroke(3.4f)); drawPath(l.path, c, alpha = 0.2f, style = stroke(2.4f)); drawPath(l.path, c, alpha = 0.55f, style = stroke(1.5f))
                drawPath(l.path, Color.White, style = stroke(0.62f))
            }
            Nib.ERASER -> drawPath(l.path, Color.Black, style = stroke(1.6f), blendMode = BlendMode.Clear)
        }
    }
    if (rubbed) drawIntoCanvas { it.restore() }
}
