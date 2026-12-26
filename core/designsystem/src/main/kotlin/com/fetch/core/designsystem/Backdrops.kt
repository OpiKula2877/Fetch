package com.fetch.core.designsystem

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.random.Random

enum class Preset(val key: String, val label: String, /** Moves, and can stand behind the whole app. */ val alive: Boolean = false) {
    NONE("plain", "None"),
    SPACE("space", "Space", true),
    LEAF("leaf", "Leaf", true),
    LINKS("links", "Constellation", true),
    CONTOURS("contours", "Contours", true),
    SHOWER("shower", "Rain", true),
    MOIRE("moire", "Moiré", true),
    GRID("grid", "Grid"),
    DOTS("dots", "Dots"),
    SCAN("scan", "Scanlines"),
    RAIN("rain", "Glyph rain"),
    HAZE("haze", "Haze"),
    GRAIN("grain", "Grain"),
    WAVES("waves", "Waves"),
    STARS("stars", "Stars"),
}

/** How a photo lies behind a chat: at a [zoom] of 0 all of it is seen, at 100 it just fills the place. [x] and [y] say which part, from 0 to 1000. */
data class Place(val zoom: Int = 100, val x: Int = 500, val y: Int = 500) {
    /** How large a photo of [wide] by [tall] is drawn in a place of this size. */
    fun size(wide: Int, tall: Int, w: Float, h: Float): Size {
        val fit = minOf(w / wide, h / tall); val fill = maxOf(w / wide, h / tall)
        val k = if (zoom <= 100) fit + (fill - fit) * zoom / 100f else fill * zoom / 100f
        return Size(wide * k, tall * k)
    }
}

/** A background that comes as bytes with the server instead of from this phone's storage. */
const val SHARED_PICTURE = "image"

fun presetOf(value: String?): Preset? =
    value?.removePrefix("preset:")?.let { if (it == "none") Preset.NONE.key else it }?.let { k -> Preset.entries.firstOrNull { it.key == k } }

/**
 * The chat wallpaper; null continues what is behind the app. [dim] is how much of it is covered in black, in percent:
 * at 0 it is there in full. Left out, presets are drawn faintly and a photo gets a black scrim strong enough that light
 * text keeps a 7:1 contrast over its average brightness.
 */
@Composable
fun ChatBackground(value: String?, modifier: Modifier = Modifier, picture: ByteArray? = null, tint: Color? = null, /** A sample on a small tile. */ small: Boolean = false, dim: Int? = null, place: Place = Place()) {
    val c = Fetch.colors
    val ink = tint ?: Color.White
    val scene = presetOf(value)?.takeIf { it.alive }
    val shade = dim?.let { it.coerceIn(0, 100) / 100f }
    if (value == null) return Box(modifier.fillMaxSize().scenery(quiet = !small, small = small, tint = tint))
    if (scene != null) return Box(modifier.fillMaxSize().scenery(quiet = !small && shade == null, scene = scene, tint = tint, small = small, full = shade != null)) { Shade(shade) }
    Box(modifier.fillMaxSize().background(c.bg)) {
        when {
            value == SHARED_PICTURE -> if (picture != null) PhotoBackground(picture.contentHashCode(), shade, place) { loadWithLuminance(picture) }
            value.startsWith("image:") -> value.removePrefix("image:").substringBefore("?v=").let { path -> PhotoBackground(path, shade, place) { loadWithLuminance(path) } }
            else -> when (presetOf(value)) {
                Preset.GRID -> Canvas(Modifier.fillMaxSize()) { grid(if (tint == null) c.hairline else ink.copy(alpha = 0.09f)) }
                Preset.DOTS -> Canvas(Modifier.fillMaxSize()) { dots(if (tint == null) c.stroke else ink.copy(alpha = 0.17f)) }
                Preset.SCAN -> Canvas(Modifier.fillMaxSize()) { scan() }
                Preset.RAIN -> GlyphRain(ink)
                Preset.HAZE -> Canvas(Modifier.fillMaxSize()) { haze(tint) }
                Preset.GRAIN -> Grain(alpha = 0.07f)
                Preset.WAVES -> Canvas(Modifier.fillMaxSize()) { waves(ink) }
                Preset.STARS -> Canvas(Modifier.fillMaxSize()) { stars(ink) }
                else -> {}
            }
        }
        if (!value.startsWith(SHARED_PICTURE)) Shade(shade)
    }
}

@Composable
private fun Shade(much: Float?) { if (much != null && much > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = much))) }

private fun DrawScope.grid(color: Color) {
    val step = 28.dp.toPx()
    var x = 0f
    while (x < size.width) { drawLine(color, Offset(x, 0f), Offset(x, size.height), 1f); x += step }
    var y = 0f
    while (y < size.height) { drawLine(color, Offset(0f, y), Offset(size.width, y), 1f); y += step }
}

private fun DrawScope.dots(color: Color) {
    val step = 18.dp.toPx()
    val r = 0.9.dp.toPx()
    var y = step / 2
    var row = 0
    while (y < size.height) {
        var x = if (row % 2 == 0) step / 2 else step
        while (x < size.width) { drawCircle(color, r, Offset(x, y)); x += step }
        y += step
        row++
    }
}

private fun DrawScope.scan() {
    val step = 3.dp.toPx()
    var y = 0f
    while (y < size.height) { drawLine(Color.White.copy(alpha = 0.025f), Offset(0f, y), Offset(size.width, y), 1f); y += step }
    drawRect(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f)), radius = size.maxDimension * 0.75f))
}

private fun DrawScope.waves(ink: Color) {
    val gap = 22.dp.toPx()
    var base = gap / 2
    var row = 0
    while (base < size.height + gap) {
        val path = androidx.compose.ui.graphics.Path()
        var x = 0f
        path.moveTo(0f, base)
        while (x <= size.width) {
            // Two slow swells added up never quite repeat, like contour lines on a map.
            val t = x / size.width
            path.lineTo(x, base + gap * 0.55f * (kotlin.math.sin(t * 7f + row * 0.35f) + 0.6f * kotlin.math.sin(t * 3f - row * 0.22f)))
            x += 8f
        }
        drawPath(path, ink.copy(alpha = 0.07f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        base += gap
        row++
    }
}

private fun DrawScope.stars(ink: Color) {
    val r = Random(7)
    repeat((size.width * size.height / (density * density) / 1400f).toInt().coerceAtMost(600)) {
        val near = r.nextFloat()
        drawCircle(ink.copy(alpha = 0.06f + near * near * 0.3f), (0.4f + near * 0.8f) * density, Offset(r.nextFloat() * size.width, r.nextFloat() * size.height))
    }
}

private fun DrawScope.haze(tint: Color?) {
    drawRect(Brush.radialGradient(listOf(tint?.copy(alpha = 0.13f) ?: Color(0x14FFFFFF), Color.Transparent), center = Offset(size.width * 0.15f, size.height * 0.1f), radius = size.maxDimension * 0.7f))
    drawRect(Brush.radialGradient(listOf(tint?.copy(alpha = 0.08f) ?: Color(0x0F9AA3FF), Color.Transparent), center = Offset(size.width * 0.9f, size.height * 0.75f), radius = size.maxDimension * 0.6f))
}

@Composable
private fun GlyphRain(ink: Color) {
    val type = Fetch.type.meta
    val columns = remember { List(40) { i -> Random(i).let { r -> List(60) { "01アイウエオカキクケコ#$%".random(r) } } } }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    Canvas(Modifier.fillMaxSize()) {
        val colW = 16.dp.toPx()
        val rowH = 15.dp.toPx()
        columns.forEachIndexed { i, col ->
            val x = i * colW
            if (x > size.width) return@forEachIndexed
            col.forEachIndexed { j, ch ->
                val y = j * rowH
                if (y > size.height) return@forEachIndexed
                val a = ((Random(i * 131 + j).nextFloat() - 0.55f) * 0.16f).coerceAtLeast(0f)
                if (a > 0f) drawText(measurer, ch.toString(), Offset(x, y), type.copy(color = ink.copy(alpha = a)))
            }
        }
    }
}

@Composable
private fun PhotoBackground(key: Any, shade: Float?, place: Place, load: () -> Photo?) {
    val c = Fetch.colors
    var image by remember(key) { mutableStateOf<Photo?>(null) }
    LaunchedEffect(key) {
        image = withContext(Dispatchers.IO) { load() }
    }
    val (bmp, lum, small) = image ?: return
    Canvas(Modifier.fillMaxSize().clipToBounds()) {
        val s = place.size(bmp.width, bmp.height, size.width, size.height)
        val whole = IntSize(size.width.roundToInt(), size.height.roundToInt())
        // What a photo leaves free is filled with its own colours, out of focus and darker.
        if (s.width < size.width - 1 || s.height < size.height - 1) { drawImage(small, dstSize = whole, filterQuality = FilterQuality.High); drawRect(Color.Black.copy(alpha = 0.45f)) }
        drawImage(
            bmp, dstOffset = IntOffset(((size.width - s.width) * place.x / 1000f).roundToInt(), ((size.height - s.height) * place.y / 1000f).roundToInt()),
            dstSize = IntSize(s.width.roundToInt(), s.height.roundToInt()), filterQuality = FilterQuality.Medium,
        )
    }
    // Left to us: black enough that the lightest text stays readable, with a floor that keeps photos calm.
    Shade(shade ?: maxOf(0.45f, Contrast.scrimFor(c.text, lum, target = 7f)))
}

private data class Photo(val image: ImageBitmap, val luminance: Float, val small: ImageBitmap)

private fun loadWithLuminance(path: String): Photo? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    // A window can be much wider than a phone.
    while (bounds.outWidth / sample > (if (Device.PC) 3840 else 1440) || bounds.outHeight / sample > 2560) sample *= 2
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.withLuminance()
}.getOrNull()

private fun loadWithLuminance(bytes: ByteArray): Photo? =
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.withLuminance() }.getOrNull()

private fun android.graphics.Bitmap.withLuminance(): Photo {
    val bmp = this
    // 95th-percentile luminance of a small thumbnail: a few bright spots shouldn't be ignored.
    val thumb = android.graphics.Bitmap.createScaledBitmap(bmp, 24, 24, true)
    val lums = FloatArray(24 * 24) { i ->
        val p = thumb.getPixel(i % 24, i / 24)
        Contrast.luminance(Color(p))
    }.sorted()
    return Photo(bmp.asImageBitmap(), lums[(lums.size * 0.95f).toInt().coerceAtMost(lums.size - 1)], thumb.asImageBitmap())
}
