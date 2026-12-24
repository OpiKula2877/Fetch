package com.fetch.core.designsystem

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The richer banner patterns. Each is different for every [key] and drifts slowly with [t], in seconds.
 * False if [p] isn't one of them.
 */
internal fun DrawScope.richPattern(p: Pattern, key: Int, a: Color, b: Color, bg: Color, t: Float): Boolean {
    // Drawn on a sheet as wide as a phone, however wide the banner is.
    val u = size.width / 360f; val h = size.height / u
    fun at(x: Float, y: Float) = Offset(x * u, y * u)
    fun r(i: Int) = noise(key, i)
    val end = if (a == b) lerp(a, bg, 0.55f) else b
    when (p) {
        Pattern.CONTOURS -> {
            val cell = 6f; val columns = (360 / cell).toInt() + 1; val rows = (h / cell).toInt() + 2
            val hills = List(5) { Triple(Offset(360 * r(it), h * r(it + 9)), 40 + 70 * r(it + 18), if (it % 3 == 2) -1f else 1f) }
            val z = Array(rows) { y -> FloatArray(columns) { x ->
                val px = x * cell; val py = y * cell
                var v = 0.25f * sin(px * 0.021f + t * 0.11f + r(3) * 6) + 0.2f * sin(py * 0.034f - t * 0.09f + px * 0.012f)
                hills.forEachIndexed { i, (o, wide, sign) -> val d = hypot(px - o.x - 9 * sin(t * 0.13f + i), py - o.y - 7 * cos(t * 0.1f + i)) / wide; v += sign * exp(-d * d) }
                v
            } }
            for (y in 0 until rows - 1) for (x in 0 until columns - 1) {
                val q = floatArrayOf(z[y][x], z[y][x + 1], z[y + 1][x + 1], z[y + 1][x])
                val low = q.min(); val high = q.max(); var k = kotlin.math.ceil(low / 0.115f).toInt()
                while (k * 0.115f < high) {
                    val v = k * 0.115f; var first: Offset? = null
                    fun meet(o: Offset) { val f = first; if (f == null) first = o else { drawLine(lerp(a, end, ((k + 5) / 15f).coerceIn(0f, 1f)).copy(alpha = if (k.mod(4) == 0) 0.9f else 0.42f), at(f.x, f.y), at(o.x, o.y), (if (k.mod(4) == 0) 1.25f else 0.75f) * u, StrokeCap.Round); first = null } }
                    val l = x * cell; val o = y * cell
                    if ((q[0] < v) != (q[1] < v)) meet(Offset(l + cell * (v - q[0]) / (q[1] - q[0]), o))
                    if ((q[1] < v) != (q[2] < v)) meet(Offset(l + cell, o + cell * (v - q[1]) / (q[2] - q[1])))
                    if ((q[3] < v) != (q[2] < v)) meet(Offset(l + cell * (v - q[3]) / (q[2] - q[3]), o + cell))
                    if ((q[0] < v) != (q[3] < v)) meet(Offset(l, o + cell * (v - q[0]) / (q[3] - q[0])))
                    k++
                }
            }
        }
        // Ridges that hide each other, the nearest last.
        Pattern.WAVES -> {
            val count = 17
            repeat(count) { i ->
                val v = i / (count - 1f); val base = h * (0.16f + 0.98f * v)
                val line = Path(); var x = -4f
                while (x <= 364) {
                    val mid = exp(-((x - 180 - 50 * (r(1) - 0.5f)) / 105f).pow(2))
                    val y = base - mid * (13 + 26 * abs(sin(x * 0.043f + i * 1.7f + r(2) * 6 + t * 0.35f) * sin(x * 0.019f - i * 0.9f + t * 0.21f))) - mid * 5 * noise(i, (x / 4).toInt()) - 2 * sin(x * 0.02f + i + t * 0.4f)
                    at(x, y).let { if (x < 0) line.moveTo(it.x, it.y) else line.lineTo(it.x, it.y) }; x += 4
                }
                val body = Path().apply { addPath(line); lineTo(364 * u, size.height + 9); lineTo(-4 * u, size.height + 9); close() }
                drawPath(body, bg)
                drawPath(line, Brush.horizontalGradient(listOf(a.copy(alpha = 0.18f), lerp(a, end, v).copy(alpha = 0.95f), end.copy(alpha = 0.18f))), style = Stroke(1.05f * u, join = StrokeJoin.Round))
            }
        }
        Pattern.HALFTONE -> {
            val gap = 8.2f; val rows = (h / (gap * 0.86f)).toInt() + 2
            for (y in 0..rows) for (x in 0..(360 / gap).toInt() + 1) {
                val px = (x + if (y % 2 == 0) 0f else 0.5f) * gap; val py = y * gap * 0.86f
                val v = 0.5f + 0.5f * sin(px * 0.017f + r(1) * 6 + 1.3f * sin(py * 0.026f + t * 0.23f + r(2) * 6) + t * 0.16f) * cos(py * 0.022f - px * 0.007f + r(3) * 6)
                drawCircle(lerp(a, end, (px / 360 + 0.4f * v - 0.2f).coerceIn(0f, 1f)).copy(alpha = 0.32f + 0.65f * v), (0.35f + 4.1f * v * v) * u, at(px, py))
            }
        }
        // A sun going down behind a plain. Only light and distance.
        Pattern.HORIZON -> {
            val line = h * 0.6f; val sun = Offset(70 + 220 * r(1), line - 4); val big = 40f + 14 * r(2)
            drawRect(Brush.verticalGradient(listOf(bg, lerp(bg, end, 0.35f), lerp(bg, a, 0.5f)), 0f, line * u), size = Size(size.width, line * u))
            repeat(40) { i -> drawCircle(Color.White.copy(alpha = 0.15f + 0.5f * noise(key + i, 5)), (0.35f + 0.5f * noise(i, 6)) * u, at(360 * noise(key + i, 7), line * 0.75f * noise(key + i, 8))) }
            drawCircle(Brush.radialGradient(listOf(a.copy(alpha = 0.55f), Color.Transparent), at(sun.x, sun.y), big * 2.6f * u), big * 2.6f * u, at(sun.x, sun.y))
            drawCircle(Brush.verticalGradient(listOf(lerp(a, Color.White, 0.55f), a, end), (sun.y - big) * u, sun.y * u), big * u, at(sun.x, sun.y))
            // Air that swallows it from below.
            repeat(7) { i -> val k = i / 7f; val y = sun.y - big * 0.62f * (1 - k) + 1.2f * sin(t * 0.5f + i); drawRect(lerp(bg, a, 0.32f), at(0f, y).copy(x = (sun.x - big) * u), Size(big * 2 * u, (0.7f + 2.6f * k) * u)) }
            drawRect(bg, at(0f, line), Size(size.width, size.height))
            drawRect(Brush.verticalGradient(listOf(a.copy(alpha = 0.4f), Color.Transparent), line * u, (line + 34) * u), at(0f, line), Size(size.width, 34 * u))
            for (i in -14..14) drawLine(Brush.verticalGradient(listOf(a.copy(alpha = 0.6f), end.copy(alpha = 0.12f)), line * u, size.height), at(sun.x + i * 9f, line), at(sun.x + i * 62f, h), 0.7f * u)
            repeat(9) { i -> val k = ((i + t * 0.22f) % 9f) / 9f; drawLine(lerp(a, end, k).copy(alpha = 0.15f + 0.55f * k), at(0f, line + (h - line) * k * k), at(360f, line + (h - line) * k * k), 0.7f * u) }
            drawLine(lerp(a, Color.White, 0.5f), at(0f, line), at(360f, line), 1f * u)
        }
        // Ink pulled through ink.
        Pattern.MARBLE -> repeat(58) { i ->
            val v = noise(key + i, 1); val path = Path(); var x = -6f; val base = -26 + (h + 52) * i / 57f
            while (x <= 366) {
                val warp = 25 * sin(x * 0.011f + r(1) * 6 + t * 0.07f + 1.5f * sin(base * 0.034f + r(2) * 6)) + 12 * sin(x * 0.029f + base * 0.05f + r(3) * 6 - t * 0.09f)
                val o = at(x, base + warp + 3.5f * sin(x * 0.07f + base * 0.21f))
                if (x < 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y); x += 6
            }
            drawPath(path, Brush.linearGradient(listOf(lerp(a, end, v), lerp(end, a, v * 0.7f)), Offset.Zero, Offset(size.width, size.height)), alpha = 0.16f + 0.75f * v * v, style = Stroke((0.5f + 5.5f * v * v * v) * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        Pattern.GRAFFITI -> {
            // A wall that was painted over more than once.
            repeat(7) { i -> val o = at(360 * r(i + 40), h * r(i + 50)); val w = (50 + 70 * r(i + 60)) * u; drawCircle(Brush.radialGradient(listOf(lerp(a, end, r(i + 70)).copy(alpha = 0.26f), Color.Transparent), o, w), w, o) }
            // One line made without lifting the can, big loops leaning to the right.
            val loops = 5 + (r(4) * 2).toInt(); val step = 330f / loops
            val tag = Path(); val mid = h * 0.45f; val tall = h * 0.3f
            at(4f, mid + tall * 0.7f).let { tag.moveTo(it.x, it.y) }
            repeat(loops) { i ->
                val x = 16 + i * step; val up = tall * (0.75f + 0.5f * r(i + 80)); val fat = step * (0.72f + 0.35f * r(i + 90))
                val p1 = at(x + fat * 1.1f, mid - up * 0.4f); val p2 = at(x + fat * 1.05f, mid - up * 1.45f); val p3 = at(x + fat * 0.5f, mid - up)
                val p4 = at(x - fat * 0.15f, mid - up * 0.5f); val p5 = at(x + fat * 0.05f, mid + up * 1.15f); val p6 = at(x + step, mid + up * 0.72f)
                tag.cubicTo(p1.x, p1.y, p2.x, p2.y, p3.x, p3.y); tag.cubicTo(p4.x, p4.y, p5.x, p5.y, p6.x, p6.y)
            }
            fun stroke(w: Float) = Stroke(w * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(tag, lerp(a, end, 0.5f).copy(alpha = 0.16f), style = stroke(30f))
            repeat(9) { i ->
                val x = 26 + 310 * r(i + 100); val y = mid + tall * (0.2f + 0.6f * r(i + 110)); val run = (14 + 44 * r(i + 120)) * (0.85f + 0.15f * sin(t * 0.3f + i))
                drawLine(lerp(a, end, x / 360), at(x, y), at(x, y + run), (1.4f + 1.2f * r(i + 130)) * u, StrokeCap.Round); drawCircle(lerp(a, end, x / 360), (1.5f + r(i + 130)) * u, at(x, y + run))
            }
            drawPath(tag, bg, style = stroke(20f))
            drawPath(tag, Brush.linearGradient(listOf(a, end), Offset(0f, 0f), Offset(size.width, size.height)), style = stroke(14.5f))
            translate(-2.2f * u, -2.6f * u) { drawPath(tag, Color.White.copy(alpha = 0.5f), style = stroke(1.6f)) }
            repeat(150) { i -> val s = i % 5; val far = 34 * sqrt(noise(key + i, 21)); val q = noise(key + i, 22) * 2 * PI.toFloat(); drawCircle(lerp(a, end, r(s + 140)).copy(alpha = 0.7f * (1 - far / 38)), (0.3f + 1.1f * noise(i, 23).pow(3)) * u, at(360 * r(s + 150) + far * cos(q), h * r(s + 160) + far * sin(q))) }
        }
        else -> return false
    }
    return true
}
