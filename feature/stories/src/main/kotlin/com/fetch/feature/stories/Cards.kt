package com.fetch.feature.stories

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.fetch.core.designsystem.Geist
import com.fetch.core.designsystem.GeistMono
import com.fetch.core.protocol.SongW
import java.time.LocalDate
import java.time.format.TextStyle as Named
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private val SOFT = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, 2f), 16f)
private fun sans(size: Float, weight: Int = 600) = TextStyle(fontFamily = Geist, fontWeight = FontWeight(weight), fontSize = size.sp)
private fun mono(size: Float) = TextStyle(fontFamily = GeistMono, fontWeight = FontWeight(500), fontSize = size.sp)
private val TextLayoutResult.w get() = size.width.toFloat()
private val TextLayoutResult.h get() = size.height.toFloat()
private fun box(s: Size) = Rect(-s.width / 2, -s.height / 2, s.width / 2, s.height / 2)

// ───────────────────────── the song ─────────────────────────

private const val RECORD = 500f
private const val COVER = 148f
private const val BEATS = 46f
private const val WAVES = 640f

private fun Art.name(s: Song, most: Float, size: Float) = line(s.name.ifBlank { "Sound" }, sans(size), most)
private fun Art.artist(s: Song, most: Float, size: Float) = s.artist.takeIf { it.isNotBlank() }?.let { line(it, sans(size, 500), most) }

internal fun Art.cardSize(s: Song): Size = when (s.face) {
    Face.HIDDEN -> Size.Zero
    Face.COVER -> Size(22 + COVER + 28 + max(name(s, 430f, 42f).w, artist(s, 430f, 32f)?.w ?: 0f) + 30 + BEATS + 34, COVER + 44)
    Face.VINYL -> Size(RECORD, RECORD + 22 + name(s, 620f, 46f).h + (artist(s, 620f, 32f)?.h ?: 0f))
    Face.LINE -> Size(32 + BEATS + 20 + line(oneLine(s), sans(40f), 640f).w + 36, 94f)
    Face.WAVE -> Size(WAVES + 64, 34 + 130f + 20 + max(name(s, 420f, 36f).h, 40f) + 26)
}

private fun oneLine(s: Song) = s.name.ifBlank { "Sound" } + if (s.artist.isBlank()) "" else " · ${s.artist}"

/** The part of a song that moves, in pixels of the story. */
internal fun Art.moving(d: Disc): SongW {
    val s = d.song; val r = box(cardSize(s)); val p = d.place
    fun of(kind: String, at: Rect, colour: Color = Color.White, wave: ByteArray? = null): SongW {
        val a = Math.toRadians(p.turn.toDouble()); val c = at.center
        return SongW(
            kind, p.x + ((c.x * cos(a) - c.y * sin(a)) * p.size).toFloat(), p.y + ((c.x * sin(a) + c.y * cos(a)) * p.size).toFloat(), at.width * p.size, at.height * p.size, p.turn,
            colour.toArgb().toLong() and 0xFFFFFFFFL, wave,
        )
    }
    return when (s.face) {
        Face.HIDDEN -> SongW(SongW.HIDDEN)
        Face.VINYL -> of(SongW.SPIN, record(r))
        Face.COVER, Face.LINE -> of(SongW.BEAT, beats(s, r), s.ink)
        Face.WAVE -> of(SongW.WAVE, waves(r), s.ink, ByteArray(s.wave.size) { s.wave[it].coerceIn(0, 100).toByte() })
    }
}

private val Song.ink get() = if (light) Color(0xFF0E0E10) else Color.White
private fun record(r: Rect) = Rect(-RECORD / 2, r.top, RECORD / 2, r.top + RECORD)
private fun beats(s: Song, r: Rect) = if (s.face == Face.COVER) Rect(r.right - 34 - BEATS, -26f, r.right - 34, 26f) else Rect(r.left + 32, -20f, r.left + 32 + BEATS, 20f)
private fun waves(r: Rect) = Rect(-WAVES / 2, r.top + 34, WAVES / 2, r.top + 34 + 130)

internal fun DrawScope.card(s: Song, art: Art, ms: Long, part: Float) {
    val r = box(art.cardSize(s)); val ink = s.ink; val pale = ink.copy(alpha = 0.62f)
    val ground = if (s.light) Color(0xFFF7F7F8) else Color(0xF0111113)
    when (s.face) {
        Face.HIDDEN -> Unit
        Face.COVER -> {
            shade(r, 40f); drawRoundRect(ground, r.topLeft, r.size, CornerRadius(40f))
            val c = Rect(Offset(r.left + 22, -COVER / 2), Size(COVER, COVER))
            clipPath(Path().apply { addRoundRect(RoundRect(c, CornerRadius(24f))) }) { cover(s, c) }
            val x = c.right + 28; val n = art.name(s, 430f, 42f); val a = art.artist(s, 430f, 32f)
            val top = -(n.h + (a?.h?.plus(4) ?: 0f)) / 2
            drawText(n, ink, Offset(x, top)); a?.let { drawText(it, pale, Offset(x, top + n.h + 4)) }
            beat(beats(s, r), ink, ms)
        }
        Face.LINE -> {
            shade(r, 47f); drawRoundRect(ground, r.topLeft, r.size, CornerRadius(47f))
            beat(beats(s, r), ink, ms)
            val t = art.line(oneLine(s), sans(40f), 640f); drawText(t, ink, Offset(r.left + 32 + BEATS + 20, -t.h / 2))
        }
        Face.VINYL -> {
            val d = record(r)
            for (i in 5 downTo 1) drawCircle(Color.Black.copy(alpha = 0.07f), RECORD / 2 + i * 5, d.center + Offset(0f, i * 2f))
            withTransform({ rotate(turned(ms), d.center) }) { vinyl(s, d) }
            val n = art.name(s, 620f, 46f); val a = art.artist(s, 620f, 32f)
            drawText(n, Color.White, Offset(-n.w / 2, d.bottom + 22), shadow = SOFT); a?.let { drawText(it, Color.White.copy(alpha = 0.85f), Offset(-it.w / 2, d.bottom + 22 + n.h), shadow = SOFT) }
        }
        Face.WAVE -> {
            if (s.light) shade(r, 44f)
            drawRoundRect(if (s.light) ground else Color.Black.copy(alpha = 0.5f), r.topLeft, r.size, CornerRadius(44f))
            wave(waves(r), s.wave.size, { s.wave[it] }, ink.copy(alpha = 0.38f), 1f); wave(waves(r), s.wave.size, { s.wave[it] }, ink, part)
            val n = art.name(s, 420f, 36f); val y = r.top + 34 + 130 + 20
            drawText(n, ink, Offset(-WAVES / 2, y)); art.artist(s, WAVES - n.w - 40, 30f)?.let { drawText(it, pale, Offset(WAVES / 2 - it.w, y + (n.h - it.h) / 2)) }
        }
    }
}

/** A little under a turn in four seconds: slower than a real one, or nobody could read what is on it. */
internal fun turned(ms: Long) = ms % 4_400 / 4_400f * 360f

private fun DrawScope.vinyl(s: Song, d: Rect) {
    val c = d.center; val r = RECORD / 2
    val (base, groove) = if (s.light) Color(0xFFF1EFEA) to Color.Black else Color(0xFF0B0B0D) to Color.White
    drawCircle(base, r, c)
    var g = r - 14; var i = 0
    while (g > r * 0.42f) { drawCircle(groove.copy(alpha = if (i % 7 == 0) 0.16f else 0.06f), g, c, style = Stroke(1.6f)); g -= 6.5f; i++ }
    val shine = groove.copy(alpha = if (s.light) 0.1f else 0.17f)
    drawCircle(Brush.sweepGradient(0f to Color.Transparent, 0.07f to shine, 0.14f to Color.Transparent, 0.5f to Color.Transparent, 0.57f to shine, 0.64f to Color.Transparent, 1f to Color.Transparent, center = c), r, c)
    val l = r * 0.4f; val label = Rect(c, l)
    clipPath(Path().apply { addOval(label) }) { cover(s, label) }
    drawCircle(Color.Black.copy(alpha = 0.35f), l, c, style = Stroke(3f))
    drawCircle(base, 15f, c); drawCircle(groove.copy(alpha = 0.3f), 15f, c, style = Stroke(2f))
}

private val SHADES = listOf(0xFF6D5BFF to 0xFF17B8D6, 0xFFFF7A59 to 0xFF8E2DE2, 0xFF1FBF8F to 0xFF175CD3, 0xFFF5A524 to 0xFFE5484D, 0xFFFF8FC7 to 0xFF6A5BFF, 0xFF3A3F47 to 0xFF0E0F12)

/** The picture that came with a song. Without one its name decides on two colours, always the same. */
internal fun DrawScope.cover(s: Song, r: Rect) {
    s.cover?.let { return fitted(it, r) }
    val (a, b) = SHADES[abs(s.name.hashCode() % SHADES.size)]
    drawRect(Brush.linearGradient(listOf(Color(a), Color(b)), r.topLeft, r.bottomRight), r.topLeft, r.size)
    val u = r.width / 100; val c = r.center; val w = Color.White.copy(alpha = 0.94f)
    drawCircle(w, 8.5f * u, c + Offset(-11 * u, 15 * u)); drawCircle(w, 8.5f * u, c + Offset(17 * u, 10 * u))
    drawPath(Path().apply { moveTo(c.x - 5 * u, c.y + 15 * u); lineTo(c.x - 5 * u, c.y - 18 * u); lineTo(c.x + 23 * u, c.y - 23 * u); lineTo(c.x + 23 * u, c.y + 10 * u) }, w, style = Stroke(5f * u, cap = StrokeCap.Round))
    drawLine(w, c + Offset(-5 * u, -13 * u), c + Offset(23 * u, -18 * u), 9 * u)
}

private const val REST = 0.3f

/** Bars that jump. Standing still they are as short as they get, so that moving ones always cover them. */
internal fun DrawScope.beat(r: Rect, colour: Color, ms: Long) {
    val n = 4; val w = r.width / (n * 2 - 1)
    repeat(n) { i ->
        val k = if (ms <= 0) REST else REST + (1 - REST) * abs(sin(ms / 1000f * (3.1f + i * 1.3f) + i * 1.7f))
        val h = r.height * k
        drawRoundRect(colour, Offset(r.left + i * 2 * w, r.bottom - h), Size(w, h), CornerRadius(w / 2))
    }
}

/** The first [part] of the bars of a sound, the loudest as high as [r]. */
internal fun DrawScope.wave(r: Rect, n: Int, loud: (Int) -> Int, colour: Color, part: Float) {
    val gap = r.width / n; val w = gap * 0.56f
    for (i in 0 until min(n, (n * part + 0.5f).toInt())) {
        val h = max(loud(i) / 100f * r.height, w)
        drawRoundRect(colour, Offset(r.left + i * gap + (gap - w) / 2, r.center.y - h / 2), Size(w, h), CornerRadius(w / 2))
    }
}

/** Moves what [s] says on a finished [picture], which fills everything there is to draw on. */
internal fun DrawScope.moves(s: SongW, picture: ImageBitmap, ms: Long, part: Float) = withTransform({ scale(size.width / WIDE, size.width / WIDE, Offset.Zero) }) {
    val c = Offset(s.x, s.y); val r = Rect(c.x - s.wide / 2, c.y - s.tall / 2, c.x + s.wide / 2, c.y + s.tall / 2)
    when (s.kind) {
        // The record is in the picture already. Turning just this round piece of it needs nothing else.
        SongW.SPIN -> clipPath(Path().apply { addOval(Rect(c, s.wide / 2 - 1)) }) {
            withTransform({ rotate(turned(ms), c) }) { drawImage(picture, dstOffset = IntOffset.Zero, dstSize = IntSize(WIDE.toInt(), TALL.toInt()), filterQuality = FilterQuality.Medium) }
        }
        SongW.BEAT -> withTransform({ rotate(s.turn, c) }) { beat(r, Color(s.colour), ms) }
        SongW.WAVE -> s.wave?.let { v -> withTransform({ rotate(s.turn, c) }) { wave(r, v.size, { v[it].toInt().coerceIn(0, 100) }, Color(s.colour), part) } }
    }
}

// ───────────────────────── small facts ─────────────────────────

private const val TILE = 128f

private fun parts(t: Tag): LocalDate = runCatching { LocalDate.parse(t.text) }.getOrDefault(LocalDate.of(2026, 1, 1))
private fun says(t: Tag): String = when (t.kind) {
    Tag.Kind.DATE -> parts(t).let { "${it.dayOfMonth} ${it.month.getDisplayName(Named.FULL, Locale.ENGLISH)}" }
    Tag.Kind.PERSON -> "@${t.text}"; Tag.Kind.TOPIC -> "#${t.text}"; else -> t.text
}
private fun Art.pill(t: Tag) = line(says(t), if (t.kind == Tag.Kind.TIME) mono(66f) else sans(62f), 860f)
private fun Tag.look(): Int = if (kind == Tag.Kind.TIME || kind == Tag.Kind.DATE) 1 else face

internal fun Art.tagSize(t: Tag): Size = when {
    t.kind == Tag.Kind.TIME && t.face == 0 -> line(t.text, Hand.HEAVY.style(230f)).let { Size(it.w, it.h) }
    t.kind == Tag.Kind.TIME && t.face == 1 -> Size(4 * TILE + 3 * 12 + 44, 184f)
    t.kind == Tag.Kind.TIME && t.face == 2 -> Size(400f, 400f)
    t.kind == Tag.Kind.DATE && t.face == 0 -> Size(300f, 330f)
    t.kind == Tag.Kind.DATE && t.face == 1 -> line(says(t), Hand.HEAVY.style(130f), 1_000f).let { Size(it.w, it.h) }
    else -> pill(t).let { Size(it.w + 84 + if (t.kind == Tag.Kind.SPOT) 58 else 0, it.h + 40) }
}

internal fun DrawScope.tag(t: Tag, art: Art) {
    val r = box(art.tagSize(t))
    when {
        t.kind == Tag.Kind.TIME && t.face == 0 -> drawText(art.line(t.text, Hand.HEAVY.style(230f)), Color.White, r.topLeft, shadow = SOFT)
        t.kind == Tag.Kind.DATE && t.face == 1 -> drawText(art.line(says(t), Hand.HEAVY.style(130f), 1_000f), Color.White, r.topLeft, shadow = SOFT)
        t.kind == Tag.Kind.TIME && t.face == 1 -> {
            var x = r.left
            t.text.filter { it.isDigit() }.padStart(4, '0').take(4).forEachIndexed { i, digit ->
                if (i == 2) { drawCircle(Color.White, 9f, Offset(x + 16, -26f)); drawCircle(Color.White, 9f, Offset(x + 16, 26f)); x += 44 }
                drawRoundRect(Color(0xF2111113), Offset(x, r.top), Size(TILE, r.height), CornerRadius(26f))
                val n = art.line("$digit", mono(136f)); drawText(n, Color.White, Offset(x + (TILE - n.w) / 2, -n.h / 2))
                drawLine(Color.Black, Offset(x, 0f), Offset(x + TILE, 0f), 4f)
                x += TILE + 12
            }
        }
        t.kind == Tag.Kind.TIME && t.face == 2 -> {
            val at = t.text.split(':').map { it.toIntOrNull() ?: 0 }; val h = at.getOrElse(0) { 0 }; val m = at.getOrElse(1) { 0 }
            shade(r, r.width / 2); drawCircle(Color(0xF2111113), r.width / 2, Offset.Zero)
            repeat(12) { i -> val a = i * PI / 6; val long = if (i % 3 == 0) 30f else 14f; val o = r.width / 2 - 22; drawLine(Color.White.copy(alpha = if (i % 3 == 0) 1f else 0.5f), ray(a, o - long), ray(a, o), 7f, StrokeCap.Round) }
            drawLine(Color.White, Offset.Zero, ray((h % 12 + m / 60.0) * PI / 6, 92f), 16f, StrokeCap.Round)
            drawLine(Color.White, Offset.Zero, ray(m * PI / 30, 142f), 10f, StrokeCap.Round); drawCircle(Color(0xFFE5484D), 13f, Offset.Zero)
        }
        t.kind == Tag.Kind.DATE && t.face == 0 -> {
            val d = parts(t)
            shade(r, 44f); drawRoundRect(Color(0xFFF7F7F8), r.topLeft, r.size, CornerRadius(44f))
            fun put(s: String, style: TextStyle, colour: Color, y: Float) { val l = art.line(s, style); drawText(l, colour, Offset(-l.w / 2, y - l.h / 2)) }
            put(d.month.getDisplayName(Named.SHORT, Locale.ENGLISH).uppercase(), sans(44f), Color(0xFFE5484D), r.top + 54)
            put("${d.dayOfMonth}", Hand.HEAVY.style(140f), Color(0xFF0E0E10), 12f)
            put(d.dayOfWeek.getDisplayName(Named.FULL, Locale.ENGLISH), sans(34f, 500), Color(0xFF6B6B72), r.bottom - 48)
        }
        else -> {
            val look = t.look(); val l = art.pill(t)
            val ink = if (look == 0) Color(0xFF0E0E10) else Color.White
            when (look) {
                0 -> { shade(r, 34f); drawRoundRect(Color(0xFFF7F7F8), r.topLeft, r.size, CornerRadius(34f)) }
                1 -> drawRoundRect(Color.Black.copy(alpha = 0.55f), r.topLeft, r.size, CornerRadius(34f))
                2 -> { shade(r, 34f); drawRoundRect(Brush.linearGradient(listOf(Color(0xFF6D5BFF), Color(0xFF17B8D6)), r.topLeft, r.bottomRight), r.topLeft, r.size, CornerRadius(34f)) }
            }
            var x = r.left + 42
            if (t.kind == Tag.Kind.SPOT) { withTransform({ translate(x + 20, 0f); scale(28f, 28f, Offset.Zero) }) { drawPath(PIN, if (look == 0) Color(0xFFE5484D) else ink) }; x += 58 }
            drawText(l, ink, Offset(x, -l.h / 2), shadow = if (look == 3) SOFT else Shadow.None)
        }
    }
}

/** The way a hand of a clock points: 0 is up. */
private fun ray(a: Double, long: Float) = Offset((sin(a) * long).toFloat(), (-cos(a) * long).toFloat())

private val PIN = Path().apply {
    fillType = PathFillType.EvenOdd
    moveTo(0f, 1f); cubicTo(-0.2f, 0.6f, -0.72f, 0.25f, -0.72f, -0.28f); cubicTo(-0.72f, -0.7f, -0.4f, -1f, 0f, -1f); cubicTo(0.4f, -1f, 0.72f, -0.7f, 0.72f, -0.28f); cubicTo(0.72f, 0.25f, 0.2f, 0.6f, 0f, 1f); close()
    addOval(Rect(Offset(0f, -0.28f), 0.27f))
}
