package com.fetch.core.designsystem

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Things too big for a banner: they start in it and reach out over its edges. */
enum class BannerScene(val key: String, val label: String, internal val main: Color, internal val other: Color) {
    DEVIL("devil", "Devil", Color(0xFFE8304A), Color(0xFF7A0B1C)),
    KRAKEN("kraken", "Kraken", Color(0xFF3FB6C6), Color(0xFF0F4A66)),
    BAT("bat", "Bat", Color(0xFFA592E6), Color(0xFF43337C)),
    PLANET("planet", "Planet", Color(0xFFE9B47A), Color(0xFF8A5A9E)),
    HOLE("hole", "Black hole", Color(0xFFFFB866), Color(0xFFD2432C)),
    ALIEN("alien", "Alien", Color(0xFF86F09A), Color(0xFF1C8F72)),
    CAT("cat", "Cat", Color(0xFFF4C552), Color(0xFF7DA35A)),
    DRAGON("dragon", "Dragon", Color(0xFFEE6A45), Color(0xFFF0B24A)),
    STORM("storm", "Storm", Color(0xFFB4C9FF), Color(0xFF5468C4)),
    SIGNAL("signal", "Broken signal", Color(0xFFFF4483), Color(0xFF34DDEB));

    companion object { fun of(key: String) = entries.firstOrNull { it.key == key } }
}

/** All scenes are drawn on a sheet this wide; [Sheet.tall] says where the banner ends. */
private const val WIDE = 360f

/**
 * Where a scene is drawn. The banner's top edge is at zero, its bottom at [tall], the picture is a circle at [face].
 * [a] and [b] are its colours, [bg] the page, [t] seconds.
 */
private class Sheet(val tall: Float, val face: Offset, val faceR: Float, val a: Color, val b: Color, val bg: Color, val t: Float) {
    /** What bodies are made of: hardly more than the dark they come from. */
    val dark = lerp(bg, b, 0.16f)
    val deep = lerp(bg, b, 0.05f)
    val light = lerp(a, Color.White, 0.25f)
}

/** The picture in a [ProfileHeader]: its middle above the banner's bottom edge and its radius, in dp. */
internal const val FACE_UP = 9f
internal const val FACE_SIZE = 47f

/**
 * Draws [scene] for a banner of [banner] pixels whose corner is at the origin: with [inside] only what fills the banner
 * itself, for when no photo does, otherwise the thing in it. That one isn't clipped, which is the point.
 * [above] pixels over the banner the filling goes on as if the banner began there.
 */
fun DrawScope.bannerScene(scene: BannerScene, banner: Size, own: Color?, second: Color?, bg: Color, ms: Long, inside: Boolean, above: Float = 0f, faceUp: Float = FACE_UP * density, faceR: Float = FACE_SIZE * density) {
    // On something wide it stays in the middle, around the picture.
    val u = min(banner.width / WIDE, 1.25f * density)
    val a = own ?: scene.main
    val b = if (own == null) scene.other else second ?: lerp(own, Color.Black, 0.55f)
    val s = Sheet(banner.height / u, Offset(WIDE / 2, (banner.height - faceUp) / u), faceR / u, a, b, bg, ms / 1000f)
    withTransform({ translate((banner.width - WIDE * u) / 2, 0f); scale(u, u, Offset.Zero) }) {
        if (inside) backdrop(scene, s, banner.width / u, above / u) else when (scene) {
            BannerScene.DEVIL -> devil(s)
            BannerScene.KRAKEN -> kraken(s)
            BannerScene.BAT -> bat(s)
            BannerScene.PLANET -> planet(s)
            BannerScene.HOLE -> hole(s)
            BannerScene.ALIEN -> alien(s)
            BannerScene.CAT -> cat(s)
            BannerScene.DRAGON -> dragon(s)
            BannerScene.STORM -> storm(s)
            BannerScene.SIGNAL -> signal(s)
        }
    }
}

// ─────────────────────────── tools ───────────────────────────

private fun rad(deg: Float) = (deg / 180 * PI).toFloat()
private fun wave(x: Float) = sin(x)
private fun fract(x: Float) = x - floor(x)

/** Something long that bends: a middle line grown step by step, with a width along it. */
private class Limb(from: Offset, heading: Float, length: Float, steps: Int = 34, bend: (Float) -> Float, width: (Float) -> Float) {
    private val n = steps + 1
    val x = FloatArray(n); val y = FloatArray(n); val turn = FloatArray(n); val w = FloatArray(n)

    init {
        x[0] = from.x; y[0] = from.y
        for (i in 0 until n) {
            val s = i / steps.toFloat()
            turn[i] = heading + bend(s); w[i] = width(s)
            if (i > 0) { x[i] = x[i - 1] + cos(rad(turn[i - 1])) * length / steps; y[i] = y[i - 1] + sin(rad(turn[i - 1])) * length / steps }
        }
    }

    val last get() = n - 1
    /** A point [off] half widths from the middle at step [i]. */
    fun at(i: Int, off: Float) = Offset(x[i] - sin(rad(turn[i])) * w[i] * off, y[i] + cos(rad(turn[i])) * w[i] * off)

    val body = Path().apply {
        at(0, -1f).let { moveTo(it.x, it.y) }
        for (i in 1 until n) at(i, -1f).let { lineTo(it.x, it.y) }
        for (i in n - 1 downTo 0) at(i, 1f).let { lineTo(it.x, it.y) }
        close()
    }

    fun side(off: Float, until: Int = n) = Path().apply { for (i in 0 until until) at(i, off).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
}

private val ROUND = StrokeCap.Round
private fun line(w: Float) = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** A body in the dark with light on one edge ([lit] is -1 or 1). */
private fun DrawScope.solid(s: Sheet, l: Limb, lit: Float, glow: Float = 1f) {
    val from = Offset(l.x[0], l.y[0]); val to = Offset(l.x[l.last], l.y[l.last])
    drawPath(l.body, Brush.linearGradient(listOf(s.deep, s.dark, lerp(s.dark, s.a, 0.3f)), from, to))
    // Light falls off across the body before it meets the dark.
    drawPath(l.side(lit * 0.72f), s.a.copy(alpha = 0.16f * glow), style = line(2.6f))
    drawPath(l.side(-lit), s.a.copy(alpha = 0.22f * glow), style = line(0.6f))
    drawPath(l.side(lit), Brush.linearGradient(listOf(s.a.copy(alpha = 0.55f * glow), s.light.copy(alpha = 0.95f * glow)), from, to), style = line(1.1f))
}

private fun DrawScope.glow(at: Offset, r: Float, color: Color, alpha: Float) =
    drawCircle(Brush.radialGradient(listOf(color.copy(alpha = alpha.coerceIn(0f, 1f)), color.copy(alpha = alpha.coerceIn(0f, 1f) * 0.35f), Color.Transparent), at, r), r, at)

/** The left half of something and its mirror image. */
private inline fun DrawScope.both(crossinline draw: DrawScope.(right: Boolean) -> Unit) {
    draw(false)
    scale(-1f, 1f, Offset(WIDE / 2, 0f)) { draw(true) }
}

/** 0 open to 1 shut, now and then. */
private fun blink(t: Float, seed: Int): Float { val every = 4.6f; val k = floor(t / every).toInt(); val at = noise(k, seed) * 3f + 0.6f; val u = (t - k * every - at) / 0.26f; return if (u in 0f..1f) sin(u * PI).toFloat() else 0f }

/** Fills the banner itself, and [up] above it. Drawn over its whole [over] width, not only the sheet. */
private fun DrawScope.backdrop(scene: BannerScene, s: Sheet, over: Float, up: Float) {
    val left = (WIDE - over) / 2
    val all = Size(over, s.tall + up)
    val corner = Offset(left, -up)
    drawRect(s.deep, corner, all)
    fun stars(n: Int) = repeat(n) { i ->
        val z = noise(i, 61)
        // The same sky once more above, another way round.
        for (k in 0..ceil(up / s.tall).toInt()) drawCircle(lerp(s.light, Color.White, 0.5f).copy(alpha = (0.15f + 0.6f * z * z) * (0.8f + 0.2f * wave(s.t * (1 + z) + i))), 0.35f + 0.7f * z * z, Offset(left + noise(i, 62 + 10 * k) * over, (noise(i, 63) - k) * s.tall))
    }
    when (scene) {
        BannerScene.DEVIL -> {
            drawRect(Brush.radialGradient(listOf(s.a.copy(alpha = 0.55f), s.b.copy(alpha = 0.28f), Color.Transparent), Offset(180f, s.tall * 0.1f), over * 0.62f), corner, all)
            repeat(30) { i ->
                val u = fract(s.t * (0.06f + 0.1f * noise(i, 1)) + noise(i, 2))
                drawCircle(s.light.copy(alpha = sin(u * PI).toFloat() * 0.75f), 0.5f + noise(i, 3), Offset(left + noise(i, 4) * over + 7 * wave(s.t + i), s.tall * (1 - u)))
            }
        }
        BannerScene.KRAKEN -> {
            drawRect(Brush.verticalGradient(listOf(s.a.copy(alpha = 0.42f), s.b.copy(alpha = 0.3f), Color.Transparent), 0f, s.tall), corner, all)
            // Light through the surface.
            repeat(6) { i -> val x = left + over * (i + 0.5f) / 6 + 9 * wave(s.t * 0.3f + i * 2); drawPath(Path().apply { moveTo(x - 7 - up * 0.12f, -up); lineTo(x + 9 - up * 0.3f, -up); lineTo(x + 46, s.tall); lineTo(x + 8, s.tall); close() }, Brush.verticalGradient(listOf(s.light.copy(alpha = 0.10f), Color.Transparent), 0f, s.tall)) }
            repeat(22) { i -> val u = fract(s.t * (0.05f + 0.07f * noise(i, 1)) + noise(i, 2)); drawCircle(s.light.copy(alpha = 0.4f * sin(u * PI).toFloat()), 0.8f + 1.8f * noise(i, 3), Offset(left + noise(i, 4) * over + 4 * wave(s.t * 1.4f + i), s.tall * (1.05f - u)), style = Stroke(0.6f)) }
        }
        BannerScene.BAT -> {
            drawRect(Brush.verticalGradient(listOf(s.b.copy(alpha = 0.5f), Color.Transparent), 0f, s.tall), corner, all)
            stars(50)
            val moon = Offset(268f, s.tall * 0.3f)
            glow(moon, 74f, s.light, 0.3f)
            drawCircle(Brush.linearGradient(listOf(lerp(s.light, Color.White, 0.5f), lerp(s.a, s.bg, 0.35f)), moon - Offset(18f, 18f), moon + Offset(22f, 22f)), 21f, moon)
            repeat(5) { i ->
                val u = fract(s.t * 0.035f + i * 0.21f); val x = left - 10 + (over + 20) * u; val y = 16 + 40 * noise(i, 5) + 5 * wave(s.t + i); val f = 2.4f * wave(s.t * 9 + i)
                drawPath(Path().apply { moveTo(x - 6, y - f); quadraticTo(x - 3, y - 2, x, y + 1); quadraticTo(x + 3, y - 2, x + 6, y - f) }, s.bg, style = line(1.6f))
            }
        }
        BannerScene.PLANET -> { drawRect(Brush.radialGradient(listOf(s.b.copy(alpha = 0.55f), Color.Transparent), Offset(80f, s.tall * 0.2f), over * 0.6f), corner, all); stars(90) }
        BannerScene.HOLE -> { stars(80); drawRect(Brush.radialGradient(listOf(s.b.copy(alpha = 0.4f), Color.Transparent), s.face, over * 0.5f), corner, all) }
        BannerScene.ALIEN -> {
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, s.b.copy(alpha = 0.35f)), 0f, s.tall), corner, all); stars(70)
            // A field in which something has landed before.
            repeat(7) { i -> val r = 34f + i * 25; drawOval(s.a.copy(alpha = 0.34f - i * 0.04f), Offset(180 - r, s.tall - 8 - r * 0.2f), Size(2 * r, r * 0.4f), style = Stroke(if (i % 3 == 0) 1.8f else 0.7f)) }
        }
        BannerScene.CAT -> { drawRect(Brush.radialGradient(listOf(s.a.copy(alpha = 0.5f), s.b.copy(alpha = 0.22f), Color.Transparent), Offset(180f, -10f), over * 0.6f), corner, all) }
        BannerScene.DRAGON -> {
            drawRect(Brush.linearGradient(listOf(s.a.copy(alpha = 0.32f), Color.Transparent, s.b.copy(alpha = 0.2f)), corner, Offset(left + over, s.tall)), corner, all)
            // Clouds as they are woven into silk: rows of arcs that cover each other.
            for (r in -ceil(up / 17).toInt()..6) for (i in -1..(over / 34).toInt() + 1) {
                val at = Offset(left + i * 34 + (if (r.mod(2) == 0) 0f else 17f) + fract(s.t * 0.02f) * 34, s.tall * 0.12f + r * 17)
                for (k in 0..2) drawArc(lerp(s.a, s.b, (r / 6f).coerceAtLeast(0f)).copy(alpha = (0.10f + 0.03f * r).coerceAtLeast(0.05f)), 180f, 180f, false, Offset(at.x - 17 + k * 5, at.y - 17 + k * 5), Size(34f - k * 10, 34f - k * 10), style = Stroke(0.8f))
            }
        }
        BannerScene.STORM -> drawRect(Brush.verticalGradient(listOf(s.b.copy(alpha = 0.55f), s.b.copy(alpha = 0.12f)), 0f, s.tall), corner, all)
        BannerScene.SIGNAL -> {
            val step = (s.t * 9).toInt()
            val rows = (s.tall / 4).toInt() + 1; val bars = 9
            for (r in -ceil(up / 4).toInt() until rows) {
                val torn = noise(r.floorDiv(3), step / 3) > 0.72f
                val dx = if (torn) (noise(r, step) - 0.5f) * 90 else 0f
                for (i in 0 until bars) {
                    val v = noise(i, 77); val x = left + over * i / bars + dx
                    drawRect(lerp(s.a, s.b, i / (bars - 1f)).copy(alpha = (0.14f + 0.5f * v) * (0.65f + 0.35f * noise(r, step + i))), Offset(x.coerceAtLeast(left), r * 4f), Size((over / bars - 1).coerceAtMost(left + over - x).coerceAtLeast(0f), 3f))
                }
            }
        }
    }
}

// ─────────────────────────── devil ───────────────────────────

private fun DrawScope.devil(s: Sheet) {
    val h = s.tall
    // The head fills the banner, a shape cut out of its own glow.
    val head = Path().apply {
        moveTo(180f, 6f); cubicTo(150f, 4f, 128f, 12f, 104f, 8f); cubicTo(74f, 20f, 60f, h * 0.5f, 74f, h * 0.86f)
        cubicTo(82f, h + 6, 110f, h + 16, 180f, h + 18); cubicTo(250f, h + 16, 278f, h + 6, 286f, h * 0.86f)
        cubicTo(300f, h * 0.5f, 286f, 20f, 256f, 8f); cubicTo(232f, 12f, 210f, 4f, 180f, 6f); close()
    }
    drawPath(head, Brush.verticalGradient(0f to s.deep, 0.72f to s.deep, 1f to Color.Transparent, startY = 0f, endY = h + 18))
    drawPath(head, Brush.verticalGradient(0f to s.a.copy(alpha = 0.5f), 0.6f to s.a.copy(alpha = 0.12f), 1f to Color.Transparent, startY = 0f, endY = h), style = line(0.9f))
    val shut = blink(s.t, 3)
    val look = 3.2f * wave(s.t * 0.5f) * abs(wave(s.t * 0.23f))
    // The pupils look the same way, so the mirrored one has to be told the opposite.
    fun DrawScope.half(right: Boolean) {
        val sway = 1.4f * wave(s.t * 0.7f + if (right) 1f else 0f)
        val horn = Limb(Offset(98f, 26f), -168f + sway, 158f, bend = { u -> 118 * u.pow(1.15f) }, width = { u -> 17.5f * (1 - u).pow(0.78f) + 0.2f })
        solid(s, horn, -1f)
        for (i in 2..23 step 2) {
            val p = horn.at(i, -0.96f); val q = horn.at(i, 0.96f); val m = horn.at(min(i + 2, horn.last), 0f)
            drawPath(Path().apply { moveTo(p.x, p.y); quadraticTo(m.x, m.y, q.x, q.y) }, Brush.linearGradient(listOf(s.light.copy(alpha = 0.5f), s.a.copy(alpha = 0.06f)), p, q), style = line(0.8f))
        }
        // An eye under a heavy brow.
        val y = h * 0.4f
        val inner = Offset(146f, y + 17); val outer = Offset(97f, y - 6)
        glow(Offset(121f, y + 9), 44f, s.a, 0.5f * (1 - shut))
        val drop = 17 * (1 - shut)
        val eye = Path().apply { moveTo(outer.x, outer.y); quadraticTo(128f, y - 1, inner.x, inner.y); quadraticTo(112f, y + 9 + drop, outer.x, outer.y); close() }
        drawPath(eye, Brush.linearGradient(listOf(s.a, s.light, lerp(s.light, Color.White, 0.5f)), outer, inner))
        if (shut < 0.6f) { val x = 122f + if (right) -look else look; drawOval(s.bg, Offset(x - 1.9f, y - 1), Size(3.8f, 17f * (1 - shut))) }
        drawPath(Path().apply { moveTo(outer.x - 9, outer.y - 9); quadraticTo(126f, y - 9, inner.x + 5, inner.y - 1); quadraticTo(126f, y - 3, outer.x - 9, outer.y - 9); close() }, s.dark)
        drawPath(Path().apply { moveTo(outer.x - 9, outer.y - 9); quadraticTo(126f, y - 9, inner.x + 5, inner.y - 1) }, s.a.copy(alpha = 0.55f), style = line(0.9f))
    }
    both { right -> half(right) }
    val tail = Limb(
        Offset(s.face.x + s.faceR * 0.6f, s.face.y + 8), 14f, 208f, steps = 44,
        // It turns back before the edge of the page, or its tip would float there on its own.
        bend = { u -> 222 * u.pow(1.9f) - 46 * sin(u * PI).toFloat() + 15 * u * wave(s.t * 1.5f - u * 4) }, width = { u -> 3.6f - 2f * u },
    )
    solid(s, tail, -1f)
    val e = tail.last
    withTransform({ translate(tail.x[e], tail.y[e]); rotate(tail.turn[e], Offset.Zero) }) {
        val tip = Path().apply { moveTo(20f, 0f); quadraticTo(8f, -4f, -5f, -11f); quadraticTo(1f, -3f, 0f, 0f); quadraticTo(1f, 3f, -5f, 11f); quadraticTo(8f, 4f, 20f, 0f); close() }
        drawPath(tip, lerp(s.dark, s.a, 0.45f)); drawPath(tip, s.light.copy(alpha = 0.9f), style = line(1f))
    }
}

// ─────────────────────────── kraken ───────────────────────────

private fun DrawScope.kraken(s: Sheet) {
    val y = s.face.y
    fun DrawScope.arm(from: Offset, heading: Float, length: Float, lean: Float, curl: Float, thick: Float, phase: Float, inner: Float) {
        val l = Limb(from, heading, length, steps = 52, bend = { u -> lean * u + curl * u.pow(3.4f) + 20 * u * wave(u * 6 - s.t * 1.25f + phase) }, width = { u -> thick * (1 - u).pow(0.82f) + 0.7f })
        solid(s, l, -inner)
        // Suckers get smaller and closer, like the arm does.
        var i = 5
        while (i < l.last - 3) {
            val r = l.w[i] * 0.3f
            val at = l.at(i, inner * 0.56f)
            drawCircle(s.a.copy(alpha = 0.6f), r, at, style = Stroke(r * 0.42f)); drawCircle(s.bg.copy(alpha = 0.8f), r * 0.5f, at)
            i += if (l.w[i] > 8) 3 else 2
        }
    }
    both { right ->
        val p = if (right) 2.1f else 0f
        arm(Offset(150f, y + 4), -138f, 215f, 34f, 330f, 12f, p + 1, 1f)
        arm(Offset(140f, y + 14), 174f, 225f, 74f, 340f, 15f, p, 1f)
        arm(Offset(134f, y + 24), 160f, 215f, -60f, -390f, 11f, p + 3, -1f)
    }
    glow(s.face, s.faceR * 1.7f, s.a, 0.3f)
}

// ─────────────────────────── bat ───────────────────────────

private fun DrawScope.bat(s: Sheet) {
    val c = s.face
    val flap = wave(s.t * 1.15f)
    both { right ->
        withTransform({ rotate(-2f + 3 * flap, c); scale(0.89f + 0.03f * flap, 0.97f, c) }) {
            fun p(x: Float, y: Float) = Offset(c.x - x, c.y + y)
            val shoulder = p(24f, -26f); val elbow = p(78f, -78f); val wrist = p(112f, -158f)
            val tips = listOf(p(188f, -70f), p(172f, 12f), p(126f, 48f), p(74f, 44f)); val root = p(30f, 26f)
            val wing = Path().apply {
                moveTo(shoulder.x, shoulder.y); quadraticTo(elbow.x + 22, elbow.y + 2, elbow.x, elbow.y); quadraticTo(elbow.x - 4, elbow.y - 42, wrist.x, wrist.y)
                quadraticTo(wrist.x - 56, wrist.y + 24, tips[0].x, tips[0].y)
                var from = tips[0]
                (tips.drop(1) + root).forEach { to ->
                    val m = Offset((from.x + to.x) / 2, (from.y + to.y) / 2)
                    // Skin is pulled towards the hand between two fingers.
                    quadraticTo(m.x + (wrist.x - m.x) * 0.26f + 8, m.y + (wrist.y - m.y) * 0.26f, to.x, to.y); from = to
                }
                close()
            }
            drawPath(wing, Brush.linearGradient(listOf(lerp(s.dark, s.a, 0.16f), s.dark, s.deep), wrist, p(70f, 50f)))
            tips.forEachIndexed { i, tip ->
                val m = Offset((wrist.x + tip.x) / 2 - 12 + 9 * i, (wrist.y + tip.y) / 2 - 8)
                drawPath(Path().apply { moveTo(wrist.x, wrist.y); quadraticTo(m.x, m.y, tip.x, tip.y) }, Brush.linearGradient(listOf(s.light.copy(alpha = 0.75f), s.a.copy(alpha = 0.18f)), wrist, tip), style = line(1.1f))
            }
            drawPath(wing, Brush.linearGradient(listOf(s.light.copy(alpha = 0.9f), s.a.copy(alpha = 0.35f)), wrist, p(100f, 40f)), style = line(1f))
            drawPath(Path().apply { moveTo(shoulder.x, shoulder.y); quadraticTo(elbow.x + 22, elbow.y + 2, elbow.x, elbow.y); quadraticTo(elbow.x - 4, elbow.y - 42, wrist.x, wrist.y); quadraticTo(wrist.x + 3, wrist.y - 9, wrist.x + 11, wrist.y - 11) }, s.light, style = line(1.7f))
        }
        // Ears stand on the picture.
        val twitch = if (right) 2.5f * (wave(s.t * 9) * (wave(s.t * 0.8f)).coerceAtLeast(0.6f) - 0.6f) else 0f
        rotate(twitch, c) {
            val r = s.faceR
            val ear = Path().apply { moveTo(c.x - r * 0.86f, c.y - r * 0.55f); quadraticTo(c.x - r * 0.96f, c.y - r * 1.3f, c.x - r * 0.72f, c.y - r * 1.78f); quadraticTo(c.x - r * 0.28f, c.y - r * 1.45f, c.x - r * 0.12f, c.y - r * 0.98f); close() }
            drawPath(ear, s.dark); drawPath(ear, s.light.copy(alpha = 0.85f), style = line(1.1f))
            drawPath(Path().apply { moveTo(c.x - r * 0.7f, c.y - r * 0.9f); quadraticTo(c.x - r * 0.78f, c.y - r * 1.3f, c.x - r * 0.68f, c.y - r * 1.55f); quadraticTo(c.x - r * 0.42f, c.y - r * 1.3f, c.x - r * 0.36f, c.y - r * 1f); close() }, s.a.copy(alpha = 0.22f))
        }
    }
}

// ─────────────────────────── planet ───────────────────────────

private fun DrawScope.planet(s: Sheet) {
    val at = Offset(262f, s.tall * 0.2f); val r = 60f
    val tilt = -19f + 1.5f * wave(s.t * 0.2f)
    fun DrawScope.rings(front: Boolean) = rotate(tilt, at) {
        repeat(24) { i ->
            val k = i / 23f
            // The gap every ringed planet has.
            if (k in 0.52f..0.6f) return@repeat
            val x = r * (1.42f + 0.98f * k); val y = x * 0.2f
            drawArc(lerp(s.light, s.b, k).copy(alpha = (0.2f + 0.6f * noise(i, 9)) * (1 - k * 0.45f)), if (front) 0f else 180f, 180f, false, Offset(at.x - x, at.y - y), Size(2 * x, 2 * y), style = Stroke(2.1f))
        }
        // Ice that catches the light as it goes round.
        repeat(34) { i ->
            val turn = noise(i, 11) * 360 + s.t * (7 + 4 * noise(i, 12)); val q = turn % 360
            if ((q < 180) == front) { val x = r * (1.42f + 0.98f * noise(i, 13)); drawCircle(Color.White.copy(alpha = 0.35f + 0.5f * noise(i, (s.t * 3).toInt())), 0.7f, Offset(at.x + x * cos(rad(q)), at.y + x * 0.2f * sin(rad(q)))) }
        }
    }
    glow(at, r * 1.7f, s.a, 0.22f)
    rings(front = false)
    drawCircle(lerp(s.bg, s.a, 0.42f), r, at)
    val globe = Path().apply { addOval(Rect(at, r)) }
    clip(globe) {
        rotate(tilt, at) {
            repeat(13) { i ->
                val y = at.y - r + i * r * 2 / 12; val v = noise(i, 21)
                drawPath(Path().apply { moveTo(at.x - r, y); var x = at.x - r; while (x <= at.x + r) { lineTo(x, y + 2.2f * wave(x * 0.07f + s.t * (0.2f + 0.3f * v) + i) + 5 * (1 - ((x - at.x) / r).pow(2))); x += 5 } }, lerp(s.a, s.b, v).copy(alpha = 0.3f + 0.4f * v), style = Stroke(3f + 7 * v))
            }
        }
        // Night on one side.
        drawCircle(Brush.radialGradient(0f to Color.Transparent, 0.5f to s.bg.copy(alpha = 0.12f), 1f to s.bg.copy(alpha = 0.96f), center = at + Offset(-r * 0.5f, -r * 0.5f), radius = r * 1.62f), r * 1.7f, at)
    }
    drawArc(Brush.linearGradient(listOf(lerp(s.light, Color.White, 0.5f), Color.Transparent), at - Offset(r, r), at + Offset(r * 0.5f, r * 0.5f)), 130f, 190f, false, Offset(at.x - r, at.y - r), Size(2 * r, 2 * r), style = line(1.2f))
    rings(front = true)
    // Two moons that wander far out of the picture.
    repeat(2) { i ->
        val q = s.t * (0.24f - 0.08f * i) + 2.6f + i * 2.4f
        val m = Offset(180 + (165 - 20 * i) * cos(q), s.tall * 0.55f + (s.tall * 0.5f + 56 - 18 * i) * sin(q)); val mr = 7.5f - 3 * i
        drawCircle(Brush.linearGradient(listOf(s.light, lerp(s.bg, s.b, 0.4f), s.bg), m - Offset(mr, mr), m + Offset(mr, mr)), mr, m)
    }
}

private inline fun DrawScope.clip(p: Path, draw: DrawScope.() -> Unit) = withTransform({ clipPath(p) }) { draw() }

// ─────────────────────────── black hole ───────────────────────────

private fun DrawScope.hole(s: Sheet) {
    val c = s.face; val r = s.faceR
    // Whatever comes near goes round and in.
    repeat(64) { i ->
        val u = fract(s.t * (0.03f + 0.03f * noise(i, 1)) + noise(i, 2))
        val far = r * 1.2f + 190 * (1 - u).pow(1.5f)
        val q = noise(i, 3) * 6.283f + 5.2f * u * u + s.t * 0.05f
        fun at(k: Float) = Offset(c.x + (far + k * 9) * cos(q - k * 0.12f), c.y + (far + k * 9) * 0.86f * sin(q - k * 0.12f))
        drawLine(lerp(s.b, s.light, u).copy(alpha = sin(u * PI).toFloat() * 0.75f), at(0f), at(1f), 0.7f + 0.8f * u, ROUND)
    }
    rotate(-9f + 1.2f * wave(s.t * 0.16f), c) {
        // The disc, seen almost from its edge.
        glow(c, r * 3.4f, s.b, 0.35f)
        repeat(46) { i ->
            val k = i / 45f
            val x = r * 1.32f + 146 * k; val y = x * 0.17f + 3
            val colour = if (k < 0.35f) lerp(Color.White, s.a, k / 0.35f) else lerp(s.a, s.b, (k - 0.35f) / 0.65f)
            val start = noise(i, 31) * 360 + s.t * 64 / (0.6f + k * 2)
            repeat(2) { j -> drawArc(colour.copy(alpha = (0.25f + 0.6f * noise(i, 33 + j)) * (1 - k).pow(0.7f)), start + 180 * j, 100f + 70 * noise(i, 35 + j), false, Offset(c.x - x, c.y - y), Size(2 * x, 2 * y), style = line(1.5f)) }
        }
        // The far side of it, bent over the top and under the bottom.
        repeat(9) { i ->
            val k = i / 8f; val x = r * (1.17f + 0.34f * k)
            drawCircle(lerp(lerp(Color.White, s.a, 0.3f), s.b, k).copy(alpha = 0.75f * (1 - k) + 0.05f), x, c, style = Stroke(1.6f + 1.4f * k))
        }
    }
    drawCircle(Color.Black, r * 1.13f, c)
    drawCircle(lerp(s.light, Color.White, 0.6f), r * 1.13f, c, style = Stroke(1.1f))
}

// ─────────────────────────── alien ───────────────────────────

private fun DrawScope.alien(s: Sheet) {
    val at = Offset(180 + 9 * wave(s.t * 0.6f), -34 + 4 * wave(s.t * 1.1f))
    val tilt = 3.5f * wave(s.t * 0.6f + 1)
    val low = s.face.y + s.faceR * 0.9f
    val flicker = if (noise((s.t * 11).toInt(), 4) > 0.93f) 0.45f else 1f
    repeat(3) { i ->
        val w = 1f - i * 0.27f
        drawPath(Path().apply { moveTo(at.x - 26 * w, at.y + 9); lineTo(at.x + 26 * w, at.y + 9); lineTo(180 + 84 * w, low); quadraticTo(180f, low + 15 * w, 180 - 84 * w, low); close() }, Brush.verticalGradient(listOf(s.light.copy(alpha = 0.3f * flicker), s.a.copy(alpha = 0.1f * flicker), Color.Transparent), at.y, low + 8))
    }
    repeat(26) { i ->
        val u = fract(s.t * (0.10f + 0.12f * noise(i, 1)) + noise(i, 2)); val y = low - (low - at.y - 12) * u
        val half = 80 * (1 - u) + 22 * u; val x = 180 * (1 - u) + at.x * u + (noise(i, 3) - 0.5f) * 1.7f * half
        rotate(noise(i, 5) * 90 + s.t * 40, Offset(x, y)) { drawRect(s.light.copy(alpha = 0.8f * sin(u * PI).toFloat() * flicker), Offset(x - 1, y - 1), Size(2f, 2f)) }
    }
    rotate(tilt, at) {
        val dome = Path().apply { moveTo(at.x - 31, at.y - 5); cubicTo(at.x - 30, at.y - 46, at.x + 30, at.y - 46, at.x + 31, at.y - 5); close() }
        drawPath(dome, Brush.verticalGradient(listOf(s.a.copy(alpha = 0.32f), s.a.copy(alpha = 0.08f)), at.y - 36, at.y))
        withTransform({ translate(at.x + 1.5f * wave(s.t * 0.9f), at.y - 14); scale(27f, 27f, Offset.Zero) }) { drawPath(Shapes.head, s.deep); drawPath(Shapes.head, s.light, style = line(0.035f)); drawPath(Shapes.eyes, s.light) }
        drawPath(dome, s.light.copy(alpha = 0.7f), style = line(1f))
        drawLine(Color.White.copy(alpha = 0.5f), Offset(at.x - 21, at.y - 19), Offset(at.x - 14, at.y - 28), 1.4f, ROUND)
        // Two plates, one on the other.
        drawOval(Brush.verticalGradient(listOf(lerp(s.dark, s.a, 0.25f), s.deep), at.y - 4, at.y + 15), Offset(at.x - 48, at.y - 1), Size(96f, 17f))
        drawOval(Brush.verticalGradient(listOf(lerp(s.dark, s.a, 0.4f), s.dark, s.deep), at.y - 15, at.y + 12), Offset(at.x - 82, at.y - 13), Size(164f, 25f))
        drawOval(Brush.horizontalGradient(listOf(s.a.copy(alpha = 0.3f), s.light, s.a.copy(alpha = 0.3f)), at.x - 82, at.x + 82), Offset(at.x - 82, at.y - 13), Size(164f, 25f), style = Stroke(1f))
        repeat(9) { i ->
            val q = rad(18f + i * 18); val on = ((s.t * 5).toInt() + i) % 3 == 0
            val p = Offset(at.x - 71 * cos(q), at.y - 0.5f + 8.6f * sin(q))
            if (on) glow(p, 8f, s.light, 0.7f)
            drawCircle(if (on) Color.White else s.a.copy(alpha = 0.5f), 1.7f, p)
        }
    }
}

// ─────────────────────────── cat ───────────────────────────

private fun DrawScope.cat(s: Sheet) {
    val h = s.tall
    val tail = Limb(Offset(316f, h - 12), 64f, 156f, steps = 40, bend = { u -> 108 * u - 168 * u.pow(4) + 18 * u * wave(s.t * 1.2f - u * 3) }, width = { u -> 8.2f - 1.2f * u })
    drawPath(tail.body, s.deep); drawCircle(s.deep, tail.w[tail.last], Offset(tail.x[tail.last], tail.y[tail.last]))
    drawPath(tail.side(1f), s.a.copy(alpha = 0.25f), style = line(0.7f)); drawPath(tail.side(-1f), s.a.copy(alpha = 0.8f), style = line(1.1f))
    drawArc(s.a.copy(alpha = 0.7f), tail.turn[tail.last] - 90, 180f, false, Offset(tail.x[tail.last] - tail.w[tail.last], tail.y[tail.last] - tail.w[tail.last]), Size(2 * tail.w[tail.last], 2 * tail.w[tail.last]), style = line(1f))
    // One ear turns to something you can't hear.
    val k = floor(s.t / 3.1f).toInt(); val u = fract(s.t / 3.1f) * 3.1f
    val listen = if (u < 0.5f) sin(u * 4 * PI).toFloat() * 5 else 0f
    val shut = blink(s.t, 8)
    val look = 5.5f * wave(s.t * 0.42f) * (0.4f + 0.6f * abs(wave(s.t * 0.17f)))
    val wide = 2.6f + 4.6f * (0.5f + 0.5f * wave(s.t * 0.33f))
    both { right ->
        val turn = if ((noise(k, 2) > 0.5f) == right) listen else 0f
        rotate(turn, Offset(92f, 14f)) {
            val ear = Path().apply { moveTo(50f, 34f); cubicTo(50f, 0f, 54f, -34f, 66f, -66f); cubicTo(92f, -46f, 116f, -22f, 134f, 6f); lineTo(120f, 40f); close() }
            drawPath(ear, Brush.verticalGradient(listOf(s.dark, s.deep), -66f, 20f))
            val inner = Path().apply { moveTo(66f, 14f); cubicTo(65f, -8f, 66f, -28f, 72f, -47f); cubicTo(88f, -34f, 102f, -18f, 112f, 2f); close() }
            drawPath(inner, Brush.verticalGradient(listOf(s.a.copy(alpha = 0.34f), s.a.copy(alpha = 0.03f)), -47f, 14f))
            repeat(6) { i -> drawLine(s.light.copy(alpha = 0.36f), Offset(70f + i * 4, 15f), Offset(75f + i * 5.6f, -7f - 7 * noise(i, 3)), 0.7f, ROUND) }
            drawPath(Path().apply { moveTo(50f, 34f); cubicTo(50f, 0f, 54f, -34f, 66f, -66f); cubicTo(92f, -46f, 116f, -22f, 134f, 6f) }, Brush.verticalGradient(0f to s.light, 0.6f to s.a.copy(alpha = 0.7f), 1f to Color.Transparent, startY = -66f, endY = 34f), style = line(1.3f))
        }
    }
    val head = Path().apply {
        moveTo(180f, 4f); cubicTo(160f, 2f, 144f, 3f, 130f, 6f); lineTo(58f, 20f); cubicTo(34f, h * 0.36f, 26f, h * 0.66f, 40f, h - 4)
        cubicTo(90f, h + 12, 270f, h + 12, 320f, h - 4); cubicTo(334f, h * 0.66f, 326f, h * 0.36f, 302f, 20f); lineTo(230f, 6f); cubicTo(216f, 3f, 200f, 2f, 180f, 4f); close()
    }
    drawPath(head, Brush.verticalGradient(0f to s.deep, 0.8f to s.deep, 1f to Color.Transparent, startY = 0f, endY = h + 10))
    both { right ->
        drawPath(Path().apply { moveTo(180f, 4f); cubicTo(160f, 2f, 144f, 3f, 131f, 6f) }, s.a.copy(alpha = 0.55f), style = line(1f))
        drawPath(Path().apply { moveTo(51f, 30f); cubicTo(34f, h * 0.4f, 26f, h * 0.66f, 40f, h - 6) }, Brush.verticalGradient(listOf(s.a.copy(alpha = 0.6f), Color.Transparent), 26f, h), style = line(1f))
        val e = Offset(104f, h * 0.45f); val open = 1 - shut
        glow(e, 46f, s.a, 0.3f * open)
        rotate(9f, e) {
            val eye = Path().apply { moveTo(e.x - 28, e.y); cubicTo(e.x - 15, e.y - 21 * open, e.x + 13, e.y - 20 * open, e.x + 27, e.y + 4); cubicTo(e.x + 12, e.y + 19 * open + 2, e.x - 14, e.y + 17 * open + 1, e.x - 28, e.y); close() }
            clip(eye) {
                drawCircle(Brush.radialGradient(listOf(lerp(s.light, Color.White, 0.35f), s.a, s.b), e, 28f), 32f, e)
                repeat(26) { i -> val q = rad(i * 360f / 26); drawLine(s.b.copy(alpha = 0.35f), e + Offset(10 * cos(q), 10 * sin(q)), e + Offset(26 * cos(q), 26 * sin(q)), 0.7f) }
                val x = e.x + if (right) -look else look
                drawPath(Path().apply { moveTo(x, e.y - 20); quadraticTo(x + wide * 2, e.y, x, e.y + 20); quadraticTo(x - wide * 2, e.y, x, e.y - 20); close() }, Color.Black)
                drawCircle(Color.White.copy(alpha = 0.9f), 2.7f, Offset(x + (if (right) 7 else -7), e.y - 7))
            }
            drawPath(eye, s.bg, style = line(2f)); drawPath(eye, s.a.copy(alpha = 0.35f), style = line(0.6f))
        }
        repeat(3) { i ->
            val from = Offset(112f - i * 2, h - 30 + i * 8); val droop = wave(s.t * 1.3f + i) * 1.6f
            drawPath(Path().apply { moveTo(from.x, from.y); quadraticTo(58f, h - 48 + i * 15 + droop, -6f, h - 40 + i * 24 + droop * 2) }, Brush.linearGradient(listOf(s.light.copy(alpha = 0.75f), Color.Transparent), from, Offset(-6f, h - 40 + i * 24)), style = line(0.8f))
        }
        // Paws over the edge, as if the banner were a shelf.
        val lift = if (right) (wave(s.t * 0.9f)).coerceAtLeast(0.8f) * 18 - 14.4f else 0f
        val paw = Path().apply { addRoundRect(RoundRect(Rect(44f, h - 20 - lift, 88f, h + 23 - lift), CornerRadius(7f, 7f), CornerRadius(7f, 7f), CornerRadius(20f, 19f), CornerRadius(20f, 19f))) }
        drawPath(paw, Brush.verticalGradient(listOf(s.deep, s.dark), h - 20, h + 23))
        drawPath(paw, Brush.verticalGradient(listOf(Color.Transparent, s.a.copy(alpha = 0.85f)), h - 12, h + 22), style = line(1.1f))
        for (x in floatArrayOf(58.5f, 73.5f)) drawLine(s.a.copy(alpha = 0.6f), Offset(x, h + 10 - lift), Offset(x, h + 21 - lift), 0.9f, ROUND)
    }
}

// ─────────────────────────── dragon ───────────────────────────

private fun DrawScope.dragon(s: Sheet) {
    val mid = Offset(180f, s.tall * 0.5f + 4)
    /** It swims round and round in an eight whose crossing is behind the picture. */
    fun way(p: Float) = Offset(mid.x + 150 * sin(p), mid.y + (s.tall * 0.5f + 40) * sin(2 * p) * 0.98f + 5 * sin(5 * p + s.t))
    val head = s.t * 0.46f + 0.5f; val long = 3.5f; val n = 96
    val at = Array(n + 1) { way(head - long * it / n) }
    fun turn(i: Int): Float { val p = at[(i - 1).coerceAtLeast(0)]; val q = at[(i + 1).coerceAtMost(n)]; return atan2(p.y - q.y, p.x - q.x) }
    fun wide(i: Int): Float { val u = i / n.toFloat(); return 10.5f * (0.62f + 0.38f * sin((u * 2.2f).coerceAtMost(1.57f))) * (1 - u).pow(0.62f) + 0.4f }
    fun edge(i: Int, off: Float): Offset { val q = turn(i); val w = wide(i) * off; return Offset(at[i].x - sin(q) * w, at[i].y + cos(q) * w) }
    // The mane down its back.
    for (i in 2 until n - 2 step 2) {
        val p = edge(i, -0.8f); val q = edge(i + 2, -0.8f); val tip = edge(i + 3, -1.55f - 0.35f * wave(i * 0.5f - s.t * 5))
        drawPath(Path().apply { moveTo(p.x, p.y); lineTo(tip.x, tip.y); lineTo(q.x, q.y); close() }, lerp(s.b, s.a, 0.3f).copy(alpha = 0.85f))
    }
    // Four short legs that row.
    for ((k, i) in intArrayOf(20, 26, 54, 60).withIndex()) {
        val side = if (k % 2 == 0) 1f else -1f; val from = edge(i, side * 0.6f); val out = turn(i) * 180 / PI.toFloat() + side * (100 + 26 * wave(s.t * 3 + k * 1.6f))
        val leg = Limb(from, out, 25f, 10, bend = { u -> side * 58 * u }, width = { u -> 3.6f - 2.2f * u })
        solid(s, leg, -1f)
        for (c in -1..1) { val q = rad(leg.turn[leg.last] + c * 34); val e = Offset(leg.x[leg.last], leg.y[leg.last]); drawLine(s.light, e, e + Offset(7 * cos(q), 7 * sin(q)), 1.1f, ROUND) }
    }
    val body = Path().apply { edge(0, -1f).let { moveTo(it.x, it.y) }; for (i in 1..n) edge(i, -1f).let { lineTo(it.x, it.y) }; for (i in n downTo 0) edge(i, 1f).let { lineTo(it.x, it.y) }; close() }
    drawPath(body, lerp(s.dark, s.a, 0.1f))
    for (i in 1 until n - 3) {
        val l = edge(i, -0.85f); val r = edge(i, 0.85f); val back = edge(i + 2, 0f)
        drawPath(Path().apply { moveTo(l.x, l.y); quadraticTo(back.x, back.y, r.x, r.y) }, lerp(s.a, s.b, i / n.toFloat()).copy(alpha = 0.55f), style = line(0.75f))
    }
    for (side in floatArrayOf(-1f, 1f)) drawPath(Path().apply { for (i in 0..n) edge(i, side).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }, s.light.copy(alpha = if (side < 0) 0.9f else 0.45f), style = line(1f))
    val e = at[0]
    withTransform({ translate(e.x, e.y); rotate(turn(0) * 180 / PI.toFloat(), Offset.Zero) }) {
        for (m in floatArrayOf(-1f, 1f)) {
            solid(s, Limb(Offset(1f, 6 * m), 180f - 24 * m, 32f, 14, bend = { u -> 38 * m * u }, width = { u -> 2.6f * (1 - u) + 0.3f }), -m)
            drawPath(Path().apply { moveTo(-2f, 7 * m); lineTo(-19f, 15 * m); lineTo(-10f, 8 * m); lineTo(-22f, 8.5f * m); lineTo(-9f, 3 * m); close() }, s.b.copy(alpha = 0.8f))
            val w = 6 * wave(s.t * 3.2f + m)
            drawPath(Path().apply { moveTo(23f, 4 * m); cubicTo(36f, 12 * m + w, 18f, 24 * m - w, 0f, 27 * m + w) }, Brush.linearGradient(listOf(s.light, Color.Transparent), Offset(23f, 0f), Offset(-2f, 27 * m)), style = line(1f))
        }
        val skull = Path().apply { moveTo(29f, 0f); cubicTo(29f, -5f, 24f, -6f, 19f, -5.5f); cubicTo(13f, -5f, 12f, -11f, 3f, -11.5f); cubicTo(-6f, -11.5f, -9f, -7f, -10f, 0f); cubicTo(-9f, 7f, -6f, 11.5f, 3f, 11.5f); cubicTo(12f, 11f, 13f, 5f, 19f, 5.5f); cubicTo(24f, 6f, 29f, 5f, 29f, 0f); close() }
        drawPath(skull, lerp(s.dark, s.a, 0.24f)); drawPath(skull, s.light, style = line(1.1f))
        drawLine(s.a.copy(alpha = 0.5f), Offset(-6f, 0f), Offset(17f, 0f), 0.9f, ROUND)
        for (m in floatArrayOf(-1f, 1f)) {
            glow(Offset(8f, 6.3f * m), 9f, s.b, 0.7f)
            drawPath(Path().apply { moveTo(3f, 7.6f * m); quadraticTo(9f, 8.6f * m, 13f, 4.2f * m); quadraticTo(7f, 4f * m, 3f, 7.6f * m); close() }, lerp(s.b, Color.White, 0.6f))
            drawCircle(s.bg, 0.9f, Offset(24f, 2.6f * m))
        }
    }
}

// ─────────────────────────── storm ───────────────────────────

private fun DrawScope.storm(s: Sheet) {
    val h = s.tall
    val every = 2.6f
    var flash = 0f
    // Two clouds that don't wait for each other.
    val bolts = List(2) { i ->
        val beat = s.t / every + 0.4f + i * 0.47f; val k = floor(beat).toInt(); val u = fract(beat) * every
        val on = if (u < 0.55f) (1 - u / 0.55f) * (if (noise(k, (u * 30).toInt()) > 0.25f) 1f else 0.35f) else 0f
        flash = maxOf(flash, on); Triple(k * 7 + i * 3, on, 60 + 240 * noise(k, 3 + i))
    }
    repeat(70) { i ->
        val v = noise(i, 1); val u = fract(s.t * (0.9f + 0.7f * v) + noise(i, 2)); val y = -20 + (h + 130) * u; val x = noise(i, 3) * 380 - 10 - y * 0.1f
        drawLine(s.light.copy(alpha = (0.1f + 0.25f * v) * (1 - (u - 0.6f).coerceAtLeast(0f) * 2.5f)), Offset(x, y), Offset(x - 1.6f, y + 11 + 9 * v), 0.6f, ROUND)
    }
    bolts.forEach { (seed, on, x0) ->
        if (on <= 0f) return@forEach
        fun bolt(from: Offset, steps: Int, dy: Float, key: Int, lean: Float) = Path().apply { var x = from.x; var y = from.y; moveTo(x, y); repeat(steps) { x += (noise(seed + key, it) - 0.5f + lean) * 34; y += dy * (0.7f + 0.6f * noise(seed + key, it + 40)); lineTo(x, y) } }
        val main = bolt(Offset(x0, -14f), 13, (h + 78) / 13, 0, if (x0 > 180) 0.06f else -0.06f)
        val arms = List(3) { j -> var x = x0; var y = -14f; repeat(3 + j * 3) { i -> x += (noise(seed, i) - 0.5f + if (x0 > 180) 0.06f else -0.06f) * 34; y += (h + 78) / 13 * (0.7f + 0.6f * noise(seed, i + 40)) }; bolt(Offset(x, y), 5, 9f, 100 + j, if (j % 2 == 0) 0.5f else -0.5f) }
        drawPath(main, s.a.copy(alpha = 0.16f * on), style = line(13f)); drawPath(main, s.a.copy(alpha = 0.5f * on), style = line(4f)); drawPath(main, Color.White.copy(alpha = on), style = line(1.5f))
        arms.forEach { drawPath(it, s.a.copy(alpha = 0.3f * on), style = line(3f)); drawPath(it, Color.White.copy(alpha = 0.75f * on), style = line(0.8f)) }
        glow(Offset(x0, -14f), 95f, s.light, 0.5f * on)
    }
    // The cloud hangs over the upper edge and hides where the bolts begin.
    repeat(44) { i ->
        val v = noise(i, 11); val r = 24 + 34 * noise(i, 12)
        val x = -20 + 400 * fract(noise(i, 13) + s.t * 0.004f * (1 + v)); val y = -46 + 50 * v + 5 * wave(s.t * 0.4f + i)
        val colour = lerp(lerp(s.bg, s.b, 0.34f + 0.2f * (1 - v)), s.light, flash * 0.5f * (1 - v * 0.5f))
        drawCircle(Brush.radialGradient(0f to colour.copy(alpha = 0.62f), 0.55f to colour.copy(alpha = 0.36f), 1f to Color.Transparent, center = Offset(x, y), radius = r), r, Offset(x, y))
    }
}

// ─────────────────────────── broken signal ───────────────────────────

private fun DrawScope.signal(s: Sheet) {
    val step = (s.t * 7).toInt()
    val columns = 48; val cell = WIDE / columns
    for (i in 0 until columns) {
        val colour = lerp(s.a, s.b, i / (columns - 1f))
        for (down in booleanArrayOf(true, false)) {
            val key = if (down) 5 else 6
            val reach = noise(i / 2, key).pow(2.4f) * (if (down) 118 else 84) * (0.75f + 0.25f * wave(s.t * 0.8f + i * 0.7f)) + 5
            var y = 0f; var k = 0
            while (y < reach) {
                val u = y / reach; val live = noise(i * 13 + k, step / (1 + i % 3))
                if (live > 0.16f + 0.5f * u) drawRect(colour.copy(alpha = (1 - u) * (0.3f + 0.6f * live)), Offset(i * cell, if (down) s.tall + y + 1 else -y - cell + 1), Size(cell - 1.2f, cell - 1.2f))
                y += cell; k++
            }
        }
    }
    // Rows that lost their place altogether.
    repeat(9) { i ->
        val k = step / 2 + i * 5; if (noise(k, 1) < 0.45f) return@repeat
        val y = -58 + (s.tall + 150) * noise(k, 2); val x = 360 * noise(k, 3) - 40; val w = 40 + 130 * noise(k, 4); val tall = 1.4f + 5 * noise(k, 5).pow(3)
        drawRect(s.a.copy(alpha = 0.75f), Offset(x - 4, y), Size(w, tall)); drawRect(s.b.copy(alpha = 0.75f), Offset(x + 4, y + tall * 0.7f), Size(w, tall)); drawRect(Color.White.copy(alpha = 0.7f), Offset(x + 6, y + tall * 0.35f), Size(w - 14, tall * 0.6f))
    }
    val r = s.faceR * 1.12f; val slip = if (noise(step, 9) > 0.6f) (noise(step, 10) - 0.5f) * 14 else 1.5f
    drawCircle(s.a.copy(alpha = 0.8f), r, s.face - Offset(slip, 0f), style = Stroke(1.2f)); drawCircle(s.b.copy(alpha = 0.8f), r, s.face + Offset(slip, 0f), style = Stroke(1.2f))
}
