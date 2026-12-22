package com.fetch.core.designsystem

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.fetch.core.model.PictureFrame
import com.fetch.core.model.PresenceStatus
import com.fetch.core.model.ProfileEffect
import com.fetch.core.model.ProfileLook
import kotlin.math.PI
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.cos
import kotlin.math.sin

/** Milliseconds since this came on screen. Stands still when decorations may not move. */
@Composable
fun rememberTicker(moving: Boolean): State<Long> {
    val on = moving && LocalMotion.current
    // Not zero: a still picture should show the effect, not its empty first moment.
    val at = remember { mutableLongStateOf(1_700L) }
    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect
        val start = withFrameMillis { it } - at.longValue
        while (true) withFrameMillis { at.longValue = it - start }
    }
    return at
}

/** The same "random" number for the same moment, so effects flicker without keeping state. */
private fun noise(a: Int, b: Int): Float {
    var h = a * 374761393 + b * 668265263
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0x7fffffff) / 2147483647f
}

/** A picture that moves if there is something to move, in the frame its owner picked. */
@Composable
fun ProfilePicture(
    name: String,
    image: ByteArray?,
    modifier: Modifier = Modifier,
    motion: ByteArray? = null,
    look: ProfileLook = ProfileLook(),
    size: Dp = 84.dp,
    presence: PresenceStatus? = null,
) {
    val c = Fetch.colors
    val moving = remember(motion?.contentHashCode()) { motion?.let(Motion::decode) }
    val now = rememberTicker(moving != null || look.frame != PictureFrame.NONE && look.frame != PictureFrame.RING)
    val a = look.accent.tint(c.text)
    val b = look.accent2.tintOrNull() ?: a
    val art = rememberPuffs(look.frame in HAZY)
    Box(modifier.size(size).drawBehind { frame(look.frame, a, b, now.value); wild(look.frame, look.accent != 0L, a, b, art, now.value, front = false) }) {
        Avatar(name, image, size = size)
        if (moving != null) {
            val sheet = remember(moving) { moving.sheet.asImageBitmap() }
            Canvas(Modifier.size(size).clip(CircleShape)) {
                val i = moving.frameAt(now.value)
                val s = moving.side
                drawImage(
                    sheet, IntOffset(i % moving.columns * s, i / moving.columns * s), IntSize(s, s),
                    dstSize = IntSize(this.size.width.toInt(), this.size.height.toInt()), filterQuality = FilterQuality.Medium,
                )
            }
        }
        if (look.frame >= PictureFrame.CLOUDS) Canvas(Modifier.size(size)) { wild(look.frame, look.accent != 0L, a, b, art, now.value, front = true) }
        if (presence != null && presence != PresenceStatus.INVISIBLE) {
            // Centred on the circle's edge, which is 0.146 of the size away from the corner.
            val dot = (size.value * 0.2f).coerceIn(8f, 16f)
            PresenceDot(presence, Modifier.align(Alignment.BottomEnd).padding((size.value * 0.146f - dot / 2).coerceAtLeast(0f).dp), size = dot.dp)
        }
    }
}

/** One moment of a moving picture, filling whatever it is drawn into. */
@Composable
fun MotionPicture(motion: Motion, modifier: Modifier = Modifier) {
    val now = rememberTicker(true)
    val sheet = remember(motion) { motion.sheet.asImageBitmap() }
    Canvas(modifier) {
        val i = motion.frameAt(now.value)
        val s = motion.side
        drawImage(sheet, IntOffset(i % motion.columns * s, i / motion.columns * s), IntSize(s, s), dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Medium)
    }
}

/** A sticker, moving if it can. */
@Composable
fun StickerPicture(image: ByteArray?, sheet: ByteArray?, name: String, modifier: Modifier = Modifier) {
    val moving = remember(sheet?.contentHashCode()) { sheet?.let(Motion::decode) }
    if (moving != null) return MotionPicture(moving, modifier.semantics { contentDescription = name })
    val still = remember(image?.contentHashCode()) { image?.let { b -> runCatching { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull() } }
    if (still != null) Image(still, name, modifier, contentScale = ContentScale.Fit) else Box(modifier)
}

private fun DrawScope.frame(f: PictureFrame, a: Color, b: Color, ms: Long) {
    val d = density
    val r = size.minDimension / 2 + 4 * d
    val ring = Brush.linearGradient(listOf(a, b), Offset(center.x - r, center.y - r), Offset(center.x + r, center.y + r))
    fun dot(angle: Float, radius: Float, at: Float, color: Color) =
        drawCircle(color, radius, Offset(center.x + at * cos(angle), center.y + at * sin(angle)))
    when (f) {
        PictureFrame.NONE -> Unit
        PictureFrame.RING -> drawCircle(ring, r, style = Stroke(1.6f * d))
        PictureFrame.PULSE -> {
            drawCircle(ring, r, style = Stroke(1.6f * d))
            repeat(2) { i ->
                val t = ((ms / 2600f) + i * 0.5f) % 1f
                drawCircle(lerp(a, b, t).copy(alpha = (1 - t) * (1 - t) * 0.6f), r + t * 14 * d, style = Stroke(1.2f * d))
            }
        }
        PictureFrame.ORBIT -> {
            drawCircle(a.copy(alpha = 0.22f), r + d, style = Stroke(0.8f * d))
            val turn = ms / 3400f * 360f
            rotate(turn) {
                drawCircle(Brush.sweepGradient(0f to Color.Transparent, 0.55f to Color.Transparent, 1f to b), r + d, style = Stroke(1.6f * d))
            }
            dot((turn / 180f * PI).toFloat(), 2.8f * d, r + d, b)
            dot((-turn * 0.6f / 180f * PI).toFloat(), 1.8f * d, r + 5 * d, a)
        }
        PictureFrame.DIAL -> rotate(ms / 60_000f * 360f) {
            repeat(60) { i ->
                val long = i % 5 == 0
                val t = i / 60f
                val angle = (t * 2 * PI).toFloat()
                val from = r
                val to = r + (if (long) 5f else 2.5f) * d
                drawLine(
                    lerp(a, b, 1 - kotlin.math.abs(2 * t - 1)).copy(alpha = if (long) 1f else 0.55f),
                    Offset(center.x + from * cos(angle), center.y + from * sin(angle)), Offset(center.x + to * cos(angle), center.y + to * sin(angle)), 1.1f * d, StrokeCap.Round,
                )
            }
        }
        PictureFrame.GLITCH -> {
            val step = (ms / 90).toInt()
            // Calm most of the time; every couple of seconds the ring slips.
            val slip = if (ms % 2_600 < 540) (noise(step, 1) - 0.5f) * 9 * d else 0.8f * d
            drawCircle(Color(0xFFFF2A6D).copy(alpha = 0.8f), r, center + Offset(-slip, 0f), style = Stroke(1.4f * d))
            drawCircle(Color(0xFF00F0FF).copy(alpha = 0.8f), r, center + Offset(slip, slip * 0.3f), style = Stroke(1.4f * d))
            repeat(5) { i ->
                val start = noise(if (slip > d) step else 0, 10 + i) * 360f
                drawArc(ring, start, 30f + 50f * noise(i, 3), false, Offset(center.x - r, center.y - r), Size(2 * r, 2 * r), style = Stroke(1.8f * d))
            }
        }
        // The rest is drawn by [wild].
        else -> Unit
    }
}

/** What moves over a profile's banner. */
@Composable
fun EffectLayer(effect: ProfileEffect, a: Color, b: Color, modifier: Modifier = Modifier) {
    if (effect == ProfileEffect.NONE) return
    val now = rememberTicker(true)
    Canvas(modifier.clipToBounds()) { effect(effect, a, b, now.value) }
}

private fun DrawScope.effect(e: ProfileEffect, a: Color, b: Color, ms: Long) {
    val d = density
    val w = size.width
    val h = size.height
    when (e) {
        ProfileEffect.NONE -> Unit
        ProfileEffect.STATIC -> {
            val step = (ms / 70).toInt()
            val cell = 3 * d
            repeat(420) { i ->
                val v = noise(step, i)
                drawRect(lerp(a, b, v).copy(alpha = 0.1f + 0.4f * v), Offset(noise(step + 1, i) * w, (noise(step + 2, i) * h / cell).toInt() * cell), Size(cell * (1 + 2 * v), 1.2f * d))
            }
            // A band of worse reception wanders down.
            val y = (ms / 3_800f % 1f) * (h * 1.4f) - h * 0.2f
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, a.copy(alpha = 0.16f), Color.Transparent), y, y + 26 * d), Offset(0f, y), Size(w, 26 * d))
        }
        ProfileEffect.RAIN -> repeat((w / (9 * d)).toInt()) { i ->
            val speed = 0.35f + 0.65f * noise(i, 1)
            val long = (14 + 34 * noise(i, 2)) * d
            val y = ((ms / 1000f * speed * 0.55f + noise(i, 3)) % 1f) * (h + long) - long
            val x = (i + 0.5f) * 9 * d
            val c = lerp(a, b, noise(i, 4))
            drawLine(Brush.verticalGradient(listOf(Color.Transparent, c.copy(alpha = 0.65f * speed)), y, y + long), Offset(x, y), Offset(x, y + long), 1.1f * d, StrokeCap.Round)
            drawCircle(c.copy(alpha = speed), 1.1f * d, Offset(x, y + long))
        }
        ProfileEffect.SWEEP -> {
            var y = 0f
            while (y < h) { drawLine(Color.Black.copy(alpha = 0.22f), Offset(0f, y), Offset(w, y), 1f); y += 3 * d }
            val at = (ms / 3_200f % 1f) * (h * 1.5f)
            val tail = 46 * d
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, b.copy(alpha = 0.3f)), at - tail, at), Offset(0f, at - tail), Size(w, tail))
            drawLine(a.copy(alpha = 0.9f), Offset(0f, at), Offset(w, at), 1.2f * d)
        }
        ProfileEffect.DUST -> repeat(46) { i ->
            val t = (ms / (7_000f + 9_000f * noise(i, 1)) + noise(i, 2)) % 1f
            val x = noise(i, 3) * w + sin(t * 6f + i) * 9 * d
            val glow = sin(t * PI).toFloat() * (0.35f + 0.65f * noise(i, 4))
            val c = lerp(a, b, noise(i, 5))
            val y = h * (1.05f - 1.1f * t)
            val r = (0.7f + 1.5f * noise(i, 6)) * d
            drawCircle(c.copy(alpha = glow * 0.22f), r * 3, Offset(x, y))
            drawCircle(c.copy(alpha = glow), r, Offset(x, y))
        }
        ProfileEffect.GLITCH -> {
            val step = (ms / 80).toInt()
            val burst = ms % 2_400 < 700
            repeat(if (burst) 15 else 3) { i ->
                val y = noise(step, i) * h
                val tall = (2 + 13 * noise(step, i + 50)) * d
                val dx = (noise(step, i + 90) - 0.5f) * w * 0.5f
                val c = when (i % 3) { 0 -> Color(0xFFFF2A6D); 1 -> Color(0xFF00F0FF); else -> lerp(a, b, noise(i, 1)) }
                drawRect(c.copy(alpha = if (burst) 0.32f else 0.14f), Offset(dx, y), Size(w * (0.3f + 0.6f * noise(step, i + 20)), tall))
            }
        }
    }
}

/** Patterns drawn where a banner would be, unique to each [seed] and calm enough to read over. */
enum class Pattern(val key: String, val label: String) { TILES("tiles", "Tiles"), RINGS("rings", "Rings"), LINES("lines", "Lines") }

@Composable
fun KeyPattern(seed: String, modifier: Modifier = Modifier, tint: Color = Fetch.colors.text, columns: Int = 10, pattern: String = "", tint2: Color? = null) {
    val c = Fetch.colors
    val bits = remember(seed) {
        val r = java.util.Random(seed.hashCode().toLong() * 31 + seed.length)
        List(1024) { r.nextFloat() }
    }
    val end = tint2 ?: tint
    Canvas(modifier.clipToBounds().background(c.surface)) {
        when (pattern) {
            Pattern.RINGS.key -> repeat(3) { k ->
                val at = Offset(bits[k] * size.width, bits[k + 9] * size.height)
                val count = 9 + (bits[k + 20] * 8).toInt()
                repeat(count) { i ->
                    val t = i / count.toFloat()
                    drawCircle(lerp(tint, end, t).copy(alpha = 0.3f * (1 - t)), (i + 1) * size.width / 26, at, style = Stroke((0.6f + bits[i + 30 * (k + 1)] * 2.4f) * density))
                }
            }
            Pattern.LINES.key -> {
                val step = size.width / 34
                repeat(80) { i ->
                    val v = bits[i]
                    val x = i * step - size.height
                    drawLine(lerp(tint, end, (i / 60f).coerceAtMost(1f)).copy(alpha = 0.05f + v * v * 0.34f), Offset(x, size.height), Offset(x + size.height, 0f), (0.6f + 3f * v * v) * density)
                }
            }
            else -> {
                val cell = size.width / columns
                val rows = (size.height / cell).toInt() + 1
                val gap = cell * 0.16f
                for (y in 0 until rows) for (x in 0 until (columns + 1) / 2) {
                    val v = bits[(y * 37 + x * 7) % bits.size]
                    if (v < 0.42f) continue
                    listOf(x, columns - 1 - x).distinct().forEach { cx ->
                        drawRect(lerp(tint, end, cx / columns.toFloat()).copy(alpha = 0.05f + (v - 0.42f) * 0.42f), Offset(cx * cell + gap / 2, y * cell + gap / 2), Size(cell - gap, cell - gap))
                    }
                }
            }
        }
    }
}

/** Banner that melts into the page, so whatever is written below sits on the page's own dark. */
@Composable
fun BannerImage(seed: String, image: ByteArray?, a: Color, b: Color?, modifier: Modifier = Modifier, pattern: String = "", effect: ProfileEffect = ProfileEffect.NONE) {
    val c = Fetch.colors
    val bmp = remember(image?.contentHashCode()) { image?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() } }
    Box(modifier.clipToBounds()) {
        if (bmp != null) Image(bmp, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        else KeyPattern(seed, Modifier.matchParentSize(), tint = a, columns = 24, pattern = pattern, tint2 = b)
        EffectLayer(effect, a, b ?: a, Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.45f to c.bg.copy(alpha = 0.2f), 1f to c.bg)))
    }
}

/** Shape of a banner, and where the picture covers it. Parts of its width and height. */
object Banner {
    const val RATIO = 2.8f
    /** Middle of the picture and its radius, in banner heights, on a phone of usual width. */
    const val FACE_Y = 0.93f
    const val FACE_R = 0.35f
}

/** A camera sitting on the edge of a round (or [square]) picture, whole and in front of it. */
@Composable
fun PictureBadge(size: Dp, modifier: Modifier = Modifier, square: Boolean = false, badge: Dp = (size.value * 0.34f).coerceIn(22f, 30f).dp) {
    val c = Fetch.colors
    // The point of the edge at half past four; a square's is its corner.
    val edge = if (square) size * 0.94f else size * 0.854f
    Box(modifier) {
        Box(
            Modifier.offset(edge - badge / 2, edge - badge / 2).requiredSize(badge).background(c.bg, CircleShape).padding(2.dp).background(c.text, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(FetchIcons.Camera, null, tint = c.bg, modifier = Modifier.size(badge * 0.5f)) }
    }
}

/** The top of a profile: banner with its effect, framed picture, name and lines below. */
@Composable
fun ProfileHeader(
    id: String,
    name: String,
    image: ByteArray?,
    modifier: Modifier = Modifier,
    banner: ByteArray? = null,
    motion: ByteArray? = null,
    look: ProfileLook = ProfileLook(),
    presence: PresenceStatus? = null,
    line: String? = null,
    about: String = "",
    nameColors: Pair<Color, Color?>? = null,
    onPicture: (() -> Unit)? = null,
    onBanner: (() -> Unit)? = null,
    below: @Composable ColumnScope.() -> Unit = {},
) {
    val c = Fetch.colors
    val a = look.accent.tint(c.text)
    val b = look.accent2.tintOrNull()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Always the same shape, so what was cut out in the editor is what everybody sees.
        val height = maxWidth / Banner.RATIO
        BannerImage(id, banner, a, b, Modifier.fillMaxWidth().height(height).then(if (onBanner != null) Modifier.clickable(onClickLabel = "Change the banner", onClick = onBanner) else Modifier), effect = look.effect)
        Column(Modifier.fillMaxWidth().padding(top = height - 56.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.background(c.bg, CircleShape).padding(3.dp)) {
                ProfilePicture(name, image, if (onPicture != null) Modifier.clickable(interactionSource = null, indication = null, onClickLabel = "Change the picture", onClick = onPicture) else Modifier, motion, look, 88.dp, presence)
                if (onPicture != null) PictureBadge(88.dp, Modifier.matchParentSize().padding(3.dp))
            }
            Spacer(Modifier.height(14.dp))
            val (first, second) = nameColors ?: (a to b)
            NameText(name, Fetch.type.display, first = first, second = second)
            if (line != null) { Spacer(Modifier.height(3.dp)); Text(line, style = Fetch.type.meta, color = c.textMuted) }
            if (about.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(about, style = Fetch.type.small, color = c.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            below()
        }
    }
}
