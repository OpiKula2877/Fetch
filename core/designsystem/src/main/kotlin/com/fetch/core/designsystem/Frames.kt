package com.fetch.core.designsystem

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.fetch.core.model.PictureFrame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Frames made of [rememberPuffs]. */
internal val HAZY = setOf(PictureFrame.CLOUDS, PictureFrame.FLAMES, PictureFrame.ESSENCE)

private const val TAU = (2 * PI).toFloat()

private fun at(a: Int, b: Int): Float {
    var h = a * 374761393 + b * 668265263
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0x7fffffff) / 2147483647f
}

/** The frames that leave the circle's line. Part of each lies behind the picture and part, [front], over its edge. */
internal fun DrawScope.wild(f: PictureFrame, own: Boolean, a: Color, b: Color, art: List<ImageBitmap>, ms: Long, front: Boolean) {
    when (f) {
        PictureFrame.CLOUDS -> if (art.isNotEmpty()) clouds(if (own) a else Color(0xFFDDE4F0), if (own) b else Color(0xFF8E9BB8), art, ms, front)
        PictureFrame.FLAMES -> if (art.isNotEmpty()) flames(art, ms, front)
        PictureFrame.ESSENCE -> if (art.isNotEmpty()) essence(art, ms, front)
        PictureFrame.LIGHTNING -> lightning(if (own) a else Color(0xFF9CC2FF), ms, front)
        PictureFrame.PETALS -> petals(if (own) a else Color(0xFFFFC2D6), if (own) b else Color(0xFFFF7AA8), ms, front)
        PictureFrame.STARS -> stars(if (own) a else Color.White, if (own) b else Color(0xFFBFD0FF), ms, front)
        else -> Unit
    }
}

internal fun DrawScope.puff(img: ImageBitmap, x: Float, y: Float, side: Float, turn: Float, alpha: Float, tint: Color, glow: Boolean = false, tall: Float = 1f) {
    if (alpha < 0.01f) return
    val h = side * tall
    rotate(turn, Offset(x, y)) {
        drawImage(
            img, dstOffset = IntOffset((x - side / 2).toInt(), (y - h / 2).toInt()), dstSize = IntSize(side.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)),
            alpha = alpha.coerceAtMost(1f), colorFilter = ColorFilter.tint(tint, if (glow) BlendMode.SrcIn else BlendMode.Modulate),
            blendMode = if (glow) BlendMode.Plus else BlendMode.SrcOver, filterQuality = FilterQuality.Low,
        )
    }
}

/** A bank of cloud the picture sinks into, drifting slowly round. */
private fun DrawScope.clouds(light: Color, dark: Color, art: List<ImageBitmap>, ms: Long, front: Boolean) {
    val r = size.minDimension / 2
    val n = 18
    repeat(n) { i ->
        // More of it below than above, like something resting on the weather.
        val angle = i / n.toFloat() * TAU + 0.10f * sin(ms / 3_100f + i * 2.1f)
        val low = (sin(angle) + 1) / 2
        if (front != (i % 2 == 0 && low > 0.35f)) return@repeat
        val far = r * (1.02f + 0.07f * sin(ms / 2_600f + i * 1.3f) + if (front) 0.06f else 0f)
        val side = r * (0.72f + 0.5f * low + 0.18f * at(i, 5))
        val turn = at(i, 2) * 360f + ms / (90f + 60f * at(i, 3)) * (if (i % 2 == 0) 1 else -1)
        puff(art[i % 4], center.x + far * cos(angle), center.y + far * sin(angle), side, turn, if (front) 0.8f else 0.95f, lerp(dark, light, (0.35f + 0.65f * at(i, 7) * (1.2f - low * 0.4f)).coerceAtMost(1f)))
    }
}

/** Fire that starts on the circle's edge and is pulled up around it. */
internal fun DrawScope.flames(art: List<ImageBitmap>, ms: Long, front: Boolean) {
    val r = size.minDimension / 2
    repeat(if (front) 22 else 110) { i ->
        val k = if (front) i + 200 else i
        val turns = ms / (520f + 620f * at(k, 1)) + at(k, 2)
        val life = turns % 1f
        val round = turns.toInt()
        // Thickest below, thinner towards the shoulders.
        val spread = (at(k, round * 3 + 4) * 2 - 1).let { it * abs(it).pow(0.15f) }
        val angle = (PI / 2).toFloat() + spread * if (front) 1.1f else 2.25f
        val x0 = cos(angle) * r * 1.01f
        val y0 = sin(angle) * r * 1.01f
        val rise = r * (if (front) 0.26f else 0.45f + 0.65f * at(k, 9)) * life
        // Follows the circle up, then lets go of it and sways.
        val hug = if (y0 > 0) sin(life * 1.6f) * 0.30f * (y0 / r) * if (x0 > 0) r else -r else 0f
        val sway = 0.06f * r * sin(ms / 170f + k * 1.7f) * life
        val side = r * (if (front) 0.20f else 0.34f) * (1f - 0.75f * life) * (0.7f + 0.6f * at(k, 6))
        val heat = 1 - life
        val color = if (heat > 0.6f) lerp(Color(0xFFFF8A1F), Color(0xFFFFC857), ((heat - 0.6f) * 2.5f).coerceAtMost(1f)) else lerp(Color(0xFFC01A06), Color(0xFFFF7A1A), (heat * 1.66f).coerceAtMost(1f))
        // A few torn ones keep the edge from looking airbrushed.
        val torn = k % 4 == 0
        puff(
            art[if (torn) k / 4 % 4 else 4], center.x + x0 + (if (front) 0f else hug) + sway, center.y + y0 - rise, side * if (torn) 1.7f else 1f, if (torn) at(k, 7) * 360f else 12f * sin(ms / 210f + k),
            (life * 8f).coerceAtMost(1f) * heat.pow(0.8f) * if (front) 0.45f else 0.6f, color, glow = true, tall = if (torn) 1.2f else 2.1f,
        )
    }
    if (!front) repeat(9) { i ->
        val life = (ms / (1_300f + 900f * at(i, 21)) + at(i, 22)) % 1f
        val x = center.x + (at(i, 23) * 2 - 1) * r * 1.05f + 0.10f * r * sin(life * 7 + i)
        val y = center.y + r * (0.4f - 1.9f * life)
        drawCircle(Color(0xFFFFB45A).copy(alpha = (1 - life) * 0.9f), r * 0.022f, Offset(x, y), blendMode = BlendMode.Plus)
    }
}

/** Blue breath that streams round the circle and lets go of small lights. */
private fun DrawScope.essence(art: List<ImageBitmap>, ms: Long, front: Boolean) {
    val r = size.minDimension / 2
    repeat(if (front) 7 else 26) { i ->
        val k = if (front) i + 60 else i
        val speed = 5_200f + 4_200f * at(k, 1)
        val angle = (ms / speed + at(k, 2)) * TAU * if (k % 5 == 0) -1 else 1
        val far = r * (1.03f + 0.13f * at(k, 3) + 0.05f * sin(ms / 900f + k))
        val glow = 0.5f + 0.5f * sin(ms / 700f + k * 1.9f)
        val color = lerp(Color(0xFF1746FF), Color(0xFF8BE9FF), at(k, 4) * 0.7f + 0.3f * glow)
        // Stretched along the way it flies.
        puff(art[k % 4], center.x + far * cos(angle), center.y + far * sin(angle), r * (0.30f + 0.16f * at(k, 5)), angle * 180f / PI.toFloat(), (if (front) 0.35f else 0.62f) * (0.55f + 0.45f * glow), color, glow = true, tall = 2.3f)
    }
    if (front) return
    drawCircle(Brush.radialGradient(0.70f to Color.Transparent, 0.80f to Color(0xFF2E6BFF).copy(alpha = 0.40f), 1f to Color.Transparent, center = center, radius = r * 1.28f), r * 1.28f, blendMode = BlendMode.Plus)
    repeat(12) { i ->
        val life = (ms / (2_200f + 1_800f * at(i, 31)) + at(i, 32)) % 1f
        val angle = at(i, 33) * TAU + life * 0.9f
        val far = r * (1.02f + 0.34f * life)
        val p = Offset(center.x + far * cos(angle), center.y + far * sin(angle))
        val alpha = sin(life * PI).toFloat()
        drawCircle(Color(0xFF4F8BFF).copy(alpha = 0.35f * alpha), r * 0.07f, p, blendMode = BlendMode.Plus)
        drawCircle(Color(0xFFD9F6FF).copy(alpha = alpha), r * 0.02f, p, blendMode = BlendMode.Plus)
    }
}

/** Sparks that crawl along the edge; every now and then one leaps away from it. */
private fun DrawScope.lightning(color: Color, ms: Long, front: Boolean) {
    val r = size.minDimension / 2
    val path = Path()
    fun strike(alpha: Float, width: Float) {
        drawPath(path, color.copy(alpha = 0.16f * alpha), style = Stroke(width * 7, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = BlendMode.Plus)
        drawPath(path, color.copy(alpha = 0.45f * alpha), style = Stroke(width * 3, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = BlendMode.Plus)
        drawPath(path, lerp(color, Color.White, 0.75f).copy(alpha = alpha), style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    if (!front) {
        drawCircle(color.copy(alpha = 0.10f), r * 1.05f, style = Stroke(r * 0.10f))
        drawCircle(color.copy(alpha = 0.40f), r * 1.03f, style = Stroke(r * 0.012f))
    }
    repeat(5) { i ->
        if (front != (i == 4)) return@repeat
        val turns = ms / (700f + 900f * at(i, 1)) + at(i, 2)
        val round = turns.toInt()
        val life = turns % 1f
        if (life > 0.62f) return@repeat
        val flicker = if (at(round * 31 + (life * 14).toInt(), i) < 0.22f) 0.25f else 1f
        val alpha = flicker * (1 - life / 0.62f).pow(0.5f)
        // Jumps to a new shape a few times while it lasts.
        val shape = round * 17 + (life * 9).toInt()
        val from = at(round, i * 5 + 3) * TAU + life * 0.5f
        val sweep = 0.7f + 1.1f * at(round, i * 5 + 4)
        fun bolt(steps: Int, point: (Int) -> Pair<Float, Float>) {
            path.reset()
            repeat(steps + 1) { s ->
                val (far, angle) = point(s)
                val x = center.x + r * far * cos(angle)
                val y = center.y + r * far * sin(angle)
                if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
        }
        bolt(13) { s ->
            val t = s / 13f
            (1.05f + (at(shape + s * 7, i) - 0.5f) * 0.17f * sin(t * PI).toFloat()) to from + sweep * t
        }
        strike(alpha, r * 0.022f)
        val mid = from + sweep * (0.3f + 0.4f * at(round, i + 40))
        bolt(4) { s -> (1.05f + 0.07f * s) to mid + (at(shape + s * 11, i + 9) - 0.5f) * 0.16f + 0.03f * s }
        strike(alpha * 0.8f, r * 0.014f)
    }
}

/** One petal, two high, notched at the tip as a cherry's are. */
private val PETAL = Path().apply {
    moveTo(0f, 1f)
    cubicTo(-0.75f, 0.35f, -0.72f, -0.65f, -0.18f, -1f)
    lineTo(0f, -0.76f)
    lineTo(0.18f, -1f)
    cubicTo(0.72f, -0.65f, 0.75f, 0.35f, 0f, 1f)
    close()
}

/** Blossom carried round by a slow wind. */
private fun DrawScope.petals(light: Color, deep: Color, ms: Long, front: Boolean) {
    val r = size.minDimension / 2
    if (!front) drawCircle(Brush.linearGradient(listOf(light.copy(alpha = 0.8f), deep.copy(alpha = 0.5f))), r * 1.04f, style = Stroke(r * 0.02f))
    repeat(15) { i ->
        if (front != (i % 3 == 0)) return@repeat
        val angle = (ms / (15_000f + 9_000f * at(i, 1)) + at(i, 2)) * TAU
        val far = r * (1.04f + 0.20f * at(i, 3) + 0.06f * sin(ms / 1_300f + i))
        val big = r * (0.10f + 0.08f * at(i, 4))
        // Turning over in the air narrows it.
        val flip = abs(cos(ms / (700f + 500f * at(i, 5)) + i))
        val color = lerp(light, deep, 0.75f * at(i, 6) + 0.25f * (1 - flip))
        translate(center.x + far * cos(angle), center.y + far * sin(angle)) {
            rotate(ms / (28f + 30f * at(i, 7)) + 360f * at(i, 8), Offset.Zero) {
                scale(big * (0.45f + 0.55f * flip), big, Offset.Zero) { drawPath(PETAL, Brush.verticalGradient(listOf(lerp(color, Color.White, 0.35f), color), -1f, 1f)) }
            }
        }
    }
}

/** A thin sky round the edge whose stars take turns. */
private fun DrawScope.stars(a: Color, b: Color, ms: Long, front: Boolean) {
    val r = size.minDimension / 2
    if (!front) {
        drawCircle(Brush.radialGradient(0.70f to Color.Transparent, 0.79f to b.copy(alpha = 0.22f), 1f to Color.Transparent, center = center, radius = r * 1.3f), r * 1.3f)
        repeat(54) { i ->
            val angle = at(i, 1) * TAU + ms / 60_000f * TAU
            val far = r * (1.03f + 0.22f * at(i, 2).pow(1.6f))
            val on = 0.35f + 0.65f * (0.5f + 0.5f * sin(ms / (500f + 900f * at(i, 3)) + i * 2.4f))
            drawCircle(lerp(a, b, at(i, 4)).copy(alpha = on * 0.85f), r * (0.008f + 0.012f * at(i, 5)), Offset(center.x + far * cos(angle), center.y + far * sin(angle)))
        }
    }
    repeat(9) { i ->
        if (front != (i % 3 == 0)) return@repeat
        val turns = ms / (1_700f + 1_500f * at(i, 11)) + at(i, 12)
        val round = turns.toInt()
        val shine = sin(turns % 1f * PI).toFloat().pow(2)
        val angle = at(i + round * 13, 14) * TAU
        val p = Offset(center.x + r * 1.06f * cos(angle), center.y + r * 1.06f * sin(angle))
        val long = r * (0.10f + 0.14f * at(i + round, 15)) * shine
        if (long < 0.5f) return@repeat
        val color = lerp(a, b, at(i, 16))
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.55f * shine), Color.Transparent), p, long), long, p)
        for (v in listOf(Offset(long, 0f), Offset(0f, long))) {
            drawLine(Brush.linearGradient(listOf(Color.Transparent, lerp(color, Color.White, 0.6f).copy(alpha = shine), Color.Transparent), p - v, p + v), p - v, p + v, r * 0.018f, StrokeCap.Round)
        }
    }
}
