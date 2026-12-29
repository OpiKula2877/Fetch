package com.fetch.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.Canvas
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fetch.core.model.Rank
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

private const val TAU = (2 * PI).toFloat()

/** Red to red, so that it can go round. */
private val RAINBOW = listOf(0xFFFF5F6D, 0xFFFFA83F, 0xFFFFE66A, 0xFF5DE38B, 0xFF4FC3FF, 0xFF9B7BFF, 0xFFFF7AD9, 0xFFFF5F6D).map { Color(it) }
private val AURORA = listOf(0xFF6EF3D6, 0xFF6FA8FF, 0xFFB07BFF, 0xFFFF7AD9, 0xFF6EF3D6).map { Color(it) }

/** Its colours, light and dark, its outline of [corners] corners between round (0) and straight (1), or in waves, and the sign on it. */
private class Medal(val light: Color, val dark: Color, val sign: List<String>, val corners: Int = 0, val straight: Float = 0f, val wave: Float = 0f, val round: List<Color>? = null) {
    val paths by lazy { sign.map { PathParser().parsePathString(it).toPath() } }
}

private val MEDALS: Map<Rank, Medal> = mapOf(
    Rank.PHOTOGRAPHER to Medal(Color(0xFFC3CBD6), Color(0xFF5E6772), listOf("M4 8.500h3l2-3h6l2 3h3v10.500H4z", "M12 10.300a3.300 3.300 0 1 0 0 6.600a3.300 3.300 0 1 0 0-6.600z")),
    Rank.ARTIST to Medal(Color(0xFFF0B892), Color(0xFF9A5B3A), listOf("M12 3.800a8.300 8.300 0 1 0 0 16.500c1.500 0 2.100-1 1.700-2.200-.5-1.500.3-2.900 2-2.900h2.100a2.600 2.600 0 0 0 2.600-2.700C20.400 7.600 16.800 3.800 12 3.800z", "M7.800 10.800h.01", "M11 7.500h.01", "M15.300 8.800h.01", "M8 15h.01"), 6, 0.75f),
    // A six and a nine that hold on to each other.
    Rank.INSTRUCTOR to Medal(Color(0xFFFFA9CB), Color(0xFFB24BE0), listOf("M7.200 6.800a2.700 2.700 0 1 0 0 5.400a2.700 2.700 0 1 0 0-5.400z", "M4.500 9.300C5 5.500 9 3.800 13.500 4.300c2.600.3 4.600 1.300 6 2.700", "M16.800 11.800a2.700 2.700 0 1 0 0 5.400a2.700 2.700 0 1 0 0-5.400z", "M19.500 14.700c-.5 3.800-4.500 5.500-9 5-2.600-.3-4.600-1.300-6-2.700")),
    Rank.CENTURION to Medal(Color(0xFFF4F7FC), Color(0xFF8391A8), listOf("M12 3.500a8.500 8.500 0 1 0 0 17a8.500 8.500 0 1 0 0-17z", "M13.960 8.600l4.880 8.450", "M10.040 8.600h9.760", "M8.070 12l4.880-8.450", "M10.040 15.400L5.160 6.950", "M13.960 15.400H4.200", "M15.930 12l-4.880 8.450"), 8, 0.8f),
    Rank.LIGHT_CHASER to Medal(Color(0xFFFFE7A3), Color(0xFFD8902A), listOf("M12 8.200a3.800 3.800 0 1 0 0 7.600a3.800 3.800 0 1 0 0-7.600z", "M12 3v2", "M12 19v2", "M3 12h2", "M19 12h2", "M5.600 5.600l1.400 1.400", "M17 17l1.400 1.400", "M5.600 18.400L7 17", "M17 7l1.400-1.400"), 12, wave = 0.035f),
    Rank.DARKROOM to Medal(Color(0xFFFF7A6B), Color(0xFF9E1626), listOf("M9.300 17.500h5.400", "M10.300 20.500h3.400", "M9.300 17.500c0-1.700-.5-2.600-1.300-3.500a5.800 5.800 0 1 1 8 0c-.8.9-1.300 1.800-1.300 3.500", "M10 10.800l2 1.700 2-1.700", "M12 12.500v5"), 4, 0.42f),
    Rank.SPARTAN to Medal(Color(0xFFFFC46B), Color(0xFFB3332B), listOf("M5.500 20.500V11a6.500 6.500 0 0 1 13 0v9.500l-4.300-2.300v-4.700l2.600-2h-3.300L12 14.800l-1.500-3.300H7.200l2.600 2v4.700z", "M12 4.500V2.500"), 3, 0.34f),
    Rank.TIME_TRAVELLER to Medal(Color(0xFFA9DBFF), Color(0xFF3C63E0), listOf("M7 3.500h10", "M7 20.500h10", "M8.300 3.500v3c0 2.300 3.700 3.400 3.700 5.500s-3.700 3.200-3.700 5.500v3", "M15.700 3.500v3c0 2.300-3.700 3.400-3.700 5.500s3.700 3.200 3.700 5.500v3", "M10.300 18.300h3.400")),
    Rank.CLOUD_NINE to Medal(Color(0xFFC9FAB0), Color(0xFF2FA36B), listOf("M7.300 18a4 4 0 0 1-.500-8A5.500 5.500 0 0 1 17.300 9.200a4.450 4.450 0 0 1-.3 8.800z"), 9, wave = 0.05f),
    Rank.VISIONARY to Medal(Color(0xFF9DF7E3), Color(0xFF8A6BFF), listOf("M2.800 12s3.400-6.300 9.200-6.300 9.200 6.300 9.200 6.300-3.400 6.300-9.200 6.300S2.800 12 2.800 12z", "M12 8.300l1.050 2.650L15.700 12l-2.650 1.050L12 15.700l-1.050-2.650L8.300 12l2.650-1.050z"), 6, 1f, round = AURORA),
    Rank.DEVILS_PHOTOGRAPHER to Medal(Color(0xFFFFC04D), Color(0xFFD8230F), listOf("M4.300 10h3.200l1.500-2h6l1.500 2h3.200v9.500H4.300z", "M12 11.300a3 3 0 1 0 0 6a3 3 0 1 0 0-6z", "M8 8C5.200 7.500 4.300 5.300 4.800 3c1 1.800 2.700 2.200 4.700 2.800", "M16 8c2.800-.5 3.700-2.700 3.200-5-1 1.800-2.700 2.200-4.700 2.800")),
    Rank.JACKPOT to Medal(Color(0xFFFFF3B0), Color(0xFFFF7AD9), listOf("M7 4.500h10l4 5L12 20 3 9.500z", "M3 9.500h18", "M9 9.500L12 20l3-10.500-3-5z"), 7, 0.8f, round = RAINBOW),
    Rank.ETERNAL to Medal(Color(0xFFFFFFFF), Color(0xFFE8C878), listOf("M4.500 18.500h15", "M5 15.500L3.500 7.500l4.700 3.700L12 5l3.800 6.200 4.700-3.700L19 15.500z"), 16, wave = 0.03f, round = RAINBOW),
)

/** Its main colour, light enough to be read. */
val Rank.tint: Color get() = MEDALS.getValue(this).light

/** These don't stand still. */
private val Rank.alive get() = days >= Rank.CENTURION.days

/**
 * The medal of a [rank]. The further from nothing, the more there is to it: a glint, a wreath, rays, light, fire and in
 * the end all colours. Without [lit] it is only a shadow of itself, for one that somebody doesn't have yet.
 */
@Composable
fun RankMedal(rank: Rank, modifier: Modifier = Modifier, size: Dp = 24.dp, lit: Boolean = true) {
    val m = MEDALS.getValue(rank)
    val now = if (lit && rank.alive && LocalMotion.current) rememberSlowTicker() else null
    val art = rememberPuffs(lit && rank == Rank.DEVILS_PHOTOGRAPHER)
    Canvas(modifier.size(size).semantics { contentDescription = if (lit) "Rank: ${rank.label}" else "Not yet: ${rank.days} days" }) { medal(rank, m, now?.value ?: 1_700L, art, small = size < 32.dp, lit) }
}

private fun outline(m: Medal, at: Offset, r: Float): Path = Path().apply {
    // One corner straight up.
    val n = 144
    repeat(n) { i ->
        val t = i / n.toFloat() * TAU
        var far = 1f
        if (m.corners > 0 && m.straight > 0f) {
            val part = TAU / m.corners
            val flat = cos(part / 2) / cos(t % part - part / 2)
            // Some of what is cut off at the sides is given back, so that all of them seem equally large.
            far = (1 + (flat - 1) * m.straight) * (1 + (1 - cos(part / 2)) * m.straight * 0.55f)
        }
        if (m.wave > 0f) far *= 1 + m.wave * cos(m.corners * t)
        val x = at.x + r * far * sin(t); val y = at.y - r * far * cos(t)
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

private fun DrawScope.sign(paths: List<Path>, brush: Brush, at: Offset, side: Float, stroke: Float) {
    val by = side / 24f
    withTransform({ translate(at.x - side / 2, at.y - side / 2); scale(by, by, Offset.Zero) }) {
        paths.forEach { drawPath(it, brush, style = Stroke(stroke / by, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    }
}

private fun DrawScope.medal(rank: Rank, m: Medal, ms: Long, art: List<ImageBitmap>, small: Boolean, lit: Boolean) {
    val grey = Color(0xFF6B6B70)
    val a = if (lit) m.light else grey
    val b = if (lit) m.dark else Color(0xFF38383C)
    val full = size.minDimension / 2
    val step = rank.ordinal
    // Room for what lies around it. A small one has none, and shows its sign instead.
    val r = full * if (small) 0.86f else 0.68f
    val at = if (rank == Rank.ETERNAL && !small) center + Offset(0f, full * 0.05f) else center
    val turn = ms / 9_000f % 1f

    if (lit && step >= Rank.LIGHT_CHASER.ordinal) {
        val breath = 0.85f + 0.15f * sin(ms / 900f)
        drawCircle(Brush.radialGradient(0f to b.copy(alpha = 0.55f * breath), 0.6f to b.copy(alpha = 0.28f * breath), 1f to Color.Transparent, center = at, radius = full * 1.18f), full * 1.18f, at)
    }
    if (lit && !small) around(rank, a, b, at, r, full, ms, art)

    val body = outline(m, at, r)
    drawPath(body, Brush.radialGradient(listOf(lerp(b, Color.Black, 0.52f), lerp(b, Color.Black, 0.84f)), at - Offset(0f, r * 0.45f), r * 1.55f))
    val edge = when {
        lit && m.round != null -> null
        else -> Brush.linearGradient(0f to a, 0.45f to b, 0.62f to b, 1f to a, start = at - Offset(r, r), end = at + Offset(r, r))
    }
    val wide = r * if (small) 0.13f else 0.085f
    if (edge != null) drawPath(body, edge, style = Stroke(wide, join = StrokeJoin.Round))
    else colours(m.round!!, at, turn) { brush -> drawPath(body, brush, style = Stroke(wide, join = StrokeJoin.Round)) }
    if (!small) {
        drawPath(outline(m, at, r * 0.84f), a.copy(alpha = 0.30f), style = Stroke(r * 0.022f))
        // Light from above, and from silver on a glint that runs over it now and then.
        clipPath(body) {
            drawOval(Brush.verticalGradient(listOf(Color.White.copy(alpha = if (lit) 0.16f else 0.05f), Color.Transparent), at.y - r, at.y + r * 0.15f), Offset(at.x - r * 0.95f, at.y - r * 1.25f), androidx.compose.ui.geometry.Size(r * 1.9f, r * 1.35f))
            if (lit && step >= Rank.CENTURION.ordinal) {
                val x = at.x - r * 2 + (ms % 4_600 / 1_100f) * r * 4
                rotate(24f, at) { drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.26f), Color.Transparent), x - r * 0.35f, x + r * 0.35f), Offset(x - r * 0.35f, at.y - r * 1.5f), androidx.compose.ui.geometry.Size(r * 0.7f, r * 3f)) }
            }
        }
    }
    val side = r * if (small) 1.26f else 1.12f
    val low = if (rank == Rank.SPARTAN) r * 0.06f else 0f
    // Measured on the sign's own grid of 24.
    val ink = when {
        !lit -> SolidColor(a)
        rank == Rank.DEVILS_PHOTOGRAPHER -> Brush.verticalGradient(listOf(Color(0xFFFF6A2A), Color(0xFFFFB03A), Color(0xFFFFE9A8)), 2f, 20f)
        rank == Rank.ETERNAL -> Brush.verticalGradient(listOf(Color.White, m.dark), 4f, 20f)
        m.round != null -> Brush.linearGradient(m.round, Offset(-turn * 48, 0f), Offset(48 - turn * 48, 24f), TileMode.Repeated)
        else -> Brush.verticalGradient(listOf(lerp(a, Color.White, 0.4f), lerp(a, b, 0.4f)), 3f, 21f)
    }
    sign(m.paths, ink, at + Offset(0f, low), side, r * if (small) 0.13f else 0.085f)
    if (lit && !small) before(rank, a, at, r, full, ms, art)
}

/** [colours] all the way round, turned by [turn]. */
private fun DrawScope.colours(all: List<Color>, at: Offset, turn: Float, draw: DrawScope.(Brush) -> Unit) {
    // The brush turns and what is drawn stays, for one that has corners.
    val n = all.size - 1
    fun colour(x: Float): Color { val p = ((x % 1f) + 1f) % 1f * n; val i = min(p.toInt(), n - 1); return lerp(all[i], all[i + 1], p - i) }
    draw(Brush.sweepGradient(List(25) { colour(it / 24f - turn) }, at))
}

private fun four(at: Offset, r: Float) = Path().apply {
    // A spark with four points.
    repeat(8) { i -> val t = i / 8f * TAU; val far = if (i % 2 == 0) r else r * 0.28f; val x = at.x + far * sin(t); val y = at.y - far * cos(t); if (i == 0) moveTo(x, y) else lineTo(x, y) }
    close()
}

/** What lies behind a medal. */
private fun DrawScope.around(rank: Rank, a: Color, b: Color, at: Offset, r: Float, full: Float, ms: Long, art: List<ImageBitmap>) {
    when (rank) {
        Rank.CENTURION, Rank.SPARTAN, Rank.ETERNAL -> laurel(if (rank == Rank.SPARTAN) Color(0xFFFFC46B) else if (rank == Rank.ETERNAL) Color(0xFFFFE9B0) else a, b, at, r)
        Rank.LIGHT_CHASER -> rotate(ms / 160f % 360f, at) { rays(24, a, at, r * 1.08f, full * 0.98f, ms) }
        Rank.CLOUD_NINE -> repeat(9) { i ->
            // Slow rings of haze that rise and vanish.
            val life = (ms / 4_200f + i / 9f) % 1f
            val x = at.x + (i % 3 - 1) * r * 0.75f + r * 0.16f * sin(life * 6 + i)
            drawCircle(Brush.radialGradient(listOf(a.copy(alpha = 0.34f * sin(life * PI.toFloat())), Color.Transparent), Offset(x, at.y + r * (0.7f - 1.9f * life)), r * (0.35f + 0.35f * life)), r * (0.35f + 0.35f * life), Offset(x, at.y + r * (0.7f - 1.9f * life)))
        }
        Rank.DEVILS_PHOTOGRAPHER -> {
            horns(at, r)
            if (art.isNotEmpty()) flamesAt(art, ms, at, r, front = false)
        }
        Rank.VISIONARY -> listOf(1.17f to 1, 1.32f to -1).forEachIndexed { n, (far, way) ->
            // Two broken rings of northern light that turn against each other.
            rotate(way * ms / (38f + 16 * n) % 360f, at) { colours(AURORA, at, n * 0.4f) { brush ->
                repeat(3) { i -> drawArc(brush, i * 120f, 74f - 26 * n, false, at - Offset(r * far, r * far), androidx.compose.ui.geometry.Size(r * far * 2, r * far * 2), 0.95f - 0.35f * n, Stroke(r * (0.055f - 0.015f * n), cap = StrokeCap.Round)) }
            } }
        }
        Rank.JACKPOT -> rotate(ms / 190f % 360f, at) { repeat(21) { i -> rays(1, RAINBOW[i % 7], at, r * 1.1f, full * if (i % 3 == 0) 1f else 0.88f, ms, i / 21f) } }
        else -> Unit
    }
    if (rank == Rank.ETERNAL) rotate(-ms / 240f % 360f, at) { repeat(28) { i -> rays(1, RAINBOW[i % 7], at, r * 1.22f, full * if (i % 2 == 0) 1.04f else 0.9f, ms, i / 28f, 0.55f) } }
}

/** What lies over a medal's edge. */
private fun DrawScope.before(rank: Rank, a: Color, at: Offset, r: Float, full: Float, ms: Long, art: List<ImageBitmap>) {
    when (rank) {
        Rank.TIME_TRAVELLER -> {
            // The year round it, with a day that runs ahead of its tail.
            repeat(12) { i -> val t = i / 12f * TAU; drawCircle(a.copy(alpha = 0.7f), r * 0.035f, at + Offset(sin(t), -cos(t)) * (r * 1.2f)) }
            repeat(26) { i -> val t = (ms / 5_200f % 1f) * TAU - i * 0.055f; drawCircle(a.copy(alpha = (1 - i / 26f).pow(2)), r * 0.085f * (1 - i / 40f), at + Offset(sin(t), -cos(t)) * (r * 1.2f)) }
        }
        Rank.DEVILS_PHOTOGRAPHER -> if (art.isNotEmpty()) flamesAt(art, ms, at, r, front = true)
        else -> Unit
    }
    val sparks = when (rank) { Rank.VISIONARY -> 4; Rank.JACKPOT -> 7; Rank.ETERNAL -> 9; Rank.CENTURION -> 2; Rank.LIGHT_CHASER -> 3; else -> 0 }
    repeat(sparks) { i ->
        val round = ms / 1_700f + i * 0.37f
        val seat = noise(i, round.toInt() * 7 + 3) * TAU
        val shine = sin(round % 1f * PI.toFloat())
        drawPath(four(at + Offset(sin(seat), -cos(seat)) * (r * (0.95f + 0.35f * noise(i, round.toInt() + 40))), full * 0.13f * shine), if (rank == Rank.JACKPOT) lerp(RAINBOW[i % 7], Color.White, 0.6f) else Color.White, alpha = shine)
    }
}

private fun DrawScope.rays(n: Int, c: Color, at: Offset, from: Float, to: Float, ms: Long, shift: Float = 0f, strength: Float = 0.9f) = repeat(n) { i ->
    val t = (i / n.toFloat() + shift) * TAU
    val way = Offset(sin(t), -cos(t))
    val end = if (n == 1) to else if (i % 2 == 0) to else to * 0.9f
    drawLine(Brush.linearGradient(listOf(c.copy(alpha = strength), c.copy(alpha = 0f)), at + way * from, at + way * (end * (1 + 0.02f * sin(ms / 300f + i)))), at + way * from, at + way * end, from * 0.05f, StrokeCap.Round)
}

/** Two branches that meet below and stay open above. */
private fun DrawScope.laurel(light: Color, dark: Color, at: Offset, r: Float) = listOf(-1f, 1f).forEach { side ->
    repeat(8) { i ->
        val t = PI.toFloat() - side * (0.26f + i * 0.30f)
        val seat = at + Offset(sin(t), -cos(t)) * (r * 1.17f)
        val long = r * (0.36f - i * 0.018f)
        // Along the branch and a little outwards, one leaf after the other.
        listOf(0.62f, -0.42f).forEach { lean ->
            val dir = t - side * (PI.toFloat() / 2 - lean)
            val tip = seat + Offset(sin(dir), -cos(dir)) * long
            val mid = (seat + tip) / 2f; val off = Offset(cos(dir), sin(dir)) * (long * 0.24f)
            drawPath(Path().apply { moveTo(seat.x, seat.y); quadraticTo(mid.x + off.x, mid.y + off.y, tip.x, tip.y); quadraticTo(mid.x - off.x, mid.y - off.y, seat.x, seat.y); close() }, Brush.linearGradient(listOf(lerp(dark, light, 0.35f), light), seat, tip), alpha = if (lean > 0) 1f else 0.75f)
        }
    }
}

private fun DrawScope.horns(at: Offset, r: Float) = listOf(-1f, 1f).forEach { s ->
    val p = Path().apply {
        moveTo(at.x + s * r * 0.30f, at.y - r * 0.90f)
        cubicTo(at.x + s * r * 0.62f, at.y - r * 1.02f, at.x + s * r * 0.86f, at.y - r * 1.12f, at.x + s * r * 0.80f, at.y - r * 1.50f)
        cubicTo(at.x + s * r * 1.16f, at.y - r * 1.14f, at.x + s * r * 1.08f, at.y - r * 0.72f, at.x + s * r * 0.72f, at.y - r * 0.56f)
        close()
    }
    drawPath(p, Brush.verticalGradient(listOf(Color(0xFFFFB04D), Color(0xFF8E1408)), at.y - r * 1.5f, at.y - r * 0.6f))
}

private fun DrawScope.flamesAt(art: List<ImageBitmap>, ms: Long, at: Offset, r: Float, front: Boolean) {
    val side = r * 2
    withTransform({ inset(at.x - r, at.y - r, size.width - at.x - r, size.height - at.y - r) }) { if (side > 0) flames(art, ms, front) }
}

/** Fire on a line from [left] to [right] at [foot] that reaches [high] up. */
internal fun DrawScope.fire(art: List<ImageBitmap>, ms: Long, left: Float, right: Float, foot: Float, high: Float, many: Int, strength: Float = 0.6f) = repeat(many) { i ->
    val turns = ms / (430f + 520f * noise(i, 1)) + noise(i, 2)
    val life = turns % 1f
    val seat = noise(i, turns.toInt() * 3 + 4)
    // Highest in the middle.
    val tall = high * (0.45f + 0.55f * sin(seat * PI.toFloat())) * (0.7f + 0.45f * noise(i, 9))
    val x = left + (right - left) * seat + high * 0.05f * sin(ms / 160f + i * 1.7f) * life * 2
    val heat = 1 - life
    val c = if (heat > 0.6f) lerp(Color(0xFFFF8A1F), Color(0xFFFFD27A), ((heat - 0.6f) * 2.5f).coerceAtMost(1f)) else lerp(Color(0xFFC01A06), Color(0xFFFF7A1A), (heat * 1.66f).coerceAtMost(1f))
    puff(art[4], x, foot - tall * life, high * 0.52f * (1 - 0.7f * life), 10f * sin(ms / 210f + i), (life * 7f).coerceAtMost(1f) * heat.pow(0.7f) * strength, c, glow = true, tall = 1.9f)
}

/** A number, or a name, in the way of a [rank]: plain at first, then in metal, light, fire and all colours. */
@Composable
fun RankText(text: String, rank: Rank?, style: TextStyle, modifier: Modifier = Modifier, plain: Color = Fetch.colors.text) {
    val m = rank?.let(MEDALS::getValue)
    val moving = m != null && rank >= Rank.VISIONARY
    val now = if (moving && LocalMotion.current) rememberSlowTicker() else null
    val art = rememberPuffs(rank == Rank.DEVILS_PHOTOGRAPHER)
    val look = when {
        m == null || rank == Rank.PHOTOGRAPHER -> style.copy(color = plain)
        moving -> style.copy(color = Color.White, fontWeight = FontWeight(600))
        else -> style.copy(brush = Brush.verticalGradient(listOf(lerp(m.light, Color.White, 0.25f), lerp(m.light, m.dark, if (rank == Rank.ARTIST) 0.25f else 0.55f)))).let {
            when (rank) { Rank.INSTRUCTOR -> it.copy(fontStyle = FontStyle.Italic); Rank.SPARTAN, Rank.CENTURION, Rank.LIGHT_CHASER -> it.copy(fontWeight = FontWeight(600)); Rank.TIME_TRAVELLER -> it.copy(fontFamily = GeistMono); else -> it }
        }
    }
    if (!moving) return BasicText(text, modifier.then(if (rank != null && rank >= Rank.DARKROOM) Modifier.shines(m!!.dark) else Modifier), look, maxLines = 1)
    val at = { now?.value ?: 1_700L }
    BasicText(
        text,
        modifier.shines(if (rank == Rank.DEVILS_PHOTOGRAPHER) Color(0xFFFF4A12) else if (rank == Rank.VISIONARY) m!!.dark else Color(0xFFB98BFF))
            .drawBehind { if (art.isNotEmpty()) fire(art, at(), size.width * 0.02f, size.width * 0.98f, size.height * 0.42f, size.height * 0.85f, (8 + size.width / size.height * 9).toInt(), 0.42f) }
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val ms = at(); val h = size.height; val slide = ms / 3_400f % 1f * h * 5
                drawRect(
                    when (rank) {
                        Rank.DEVILS_PHOTOGRAPHER -> Brush.verticalGradient(0f to Color(0xFFFF7A2A), 0.45f to Color(0xFFFFC24D), 0.85f to Color(0xFFFFF3C4), startY = h * 0.05f * sin(ms / 190f), endY = h)
                        // White gold with all colours in it.
                        Rank.ETERNAL -> Brush.linearGradient(RAINBOW.map { lerp(it, Color.White, 0.45f) }, Offset(-slide, 0f), Offset(h * 5 - slide, h), TileMode.Repeated)
                        Rank.VISIONARY -> Brush.linearGradient(AURORA, Offset(-slide, 0f), Offset(h * 5 - slide, h), TileMode.Repeated)
                        else -> Brush.linearGradient(RAINBOW, Offset(-slide, 0f), Offset(h * 5 - slide, h), TileMode.Repeated)
                    }, blendMode = BlendMode.SrcIn,
                )
            },
        look, maxLines = 1,
    )
}

/** Light behind something written. */
private fun Modifier.shines(c: Color) = drawBehind {
    val r = size.height * 0.95f
    withTransform({ scale((size.width / size.height).coerceAtLeast(1f), 1f, center) }) { drawCircle(Brush.radialGradient(listOf(c.copy(alpha = 0.24f), Color.Transparent), center, r), r, center) }
}

/** The medal with its name, under somebody's name. A tap shows it large. */
@Composable
fun RankTag(rank: Rank, modifier: Modifier = Modifier) {
    val c = Fetch.colors
    var open by remember { mutableStateOf(false) }
    val edge = MEDALS.getValue(rank)
    Row(
        modifier.clip(CircleShape).background(Brush.horizontalGradient(listOf(lerp(edge.dark, Color.Black, 0.55f).copy(alpha = 0.75f), c.surfaceHigh.copy(alpha = 0.75f))))
            .border(0.5.dp, Brush.horizontalGradient(listOf(edge.light.copy(alpha = 0.55f), c.stroke)), CircleShape)
            .clickable(role = Role.Button, onClickLabel = "Show the rank") { open = true }.padding(start = 5.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        RankMedal(rank, size = 22.dp)
        RankText(rank.label, rank, Fetch.type.label)
    }
    if (open) RankSheet(rank) { open = false }
}

/** A rank up close. */
@Composable
fun RankSheet(rank: Rank, onDismiss: () -> Unit) = FetchSheet(onDismiss) {
    val c = Fetch.colors
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(176.dp), contentAlignment = Alignment.Center) { RankMedal(rank, size = 156.dp) }
        Spacer(Modifier.height(10.dp))
        RankText(rank.label, rank, Fetch.type.display)
        Spacer(Modifier.height(6.dp))
        Text(rank.line, style = Fetch.type.small, color = c.textSecondary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text("${rank.days} photos of the day in a row", style = Fetch.type.meta, color = c.textMuted)
    }
}
