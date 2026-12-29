package com.fetch.core.designsystem

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.BoxScope
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.BoxWithConstraintsScope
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
import com.fetch.core.model.Rank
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

/** Slow things step together, about thirty times a second. */
internal const val BEAT = 33L

/**
 * Waits after the frame at [last] ms for the next beat. Everybody's beats fall on the same moments, so a background and
 * a banner that move at once share a frame instead of asking for one each.
 */
internal suspend fun beat(last: Long, every: Long = BEAT) { val early = 8; delay((((last + early) / every + 1) * every - early - last).coerceAtLeast(1)) }

/** How long a [rememberSlowTicker] waits between its steps, in ms. */
val LocalPace = staticCompositionLocalOf { BEAT }

/** Stops what moves in [content] while none of it is in sight, and otherwise lets it take a step every [pace] ms. */
@Composable
fun InSight(modifier: Modifier = Modifier, pace: Long = LocalPace.current, content: @Composable BoxScope.() -> Unit) {
    var seen by remember { mutableStateOf(false) }
    val motion = LocalMotion.current
    Box(modifier.onGloballyPositioned { seen = !it.boundsInWindow().isEmpty }) { CompositionLocalProvider(LocalMotion provides (motion && seen), LocalPace provides pace) { content() } }
}

/** The same at no more than thirty steps a second, for large things that move slowly. */
@Composable
fun rememberSlowTicker(): State<Long> {
    val on = LocalMotion.current
    val pace = LocalPace.current
    val at = remember { mutableLongStateOf(4_700L) }
    LaunchedEffect(on, pace) {
        if (!on) return@LaunchedEffect
        val start = withFrameMillis { it } - at.longValue
        var last = start
        while (true) { beat(last, pace); withFrameMillis { last = it; at.longValue = it - start } }
    }
    return at
}

/** The same "random" number for the same moment, so effects flicker without keeping state. */
internal fun noise(a: Int, b: Int): Float {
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
    val now = rememberSlowTicker()
    Canvas(modifier.clipToBounds().graphicsLayer()) { effect(effect, a, b, now.value) }
}

private fun DrawScope.effect(e: ProfileEffect, a: Color, b: Color, ms: Long) {
    val d = density
    val w = size.width
    val h = size.height
    val t = ms / 1000f
    when (e) {
        ProfileEffect.NONE -> Unit
        // Snow that gathers in clouds, as when a channel almost comes in.
        ProfileEffect.STATIC -> {
            val step = (ms / 66).toInt()
            val cell = 2.6f * d
            val columns = (w / cell).toInt(); val rows = (h / cell).toInt()
            repeat((columns * rows * 0.3f).toInt().coerceAtMost(2_600)) { i ->
                val x = noise(step, i); val y = noise(step + 7919, i)
                val thick = 0.5f + 0.5f * sin(x * 7f + t * 0.9f + 2 * sin(y * 5f - t * 0.7f))
                val v = noise(step + 31, i)
                if (v < thick * thick * 0.9f) drawRect(lerp(a, b, v).copy(alpha = 0.25f + 0.65f * thick * v), Offset((x * columns).toInt() * cell, (y * rows).toInt() * cell), Size(cell * (if (v > 0.55f) 2 else 1) - 0.6f * d, cell - 0.9f * d))
            }
            val y = (t / 4.2f % 1f) * h * 1.3f - h * 0.15f
            repeat(34) { i -> drawRect(lerp(a, Color.White, 0.4f).copy(alpha = 0.7f * noise(step, i + 9000)), Offset(noise(step + 1, i) * w, y + (noise(step + 2, i) - 0.5f) * 12 * d), Size((8 + 46 * noise(step + 3, i)) * d, 1.1f * d)) }
        }
        // Three depths of it, slanted, with drops that burst.
        ProfileEffect.RAIN -> {
            repeat((w / (3.6f * d)).toInt()) { i ->
                val near = noise(i, 1); val speed = 0.55f + 0.9f * near
                val long = (9 + 30 * near) * d
                val u = (t * speed + noise(i, 2)) % 1f
                val y = u * (h + long) - long; val x = noise(i, 3) * (w + h * 0.16f) - y * 0.14f
                val c = lerp(a, b, noise(i, 4))
                drawLine(Brush.verticalGradient(listOf(Color.Transparent, c.copy(alpha = 0.18f + 0.65f * near * near)), y, y + long), Offset(x + long * 0.14f, y), Offset(x, y + long), (0.6f + 0.8f * near) * d, StrokeCap.Round)
            }
            repeat(16) { i ->
                val beat = t * (0.9f + 0.5f * noise(i, 5)) + noise(i, 6); val k = beat.toInt(); val u = beat - k
                val at = Offset(noise(i, k + 50) * w, h * (0.35f + 0.5f * noise(i, k + 90))); val r = (3 + 12 * u) * d
                drawOval(lerp(a, b, noise(i, 7)).copy(alpha = (1 - u) * 0.6f), Offset(at.x - r, at.y - r * 0.3f), Size(2 * r, 0.6f * r), style = Stroke(0.8f * d))
            }
        }
        // A wall of small lamps; a wave of light runs across and leaves them glowing.
        ProfileEffect.SWEEP -> {
            val gap = 7.5f * d
            val at = (t / 3.4f % 1f) * (w + h * 0.5f + 190 * d)
            var y = gap / 2; var row = 0
            while (y < h) {
                var x = gap / 2 + if (row % 2 == 0) 0f else gap / 2
                while (x < w) {
                    val behind = at - (x + y * 0.5f)
                    val lit = if (behind < 0) (1 + behind / (14 * d)).coerceAtLeast(0f) else (1 - behind / (190 * d)).coerceAtLeast(0f).let { it * it }
                    if (lit > 0.02f) drawCircle(lerp(b, lerp(a, Color.White, 0.35f), lit).copy(alpha = lit), (0.7f + 1.7f * lit) * d, Offset(x, y))
                    x += gap
                }
                y += gap * 0.87f; row++
            }
        }
        // Some of it close to the eye and out of focus.
        ProfileEffect.DUST -> repeat(64) { i ->
            val near = noise(i, 9).let { it * it * it }
            val u = (t / (9f + 10f * noise(i, 1)) + noise(i, 2)) % 1f
            val x = noise(i, 3) * w + (sin(u * 7f + i) * 11 + sin(t * 0.4f) * 14 * near) * d
            val glow = sin(u * PI).toFloat() * (0.35f + 0.65f * noise(i, 4)) * (0.75f + 0.25f * sin(t * 2.4f + i))
            val c = lerp(a, b, noise(i, 5))
            val at = Offset(x, h * (1.05f - 1.1f * u))
            if (near > 0.3f) {
                val r = (5 + 15 * near) * d
                drawCircle(Brush.radialGradient(0f to c.copy(alpha = glow * 0.14f), 0.8f to c.copy(alpha = glow * 0.2f), 1f to Color.Transparent, center = at, radius = r), r, at)
            } else {
                val r = (0.6f + 1.4f * noise(i, 6)) * d
                drawCircle(Brush.radialGradient(listOf(c.copy(alpha = glow * 0.5f), Color.Transparent), at, r * 4.5f), r * 4.5f, at)
                drawCircle(lerp(c, Color.White, 0.4f).copy(alpha = glow), r, at)
            }
        }
        // Quiet, then for a moment everything slips.
        ProfileEffect.GLITCH -> {
            val step = (ms / 66).toInt()
            val burst = ms % 2_600 < 760
            repeat(if (burst) 17 else 4) { i ->
                val y = noise(step, i) * h; val tall = (0.8f + 9 * noise(step, i + 50).let { it * it * it }) * d
                val x = (noise(step, i + 90) - 0.25f) * w; val long = w * (0.08f + 0.6f * noise(step, i + 20)); val slip = (2 + 9 * noise(step, i + 130)) * d
                val strong = if (burst) 0.75f else 0.4f
                drawRect(Color(0xFFFF2A6D).copy(alpha = strong), Offset(x - slip, y), Size(long, tall))
                drawRect(Color(0xFF00F0FF).copy(alpha = strong), Offset(x + slip, y + tall * 0.5f), Size(long, tall))
                drawRect(lerp(a, b, noise(i, 1)).copy(alpha = strong), Offset(x, y + tall * 0.25f), Size(long, tall))
            }
            if (burst) repeat(5) { g ->
                val ox = noise(step / 2, g) * w; val oy = noise(step / 2, g + 9) * h; val cell = 4 * d
                repeat(26) { i -> if (noise(step, g * 40 + i) > 0.5f) drawRect((if (i % 2 == 0) a else b).copy(alpha = 0.8f), Offset(ox + i % 9 * cell, oy + i / 9 * cell), Size(cell - d, cell - d)) }
            }
        }
    }
}

/** Patterns drawn where a banner would be, unique to each [seed] and calm enough to read over. */
enum class Pattern(val key: String, val label: String) {
    TILES("tiles", "Tiles"), RINGS("rings", "Rings"), LINES("lines", "Lines"),
    CONTOURS("contours", "Contours"), WAVES("waves", "Waves"), HALFTONE("halftone", "Halftone"), HORIZON("horizon", "Horizon"), MARBLE("marble", "Marble"), GRAFFITI("graffiti", "Graffiti");

    internal val rich get() = this >= CONTOURS

    /** What nothing, or something from a newer version, is drawn as. */
    companion object { fun of(key: String) = entries.firstOrNull { it.key == key } ?: TILES }
}

@Composable
fun KeyPattern(seed: String, modifier: Modifier = Modifier, tint: Color = Fetch.colors.text, columns: Int = 10, pattern: String = "", tint2: Color? = null) {
    val c = Fetch.colors
    val bits = remember(seed) {
        val r = java.util.Random(seed.hashCode().toLong() * 31 + seed.length)
        List(1024) { r.nextFloat() }
    }
    val end = tint2 ?: tint
    val which = Pattern.of(pattern)
    if (which.rich) {
        val now = rememberSlowTicker()
        return Canvas(modifier.clipToBounds().graphicsLayer()) { drawRect(c.bg); richPattern(which, seed.hashCode(), tint, end, c.bg, now.value / 1000f) }
    }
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

/** Banner that melts into whatever is behind the page. */
@Composable
fun BannerImage(seed: String, image: ByteArray?, a: Color, b: Color?, modifier: Modifier = Modifier, pattern: String = "", effect: ProfileEffect = ProfileEffect.NONE, own: Color? = a, open: Boolean = false) {
    val c = Fetch.colors
    val bmp = remember(image?.contentHashCode()) { image?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() } }
    val scene = BannerScene.of(pattern)
    Box(modifier.clipToBounds().melts(0.45f, 0.8f, open)) {
        if (bmp != null) Image(bmp, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        else if (scene != null) {
            val now = rememberSlowTicker()
            Canvas(Modifier.matchParentSize().graphicsLayer()) { bannerScene(scene, size, own, b, c.bg, now.value, inside = true) }
        } else KeyPattern(seed, Modifier.matchParentSize(), tint = a, columns = 24, pattern = pattern, tint2 = b)
        EffectLayer(effect, a, b ?: a, Modifier.matchParentSize())
    }
}

/** Whole at the top, [half] gone a little below the middle, nothing left at the bottom: whatever is behind shows through. */
internal fun Modifier.melts(from: Float, half: Float, open: Boolean = false) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    drawRect(Brush.verticalGradient(0f to Color.Black, from to Color.Black.copy(alpha = half), 1f to Color.Transparent), blendMode = BlendMode.DstIn)
    if (open) fadeSides()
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

/** What reaches out of the banner, on a page without a [SpillHost]. */
@Composable
private fun Creature(scene: BannerScene, a: Color?, b: Color?, height: Dp) {
    val c = Fetch.colors
    val now = rememberSlowTicker()
    Canvas(Modifier.fillMaxWidth().height(height).graphicsLayer()) { bannerScene(scene, size, a, b, c.bg, now.value, inside = false) }
}

/** The place of a banner that [spill] draws, with whatever reaches out of it. */
@Composable
private fun BoxWithConstraintsScope.Handed(spill: Spill, scene: BannerScene, image: ByteArray?, a: Color?, b: Color?, height: Dp, modifier: Modifier) {
    val now = rememberSlowTicker()
    val photo = remember(image?.contentHashCode()) { image?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() } }
    val px = with(LocalDensity.current) { Size(maxWidth.toPx(), height.toPx()) }
    DisposableEffect(spill, scene, a, b, px, photo) { val mine = Reach(scene, a, b, now, px, photo); spill.reach = mine; onDispose { if (spill.reach === mine) spill.reach = null } }
    Box(modifier.fillMaxWidth().height(height).onGloballyPositioned { spill.at = it.positionInRoot() })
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
    /** What their photos of the day made of them. */
    rank: Rank? = null,
    onPicture: (() -> Unit)? = null,
    onBanner: (() -> Unit)? = null,
    below: @Composable ColumnScope.() -> Unit = {},
) {
    val c = Fetch.colors
    val a = look.accent.tint(c.text)
    val b = look.accent2.tintOrNull()
    // Scrolled out of sight, none of it moves.
    InSight(modifier.fillMaxWidth()) { BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Always the same shape, so what was cut out in the editor is what everybody sees.
        val height = maxWidth / Banner.RATIO
        val touch = if (onBanner != null) Modifier.clickable(onClickLabel = "Change the banner", onClick = onBanner) else Modifier
        val scene = BannerScene.of(look.banner)
        val spill = LocalSpill.current
        if (scene != null && spill != null) Handed(spill, scene, banner, look.accent.tintOrNull(), b, height, touch)
        else BannerImage(id, banner, a, b, Modifier.fillMaxWidth().height(height).then(touch), pattern = look.banner, own = look.accent.tintOrNull(), open = LocalOpenSides.current)
        // Larger than the banner, so that it runs out into the page instead of ending with an edge.
        EffectLayer(look.effect, a, b ?: a, Modifier.fillMaxWidth().height(height * 1.55f).melts(0.5f, 0.75f, LocalOpenSides.current).then(if (scene != null && spill != null) Modifier.dimsUnderTitle(spill) else Modifier))
        if (scene != null && spill == null) Creature(scene, look.accent.tintOrNull(), b, height)
        Column(Modifier.fillMaxWidth().padding(top = height - 56.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.background(c.bg, CircleShape).padding(3.dp)) {
                ProfilePicture(name, image, if (onPicture != null) Modifier.clickable(interactionSource = null, indication = null, onClickLabel = "Change the picture", onClick = onPicture) else Modifier, motion, look, 88.dp, presence)
                if (onPicture != null) PictureBadge(88.dp, Modifier.matchParentSize().padding(3.dp))
            }
            Spacer(Modifier.height(14.dp))
            val (first, second) = nameColors ?: (a to b)
            Column(Modifier.plateAround(), horizontalAlignment = Alignment.CenterHorizontally) {
                NameText(name, Fetch.type.display, first = first, second = second)
                if (line != null) { Spacer(Modifier.height(3.dp)); Text(line, style = Fetch.type.meta, color = c.textMuted) }
                if (rank != null) { Spacer(Modifier.height(9.dp)); RankTag(rank) }
                if (about.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(about, style = Fetch.type.small, color = c.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
                below()
            }
        }
    } }
}
