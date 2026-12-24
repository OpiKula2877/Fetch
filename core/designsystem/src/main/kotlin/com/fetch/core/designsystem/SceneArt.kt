package com.fetch.core.designsystem

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** How a tap spreads: a ring that pushes things outwards as it passes. */
internal object Waves {
    const val LAST = 1.7
    private const val PACE = 430f
    private const val WIDE = 74f

    /** Force of a wave [away] dp from where it began, [age] seconds ago: 0 to 1. */
    fun force(away: Float, age: Float): Float {
        if (age < 0 || age > LAST) return 0f
        val gap = abs(away - age * PACE) / WIDE
        return if (gap >= 1) 0f else (1 - gap) * (1 - gap) * (1 - age / LAST.toFloat())
    }
}

/** Shapes and buffers one surface needs again for each picture. */
internal class SceneKit {
    private var grid = FloatArray(0)

    fun DrawScope.scene(p: Preset, world: Size, s: SceneState, c: FetchColors, ink: Color?, power: Float, still: Boolean) {
        val touches = if (still) emptyList() else s.touches
        val drift = if (still) 0f else s.drift
        val lean = if (still) Offset.Zero else s.lean
        when (p) {
            Preset.SPACE -> space(world, s.time, s.watch, touches, drift, lean, c, ink, power)
            Preset.LEAF -> leaves(world, s.time, s.watch, touches, drift, lean, ink ?: Color(0xFF74B86C), power)
            Preset.LINKS -> links(world, s.time, s.watch, touches, lean, ink ?: Color(0xFFD5DCEA), power)
            Preset.CONTOURS -> contours(world, s.time, s.watch, touches, drift, ink ?: Color(0xFFB4BFD2), power)
            Preset.SHOWER -> shower(world, s.time, s.watch, touches, lean, ink ?: Color(0xFFBECBE0), power)
            Preset.MOIRE -> moire(world, s.time, lean, ink ?: Color(0xFFDCE2EE), power)
            else -> Unit
        }
    }

    /** Where a point goes while waves pass it. */
    private fun DrawScope.pushed(x: Float, y: Float, watch: Double, touches: List<Touch>, by: Float): Offset {
        var dx = 0f; var dy = 0f
        for (t in touches) {
            val ox = x - t.at.x; val oy = y - t.at.y
            val away = hypot(ox, oy).coerceAtLeast(1f)
            val f = Waves.force(away / density, (watch - t.born).toFloat()) * by * density / away
            dx += ox * f; dy += oy * f
        }
        return Offset(x + dx, y + dy)
    }

    private fun DrawScope.space(world: Size, time: Double, watch: Double, touches: List<Touch>, drift: Float, lean: Offset, c: FetchColors, ink: Color?, power: Float) {
        val d = density
        val w = world.width; val h = world.height
        val star = ink ?: Color(0xFFF2F5FF)
        // A breath of light in one corner, so the dark has a depth.
        val far = max(w, h)
        drawRect(Brush.radialGradient(listOf((ink ?: Color(0xFF6C7FB8)).copy(alpha = 0.10f * power.coerceAtMost(1.3f)), Color.Transparent), Offset(w * 0.12f, h * 0.2f), far * 0.62f), size = world)

        val count = (w * h / (d * d) / 1500f).toInt().coerceIn(40, 460)
        repeat(count) { i ->
            val z = noise(i, 1)
            val near = z * z
            val x = wrap(noise(i, 2) * w + (time * (0.5 + 2.6 * near) * d).toFloat() - lean.x * near * 12 * d, w)
            val y = wrap(noise(i, 3) * h + drift * near * 0.16f - lean.y * near * 12 * d, h)
            val glow = 0.78f + 0.22f * sin(time * (0.5 + z) + i).toFloat()
            val colour = if (ink != null) star else if (i % 7 == 0) Color(0xFFFFE3C4) else if (i % 5 == 0) Color(0xFFBBD0FF) else star
            drawCircle(colour.copy(alpha = ((0.13f + 0.72f * near) * glow * power).coerceIn(0f, 1f)), (0.45f + 0.95f * near) * d, pushed(x, y, watch, touches, 6 + 16 * near))
        }

        // The edge of a planet. Its night side hides the stars, only the rim catches light.
        val r = min(far * 0.46f, 620 * d)
        val at = Offset(w * 0.88f - lean.x * 5 * d, h + r * 0.56f - lean.y * 5 * d)
        val air = ink ?: Color(0xFF9DB6E8)
        drawCircle(Brush.radialGradient(0f to Color.Transparent, 0.86f to Color.Transparent, 0.875f to air.copy(alpha = (0.17f * power).coerceAtMost(1f)), 1f to Color.Transparent, center = at, radius = r * 1.15f), r * 1.14f, at)
        drawCircle(c.bg, r, at)
        drawCircle(Brush.radialGradient(0f to Color.Transparent, 0.9f to Color.Transparent, 1f to air.copy(alpha = (0.10f * power).coerceAtMost(1f)), center = at, radius = r), r, at)
        val rim = Brush.linearGradient(0f to Color.Transparent, 0.35f to air.copy(alpha = (0.75f * power).coerceAtMost(1f)), 0.75f to Color.Transparent, start = Offset(at.x - r, at.y), end = Offset(at.x + r * 0.7f, at.y - r * 0.4f))
        drawArc(rim, 180f, 180f, false, Offset(at.x - r, at.y - r), Size(r * 2, r * 2), style = Stroke(1.1f * d))

        // Now and then something burns up on its way down.
        val every = 7.5
        val k = floor(time / every).toInt()
        val u = ((time / every - k) * every / 0.95).toFloat()
        if (u < 1) {
            val steep = 0.45f + 0.25f * noise(k, 8)
            val run = (190 + 170 * noise(k, 7)) * d
            val head = Offset(w * (0.35f + 0.75f * noise(k, 5)) - run * u, h * (0.04f + 0.4f * noise(k, 6)) + run * u * steep)
            val tail = (46 + 64 * noise(k, 9)) * d * sin(u * PI).toFloat()
            val end = Offset(head.x + tail, head.y - tail * steep)
            val light = (sin(u * PI).toFloat() * 0.95f * power).coerceIn(0f, 1f)
            drawLine(Brush.linearGradient(listOf(star.copy(alpha = light), Color.Transparent), head, end), head, end, 1.4f * d, StrokeCap.Round)
            drawCircle(star.copy(alpha = light), 1.2f * d, head)
        }
    }

    private fun DrawScope.leaves(world: Size, time: Double, watch: Double, touches: List<Touch>, drift: Float, lean: Offset, ink: Color, power: Float) {
        val d = density
        val cell = 122 * d
        val columns = ceil(world.width / cell).toInt() + 1
        val rows = ceil(world.height / (cell * 0.72f)).toInt() + 2
        val tall = rows * cell * 0.72f
        val colour = ColorFilter.tint(ink)
        repeat(rows) { r ->
            repeat(columns) { i ->
                val n = r * 31 + i * 7
                val kind = (i * 3 + r * 5) % 8
                val big = when (kind) { 2 -> 27f; 6 -> 25f; else -> 34f + 17f * noise(n, 2) } * d
                val x = (i + (if (r % 2 == 0) 0.1f else 0.6f) + (noise(n, 3) - 0.5f) * 0.3f) * cell - lean.x * big * 0.18f
                val y = wrap(r * cell * 0.72f + (noise(n, 4) - 0.5f) * 22 * d - (time * 3.2 * d).toFloat() + drift * 0.1f * (0.5f + noise(n, 2)), tall) - cell * 0.5f
                val at = pushed(x, y, watch, touches, 20f)
                val sway = (noise(n, 5) - 0.5f) * 58 + 8 * sin(time * 0.42 + n).toFloat()
                val alpha = ((0.2f + 0.22f * noise(n, 6)) * power).coerceAtMost(1f)
                val stamp = Stamps.of(if (kind == 2 || kind == 6) kind else 0, big / d, d)
                val fit = big / stamp.big; val half = stamp.image.width / 2f
                withTransform({ translate(at.x, at.y); rotate(sway, Offset.Zero); scale(fit, fit, Offset.Zero) }) { drawImage(stamp.image, Offset(-half, -half), alpha = alpha, colorFilter = colour) }
            }
        }
    }

    private fun DrawScope.links(world: Size, time: Double, watch: Double, touches: List<Touch>, lean: Offset, ink: Color, power: Float) {
        val d = density
        val w = world.width; val h = world.height
        val count = (w * h / (d * d) / 6000f).toInt().coerceIn(18, 120)
        val reach = 108 * d
        if (grid.size < count * 2) grid = FloatArray(count * 2)
        repeat(count) { i ->
            // Spread evenly without looking like a grid; each wanders around its own place.
            val far = (34 + 44 * noise(i, 3)) * d
            val x = w * (1.1f * spread(i + 1, 2) - 0.05f) + far * sin(time * (0.05 + 0.06 * noise(i, 1)) + i * 2.4).toFloat() - lean.x * noise(i, 4) * 14 * d
            val y = h * (1.1f * spread(i + 1, 3) - 0.05f) + far * cos(time * (0.05 + 0.06 * noise(i, 2)) + i * 1.7).toFloat() - lean.y * noise(i, 4) * 14 * d
            val at = pushed(x, y, watch, touches, 24f)
            grid[i * 2] = at.x; grid[i * 2 + 1] = at.y
        }
        for (i in 0 until count) for (j in 0 until i) {
            val dx = grid[i * 2] - grid[j * 2]; val dy = grid[i * 2 + 1] - grid[j * 2 + 1]
            val far = hypot(dx, dy)
            if (far < reach) drawLine(ink.copy(alpha = ((1 - far / reach) * 0.42f * power).coerceIn(0f, 1f)), Offset(grid[i * 2], grid[i * 2 + 1]), Offset(grid[j * 2], grid[j * 2 + 1]), 0.8f * d)
        }
        repeat(count) { i ->
            val main = i % 6 == 0
            val at = Offset(grid[i * 2], grid[i * 2 + 1])
            if (main) drawCircle(ink.copy(alpha = (0.09f * power).coerceAtMost(1f)), 8 * d, at)
            drawCircle(ink.copy(alpha = ((if (main) 0.95f else 0.6f) * power).coerceAtMost(1f)), (if (main) 2.1f else 1.2f) * d, at)
        }
    }

    /** Lines of equal height over a land that slowly changes, found the way maps are drawn: square by square. */
    private fun DrawScope.contours(world: Size, time: Double, watch: Double, touches: List<Touch>, drift: Float, ink: Color, power: Float) {
        val d = density
        val cell = max(15 * d, sqrt(world.width * world.height / 4200f))
        val columns = ceil(world.width / cell).toInt() + 1
        val rows = ceil(world.height / cell).toInt() + 1
        if (grid.size < columns * rows) grid = FloatArray(columns * rows)
        val t = time.toFloat() % 100_000f
        for (r in 0 until rows) for (i in 0 until columns) {
            val x = i * cell / d / 100f; val y = (r * cell - drift * 0.12f) / d / 100f
            var z = sin(x * 0.95f + t * 0.055f) + sin(y * 0.8f - t * 0.043f + x * 0.35f) + 0.7f * sin((x + y) * 0.62f + t * 0.031f) + 0.6f * sin(hypot(x - 2.6f, y - 4.4f) * 1.25f - t * 0.06f)
            for (k in touches) z += 0.55f * Waves.force(hypot(i * cell - k.at.x, r * cell - k.at.y) / d, (watch - k.born).toFloat())
            grid[r * columns + i] = z
        }
        val step = 0.3f
        for (r in 0 until rows - 1) for (i in 0 until columns - 1) {
            val a = grid[r * columns + i]; val b = grid[r * columns + i + 1]
            val e = grid[(r + 1) * columns + i + 1]; val f = grid[(r + 1) * columns + i]
            val low = min(min(a, b), min(e, f)); val high = max(max(a, b), max(e, f))
            var level = ceil(low / step).toInt()
            while (level * step < high) {
                val v = level * step
                val x = i * cell; val y = r * cell
                var first = Offset.Unspecified
                fun meet(at: Offset, main: Boolean) {
                    if (first == Offset.Unspecified) first = at
                    else { drawLine(ink.copy(alpha = ((if (main) 0.4f else 0.17f) * power).coerceAtMost(1f)), first, at, (if (main) 1.15f else 0.8f) * d); first = Offset.Unspecified }
                }
                val main = level.mod(4) == 0
                if ((a < v) != (b < v)) meet(Offset(x + cell * (v - a) / (b - a), y), main)
                if ((b < v) != (e < v)) meet(Offset(x + cell, y + cell * (v - b) / (e - b)), main)
                if ((f < v) != (e < v)) meet(Offset(x + cell * (v - f) / (e - f), y + cell), main)
                if ((a < v) != (f < v)) meet(Offset(x, y + cell * (v - a) / (f - a)), main)
                level++
            }
        }
    }

    private fun DrawScope.shower(world: Size, time: Double, watch: Double, touches: List<Touch>, lean: Offset, ink: Color, power: Float) {
        val d = density
        val w = world.width; val h = world.height
        val wind = 0.07f + lean.x * 0.05f
        repeat((w / d / 4.4f).toInt().coerceIn(40, 260)) { i ->
            val near = noise(i, 1)
            val fall = (time * (0.32 + 0.5 * near) + noise(i, 2)).let { it - floor(it) }.toFloat()
            val long = (12 + 26 * near) * d
            val y = fall * (h + long * 2) - long
            val x = wrap(noise(i, 3) * w * 1.1f - y * wind, w * 1.1f)
            drawLine(Brush.verticalGradient(listOf(Color.Transparent, ink.copy(alpha = ((0.1f + 0.36f * near) * power).coerceAtMost(1f))), y - long, y), Offset(x + long * wind, y - long), Offset(x, y), (0.6f + 0.5f * near) * d, StrokeCap.Round)
        }
        // Water below, seen from the side: the nearer to the bottom, the larger the rings.
        repeat((w / d / 42f).toInt().coerceIn(7, 26)) { i ->
            val beat = time * (0.32 + 0.16 * noise(i, 4)) + noise(i, 7)
            val k = floor(beat).toInt(); val u = (beat - k).toFloat()
            val near = noise(i, k + 40)
            ring(Offset(noise(i, k + 20) * w, h * (0.8f + 0.2f * near)), u, (12 + 30 * near) * d, ink, 0.42f * power)
        }
        for (t in touches) { val u = ((watch - t.born) / Waves.LAST).toFloat(); if (u in 0f..1f) repeat(2) { ring(t.at, (u * (1 + it * 0.4f)).coerceAtMost(1f), 92 * d, ink, 0.5f * power) } }
    }

    private fun DrawScope.ring(at: Offset, u: Float, wide: Float, ink: Color, alpha: Float) {
        val r = wide * (1 - (1 - u) * (1 - u))
        drawOval(ink.copy(alpha = ((1 - u) * alpha).coerceIn(0f, 1f)), Offset(at.x - r, at.y - r * 0.28f), Size(r * 2, r * 0.56f), style = Stroke(0.9f * density))
    }

    /** Two plain sets of circles. What seems to move are the places where they agree. */
    private fun DrawScope.moire(world: Size, time: Double, lean: Offset, ink: Color, power: Float) {
        val d = density
        val far = hypot(world.width, world.height) * 0.62f
        val gap = max(8.5f * d, far / 105)
        val colour = ink.copy(alpha = (0.2f * power).coerceAtMost(1f))
        val line = Stroke(0.85f * d)
        for (side in intArrayOf(-1, 1)) {
            val at = Offset(
                world.width * 0.5f + side * ((25 + 15 * sin(time * 0.2).toFloat()) * d + lean.x * 16 * d),
                world.height * 0.46f + side * (19 * cos(time * 0.155).toFloat() * d + lean.y * 16 * d),
            )
            var r = gap * 0.6f
            while (r < far) { drawCircle(colour, r, at, style = line); r += gap }
        }
    }

    /** The [i]th of numbers that fill 0 to 1 evenly however many there are. */
    private fun spread(i: Int, base: Int): Float { var n = i; var part = 1f; var sum = 0f; while (n > 0) { part /= base; sum += part * (n % base); n /= base }; return sum }

    private fun wrap(v: Float, over: Float): Float { val m = v % over; return if (m < 0) m + over else m }
}

/**
 * The shapes of the leaves, each drawn once in a few sizes. Their outlines have hundreds of corners: working them out
 * again for every picture took the emulator 150 ms.
 */
private object Stamps {
    class Stamp(val image: ImageBitmap, /** The size it was drawn for, in pixels. */ val big: Float)
    private val made = HashMap<Triple<Int, Int, Float>, Stamp>()

    @Synchronized fun of(kind: Int, size: Float, d: Float): Stamp {
        val step = ceil(size / 6).toInt() * 6
        if (made.size > 40) made.clear()
        return made.getOrPut(Triple(kind, step, d)) {
            val big = step * d; val side = ceil(big * 1.5f).toInt().coerceAtLeast(1)
            val image = ImageBitmap(side, side)
            CanvasDrawScope().draw(Density(d), LayoutDirection.Ltr, Canvas(image), Size(side.toFloat(), side.toFloat())) {
                withTransform({ translate(side / 2f, side / 2f); scale(big, big, Offset.Zero) }) {
                    val line = Stroke(1.05f * d / big, cap = StrokeCap.Round, join = StrokeJoin.Round); val white = Color.White
                    when (kind) {
                        2 -> { drawPath(Shapes.head, white, style = line); drawPath(Shapes.eyes, white) }
                        6 -> drawPath(Shapes.number, white, style = Stroke(2.2f * d / big, cap = StrokeCap.Butt, join = StrokeJoin.Miter))
                        else -> { drawPath(Shapes.leaf, white.copy(alpha = 0.16f)); drawPath(Shapes.leaf, white, style = line); drawPath(Shapes.veins, white.copy(alpha = 0.55f), style = line) }
                    }
                }
            }
            Stamp(image, big)
        }
    }
}

/** Outlines in a square of about one by one around the middle, drawn once and scaled. */
internal object Shapes {
    private val fingers = listOf(0f to 0.66f, 37f to 0.58f, -37f to 0.58f, 74f to 0.42f, -74f to 0.42f, 116f to 0.21f, -116f to 0.21f)
    private const val HEART = 0.16f

    private inline fun along(angle: Float, use: (dx: Float, dy: Float) -> Unit) { val a = (angle / 180 * PI).toFloat(); use(sin(a), -cos(a)) }

    /** Seven fingers with saw teeth, from the heart of the leaf outwards, and a stalk. */
    val leaf = Path().apply {
        fingers.forEach { (angle, long) ->
            along(angle) { dx, dy ->
                val teeth = (long * 17).toInt().coerceAtLeast(4)
                fun wide(s: Float) = long * 0.17f * sin(PI * s.toDouble().pow(0.82)).toFloat()
                fun put(s: Float, off: Float, start: Boolean = false) {
                    val x = dx * long * s - dy * off; val y = HEART + dy * long * s + dx * off
                    if (start) moveTo(x, y) else lineTo(x, y)
                }
                put(0f, 0f, true)
                for (side in intArrayOf(1, -1)) {
                    val order = if (side == 1) 1 until teeth else (teeth - 1 downTo 1)
                    if (side == -1) put(1f, 0f)
                    for (k in order) {
                        val s = k / teeth.toFloat()
                        // Each tooth points towards the tip.
                        if (side == 1) { put(s - 0.02f, wide(s) * 0.8f); put(s + 0.035f, wide(s) * 1.08f) } else { put(s + 0.035f, -wide(s) * 1.08f); put(s - 0.02f, -wide(s) * 0.8f) }
                    }
                }
                close()
            }
        }
        moveTo(0f, HEART); quadraticTo(0.01f, 0.36f, 0.05f, 0.5f)
    }

    val veins = Path().apply { fingers.forEach { (angle, long) -> along(angle) { dx, dy -> moveTo(0f, HEART); lineTo(dx * long * 0.86f, HEART + dy * long * 0.86f) } } }

    val head = Path().apply {
        moveTo(0f, -0.5f)
        cubicTo(0.33f, -0.5f, 0.44f, -0.22f, 0.37f, 0.02f); cubicTo(0.31f, 0.24f, 0.12f, 0.5f, 0f, 0.5f)
        cubicTo(-0.12f, 0.5f, -0.31f, 0.24f, -0.37f, 0.02f); cubicTo(-0.44f, -0.22f, -0.33f, -0.5f, 0f, -0.5f)
        close()
        moveTo(-0.055f, 0.35f); quadraticTo(0f, 0.385f, 0.055f, 0.35f)
    }
    val eyes = Path().apply {
        for (s in intArrayOf(-1, 1)) { moveTo(s * 0.3f, -0.1f); cubicTo(s * 0.17f, -0.12f, s * 0.05f, 0.02f, s * 0.065f, 0.17f); cubicTo(s * 0.19f, 0.17f, s * 0.3f, 0.06f, s * 0.3f, -0.1f); close() }
    }

    /** 420 as if cut out of card, with bridges that hold the middles. */
    val number = Path().apply {
        moveTo(-0.5f, 0.09f); lineTo(-0.3f, -0.27f); moveTo(-0.52f, 0.12f); lineTo(-0.2f, 0.12f); moveTo(-0.27f, -0.02f); lineTo(-0.27f, 0.3f)
        moveTo(-0.13f, -0.12f); cubicTo(-0.11f, -0.3f, 0.13f, -0.32f, 0.13f, -0.12f); cubicTo(0.13f, 0.02f, -0.04f, 0.1f, -0.12f, 0.27f); moveTo(-0.08f, 0.28f); lineTo(0.15f, 0.28f)
        addArc(Rect(0.25f, -0.27f, 0.53f, 0.29f), 100f, 160f); addArc(Rect(0.25f, -0.27f, 0.53f, 0.29f), 280f, 160f)
    }
}
