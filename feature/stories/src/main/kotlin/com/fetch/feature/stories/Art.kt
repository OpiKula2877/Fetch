package com.fetch.feature.stories

import android.graphics.Bitmap
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.fetch.core.designsystem.Bookish
import com.fetch.core.designsystem.Geist
import com.fetch.core.designsystem.GeistMono
import com.fetch.core.designsystem.Handwritten
import com.fetch.core.designsystem.Narrow
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Pixels are pixels here, whatever the screen: a story looks the same on the canvas and in the finished picture. */
internal val PLAIN_DENSITY = Density(1f, 1f)

private const val WORDS = 84f
private const val EMOJI = 230f
private const val STICKER = 420f
private const val PAD_X = 34f
private const val PAD_Y = 14f

fun Hand.style(size: Float = WORDS): TextStyle {
    val s = size.sp
    return when (this) {
        Hand.PLAIN -> TextStyle(fontFamily = Geist, fontWeight = FontWeight(600), fontSize = s, lineHeight = 1.18.em, letterSpacing = (-0.02).em)
        Hand.POSTER -> TextStyle(fontFamily = Narrow, fontWeight = FontWeight.Bold, fontSize = s * 1.25f, lineHeight = 1.04.em, letterSpacing = (-0.01).em)
        Hand.MONO -> TextStyle(fontFamily = GeistMono, fontWeight = FontWeight(500), fontSize = s * 0.8f, lineHeight = 1.3.em)
        Hand.BOOK -> TextStyle(fontFamily = Bookish, fontWeight = FontWeight.Normal, fontSize = s, lineHeight = 1.22.em)
        Hand.QUOTE -> TextStyle(fontFamily = Bookish, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Normal, fontSize = s, lineHeight = 1.22.em)
        Hand.SCRIPT -> TextStyle(fontFamily = Handwritten, fontWeight = FontWeight.Normal, fontSize = s * 1.05f, lineHeight = 1.3.em)
    }
}

/** What drawing a story needs again and again: the photo, the colours around it and every piece of text laid out. */
class Art(val photo: ImageBitmap, private val fonts: FontFamily.Resolver) {
    private val measurer = TextMeasurer(fonts, PLAIN_DENSITY, LayoutDirection.Ltr, 0)
    /** The photo's own colours above and below, darkened, for where it doesn't reach. */
    val ground: Pair<Int, Int> = averages(photo.asAndroidBitmap())
    /** How much the photo has to grow to be seen whole. */
    val whole: Float = min(WIDE / photo.width, TALL / photo.height)

    /** Tall photos fill everything, wide ones are seen whole. */
    fun start(): Place {
        val fill = max(WIDE / photo.width, TALL / photo.height) / whole
        return Place(size = if (fill < 1.45f) fill else 1f)
    }

    class Laid(val text: TextLayoutResult, val behind: Path, val size: Size)

    private val laid = object : LinkedHashMap<Any, Laid>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Any, Laid>) = size > 24
    }

    // Moving something doesn't change how its words lie.
    fun lay(w: Words): Laid = laid.getOrPut(listOf(w.text, w.hand, w.edge)) {
        val align = when (w.edge) { Edge.LEFT -> TextAlign.Left; Edge.MIDDLE -> TextAlign.Center; Edge.RIGHT -> TextAlign.Right }
        val t = measurer.measure(w.text.ifEmpty { "Text" }, w.hand.style().copy(textAlign = align), constraints = Constraints(maxWidth = (WIDE * 0.86f).toInt()))
        Laid(t, behind(t), Size(t.size.width + 2 * PAD_X, t.size.height + 2 * PAD_Y))
    }

    private fun lay(e: Emoji): TextLayoutResult = laid.getOrPut(e.text) {
        val t = measurer.measure(e.text, TextStyle(fontSize = EMOJI.sp)); Laid(t, Path(), Size(t.size.width.toFloat(), t.size.height.toFloat()))
    }.text

    /** One shape that follows the lines, so that see-through colours don't double where lines meet. */
    private fun behind(t: TextLayoutResult): Path {
        var all = Path()
        for (i in 0 until t.lineCount) {
            val l = t.getLineLeft(i); val r = t.getLineRight(i)
            if (r - l < 1f) continue
            val one = Path().apply { addRoundRect(RoundRect(l, t.getLineTop(i), r + 2 * PAD_X, t.getLineBottom(i) + 2 * PAD_Y, CornerRadius(26f))) }
            all = Path().apply { op(all, one, PathOperation.Union) }
        }
        return all
    }

    fun size(t: Thing): Size = when (t) {
        is Words -> lay(t).size
        is Emoji -> lay(t).size.let { Size(it.width.toFloat(), it.height.toFloat()) }
        is Stuck -> (STICKER / max(t.image.width, t.image.height)).let { Size(t.image.width * it, t.image.height * it) }
    }

    /** Whether a finger at [p] is on it. Small things are easier to hit than they look. */
    fun holds(t: Thing, p: Offset): Boolean {
        val s = size(t); val a = Math.toRadians(-t.place.turn.toDouble())
        val dx = p.x - t.place.x; val dy = p.y - t.place.y
        val x = dx * cos(a) - dy * sin(a); val y = dx * sin(a) + dy * cos(a)
        return abs(x) <= max(s.width * t.place.size / 2, TOUCH) && abs(y) <= max(s.height * t.place.size / 2, TOUCH)
    }

    internal fun DrawScope.thing(t: Thing) = withTransform({ translate(t.place.x, t.place.y); rotate(t.place.turn, Offset.Zero); scale(t.place.size, t.place.size, Offset.Zero) }) {
        when (t) {
            is Words -> {
                val l = lay(t)
                translate(-l.size.width / 2, -l.size.height / 2)
                if (t.solid > 0) drawPath(l.behind, Color(t.ground).copy(alpha = t.solid))
                drawText(l.text, Color(t.colour), Offset(PAD_X, PAD_Y), shadow = if (t.solid > 0.05f) Shadow.None else Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 2f), 14f))
            }
            is Emoji -> lay(t).let { drawText(it, topLeft = Offset(-it.size.width / 2f, -it.size.height / 2f)) }
            is Stuck -> size(t).let { s -> drawImage(t.image, dstOffset = IntOffset((-s.width / 2).toInt(), (-s.height / 2).toInt()), dstSize = IntSize(s.width.toInt(), s.height.toInt()), filterQuality = FilterQuality.Medium) }
        }
    }

    private companion object {
        const val TOUCH = 70f

        fun averages(b: Bitmap): Pair<Int, Int> {
            val s = Bitmap.createScaledBitmap(b, 8, 8, true)
            val px = IntArray(64).also { s.getPixels(it, 0, 8, 0, 0, 8, 8) }
            fun mean(from: Int, to: Int): Int {
                val part = px.slice(from until to)
                fun channel(shift: Int) = (part.sumOf { it shr shift and 255 } / part.size * 0.5f).toInt()
                return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
            }
            return mean(0, 24) to mean(40, 64)
        }
    }
}

private fun DrawScope.translate(x: Float, y: Float) = drawContext.transform.translate(x, y)

/** Draws all of [d], whatever the size of what it is drawn on. The preview and the finished picture both come from here. */
fun DrawScope.story(d: Draft, art: Art) = withTransform({ scale(size.width / WIDE, size.width / WIDE, Offset.Zero) }) {
    val all = Size(WIDE, TALL)
    val tint = d.tint
    drawRect(Brush.verticalGradient(listOf(Color(tint.of(art.ground.first)), Color(tint.of(art.ground.second))), 0f, TALL), size = all)
    val p = d.photo; val k = art.whole * p.size
    withTransform({ translate(p.x, p.y); rotate(p.turn, Offset.Zero); scale(k, k, Offset.Zero) }) {
        drawImage(art.photo, dstOffset = IntOffset(-art.photo.width / 2, -art.photo.height / 2), dstSize = IntSize(art.photo.width, art.photo.height), colorFilter = tint.filter(), filterQuality = FilterQuality.Medium)
    }
    val dark = d.filter.corners * d.strength
    if (dark > 0) drawRect(Brush.radialGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = dark), center = Offset(WIDE / 2, TALL / 2), radius = 1180f), size = all)
    with(art) { d.things.forEach { thing(it) } }
}

fun Tint.filter(): ColorFilter? = if (this === Tint.NONE) null else ColorFilter.colorMatrix(ColorMatrix(m))

/** The finished picture. Takes a moment. */
fun bake(d: Draft, photo: ImageBitmap, fonts: FontFamily.Resolver): ByteArray {
    val out = ImageBitmap(WIDE.toInt(), TALL.toInt())
    // With an art of its own: the one on the screen may be drawing right now.
    val art = Art(photo, fonts)
    CanvasDrawScope().draw(PLAIN_DENSITY, LayoutDirection.Ltr, Canvas(out), Size(WIDE, TALL)) { story(d, art) }
    return ByteArrayOutputStream().also { out.asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 87, it) }.toByteArray()
}

fun Bitmap.picture(): ImageBitmap = asImageBitmap()
