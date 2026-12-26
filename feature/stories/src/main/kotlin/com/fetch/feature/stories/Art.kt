package com.fetch.feature.stories

import android.graphics.Bitmap
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.fetch.core.designsystem.Bookish
import com.fetch.core.designsystem.Geist
import com.fetch.core.designsystem.GeistExtremes
import com.fetch.core.designsystem.GeistMono
import com.fetch.core.designsystem.Handwritten
import com.fetch.core.designsystem.Narrow
import com.fetch.core.protocol.SongW
import com.fetch.core.data.FilmPost
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Pixels are pixels here, whatever the screen: a story looks the same on the canvas and in the finished picture. */
internal val PLAIN_DENSITY = Density(1f, 1f)

private const val EMOJI = 230f
private const val STICKER = 420f
private const val PICTURE = 640f
internal const val PAD_X = 34f
internal const val PAD_Y = 14f
/** How much of the width words may take before they go on below. */
internal const val LINE = 0.86f

fun Hand.style(size: Float = Words.BIG): TextStyle {
    val s = size.sp
    return when (this) {
        Hand.PLAIN -> TextStyle(fontFamily = Geist, fontWeight = FontWeight(600), fontSize = s, lineHeight = 1.18.em, letterSpacing = (-0.02).em)
        Hand.HEAVY -> TextStyle(fontFamily = GeistExtremes, fontWeight = FontWeight(900), fontSize = s * 1.1f, lineHeight = 1.04.em, letterSpacing = (-0.035).em)
        Hand.AIR -> TextStyle(fontFamily = GeistExtremes, fontWeight = FontWeight(200), fontSize = s * 0.86f, lineHeight = 1.3.em, letterSpacing = 0.18.em)
        Hand.POSTER -> TextStyle(fontFamily = Narrow, fontWeight = FontWeight.Bold, fontSize = s * 1.25f, lineHeight = 1.04.em, letterSpacing = (-0.01).em)
        Hand.MONO -> TextStyle(fontFamily = GeistMono, fontWeight = FontWeight(500), fontSize = s * 0.8f, lineHeight = 1.3.em)
        Hand.BOOK -> TextStyle(fontFamily = Bookish, fontWeight = FontWeight.Normal, fontSize = s, lineHeight = 1.22.em)
        Hand.QUOTE -> TextStyle(fontFamily = Bookish, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Normal, fontSize = s, lineHeight = 1.22.em)
        Hand.SCRIPT -> TextStyle(fontFamily = Handwritten, fontWeight = FontWeight.Normal, fontSize = s * 1.05f, lineHeight = 1.3.em)
    }
}

internal fun Edge.align() = when (this) { Edge.LEFT -> TextAlign.Left; Edge.MIDDLE -> TextAlign.Center; Edge.RIGHT -> TextAlign.Right }
/** Black or white, whichever can be read on it. */
internal fun Color.against() = if (luminance() > 0.42f) Color(0xFF0A0A0B) else Color.White

/** The colour of the letters themselves. What lies behind them may have taken the one that was chosen. */
internal val Words.letters: Color get() = Color(colour).let { if (back == Back.FULL) it.against() else it }

/** One shape that follows the lines, so that see-through colours don't double where lines meet. [k]: how large one pixel of the story is. */
internal fun behind(t: TextLayoutResult, k: Float = 1f): Path {
    var all = Path()
    for (i in 0 until t.lineCount) {
        val l = t.getLineLeft(i); val r = t.getLineRight(i)
        if (r - l < k) continue
        val one = Path().apply { addRoundRect(RoundRect(l, t.getLineTop(i), r + 2 * PAD_X * k, t.getLineBottom(i) + 2 * PAD_Y * k, CornerRadius(26f * k))) }
        all = Path().apply { op(all, one, PathOperation.Union) }
    }
    return all
}

/** [w] laid out as [t]. While they are being written and afterwards this is the same. */
internal fun DrawScope.words(w: Words, t: TextLayoutResult, behind: Path, k: Float = 1f) {
    val ink = w.letters; val at = Offset(PAD_X * k, PAD_Y * k)
    when (w.back) { Back.NONE -> Unit; Back.FULL -> drawPath(behind, Color(w.colour)); Back.GLASS -> drawPath(behind, Color.Black.copy(alpha = 0.5f)) }
    when (w.shine) {
        Shine.PLAIN -> drawText(t, ink, at, shadow = if (w.back != Back.NONE) Shadow.None else Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 2f * k), 14f * k))
        Shine.GLOW -> {
            val core = if (ink.luminance() < 0.1f) ink else lerp(ink, Color.White, 0.72f)
            for (blur in floatArrayOf(60f, 34f, 14f)) drawText(t, core, at, shadow = Shadow(ink, Offset.Zero, blur * k))
        }
        Shine.OUTLINE -> {
            drawText(t, ink.against(), at, shadow = Shadow.None, drawStyle = Stroke(w.big * 0.17f * k, join = StrokeJoin.Round))
            drawText(t, ink, at, shadow = Shadow.None)
        }
    }
}

/** What drawing a story needs again and again: the photo, the colours around it and every piece of text laid out. */
class Art(val photo: ImageBitmap, private val fonts: FontFamily.Resolver) {
    private val measurer = TextMeasurer(fonts, PLAIN_DENSITY, LayoutDirection.Ltr, 0)
    /** The photo's own colours above and below, darkened, for where it doesn't reach. */
    val ground: Pair<Int, Int> = averages(photo.asAndroidBitmap())
    /** How much the photo has to grow to be seen whole. */
    val whole: Float = min(WIDE / photo.width, TALL / photo.height)
    /** The photo so blurred that only its light is left. */
    val haze: ImageBitmap by lazy { haze(photo.asAndroidBitmap()) }
    private val today = LocalDate.now().format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH))

    /** How large it has to be to leave nothing free. */
    val filling = max(WIDE / photo.width, TALL / photo.height) / whole
    /** Tall photos fill everything, wide ones are seen whole. */
    fun start(): Place = Place(size = if (filling < 1.45f) filling else 1f)

    /** Smaller, if there is nothing to see around the photo as it lies now. */
    fun shrunk(p: Place): Place = if (p.size >= min(1f, filling) - 0.001f) Place(size = 0.8f) else p

    class Laid(val text: TextLayoutResult, val behind: Path, val size: Size)

    private val laid = object : LinkedHashMap<Any, Laid>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Any, Laid>) = size > 96
    }

    // Moving something doesn't change how its words lie.
    fun lay(w: Words): Laid = laid.getOrPut(listOf(w.text, w.hand, w.edge, w.big)) {
        val t = measurer.measure(w.text, w.hand.style(w.big).copy(textAlign = w.edge.align()), constraints = Constraints(maxWidth = (WIDE * LINE).toInt()))
        Laid(t, behind(t), Size(t.size.width + 2 * PAD_X, t.size.height + 2 * PAD_Y))
    }

    /** One line of something that isn't written by hand, cut off after [most]. */
    internal fun line(text: String, style: TextStyle, most: Float = 4_000f): TextLayoutResult = laid.getOrPut(Triple(text, style, most)) {
        val t = measurer.measure(text, style, overflow = TextOverflow.Ellipsis, maxLines = 1, softWrap = false, constraints = Constraints(maxWidth = most.toInt())); Laid(t, Path(), Size.Zero)
    }.text

    private fun lay(e: Emoji): TextLayoutResult = line(e.text, TextStyle(fontSize = EMOJI.sp))

    fun size(t: Thing): Size = when (t) {
        is Words -> lay(t).size
        is Emoji -> lay(t).size.let { Size(it.width.toFloat(), it.height.toFloat()) }
        is Stuck -> ((if (t.cut == null) STICKER else PICTURE) / max(t.image.width, t.image.height)).let { k ->
            val s = Size(t.image.width * k, t.image.height * k)
            when (t.cut) { Cut.CIRCLE, Cut.HEART -> Size(PICTURE * 0.8f, PICTURE * 0.8f); Cut.PRINT -> Size(s.width + 2 * BORDER, s.height + BORDER * 4.4f); else -> s }
        }
        is Tag -> tagSize(t)
        is Disc -> cardSize(t.song)
    }

    /** Whether a finger at [p] is on it. Small things are easier to hit than they look. */
    fun holds(t: Thing, p: Offset): Boolean {
        val s = size(t); val a = Math.toRadians(-t.place.turn.toDouble())
        val dx = p.x - t.place.x; val dy = p.y - t.place.y
        val x = dx * cos(a) - dy * sin(a); val y = dx * sin(a) + dy * cos(a)
        return abs(x) <= max(s.width * t.place.size / 2, TOUCH) && abs(y) <= max(s.height * t.place.size / 2, TOUCH)
    }

    /** What friends' devices move while the sound plays. Whatever lies on top of the song would be painted over, so then it stands still. */
    fun moving(d: Draft): SongW? {
        val song = d.song ?: return null
        val i = d.things.indexOfFirst { it is Disc }
        if (i < 0) return SongW(SongW.HIDDEN)
        val m = moving(d.things[i] as Disc)
        val spot = around(m.x, m.y, m.wide, m.tall, m.turn)
        val free = d.things.drop(i + 1).none { t -> size(t).let { around(t.place.x, t.place.y, it.width * t.place.size, it.height * t.place.size, t.place.turn) }.overlaps(spot) }
        // Turned around, a circle that isn't all there would bring in what isn't there.
        val there = m.kind != SongW.SPIN || spot.left >= 0 && spot.top >= 0 && spot.right <= WIDE && spot.bottom <= TALL
        return if (free && there && song.face != Face.HIDDEN) m else SongW(SongW.STILL)
    }

    private fun around(x: Float, y: Float, w: Float, h: Float, turn: Float): Rect {
        val a = Math.toRadians(turn.toDouble()); val c = abs(cos(a)).toFloat(); val s = abs(sin(a)).toFloat()
        val hw = (w * c + h * s) / 2; val hh = (w * s + h * c) / 2
        return Rect(x - hw, y - hh, x + hw, y + hh)
    }

    /** [ms]: for how long the sound has been playing, and [part] how much of it is over. */
    internal fun DrawScope.thing(t: Thing, ms: Long, part: Float) = withTransform({ translate(t.place.x, t.place.y); rotate(t.place.turn, Offset.Zero); scale(t.place.size, t.place.size, Offset.Zero) }) {
        when (t) {
            is Words -> lay(t).let { l -> withTransform({ translate(-l.size.width / 2, -l.size.height / 2) }) { words(t, l.text, l.behind) } }
            is Emoji -> lay(t).let { drawText(it, topLeft = Offset(-it.size.width / 2f, -it.size.height / 2f)) }
            is Stuck -> stuck(t)
            is Tag -> tag(t, this@Art)
            is Disc -> card(t.song, this@Art, ms, part)
        }
    }

    private fun DrawScope.stuck(t: Stuck) {
        val s = size(t); val box = Rect(-s.width / 2, -s.height / 2, s.width / 2, s.height / 2)
        when (t.cut) {
            null, Cut.WHOLE -> fitted(t.image, box)
            Cut.PRINT -> {
                shade(box, 10f); drawRoundRect(PAPER, box.topLeft, box.size, CornerRadius(10f))
                fitted(t.image, Rect(box.left + BORDER, box.top + BORDER, box.right - BORDER, box.bottom - BORDER * 3.4f))
            }
            else -> { shade(box, if (t.cut == Cut.ROUND) 36f else box.width / 2); clipPath(outline(t.cut, box)) { fitted(t.image, box) } }
        }
    }

    internal fun DrawScope.print(border: Float, box: Rect) {
        val card = Rect(box.left - border, box.top - border, box.right + border, box.bottom + border * 4.2f)
        shade(card, border * 0.3f); drawRoundRect(PAPER, card.topLeft, card.size, CornerRadius(border * 0.25f))
        val t = line(today, Hand.SCRIPT.style(60f)); val k = border * 1.7f / t.size.height
        withTransform({ translate(0f, box.bottom + border * 2.1f); scale(k, k, Offset.Zero) }) { drawText(t, Color(0xFF2A2A30), Offset(-t.size.width / 2f, -t.size.height / 2f), shadow = Shadow.None) }
    }

    private companion object {
        const val TOUCH = 70f
        const val BORDER = 26f
        val PAPER = Color(0xFFF8F6F1)

        fun outline(cut: Cut, r: Rect) = Path().apply {
            when (cut) {
                Cut.CIRCLE -> addOval(r)
                Cut.HEART -> {
                    fun x(v: Float) = r.left + v * r.width
                    fun y(v: Float) = r.top + v * r.height
                    moveTo(x(0.5f), y(0.97f)); cubicTo(x(0.12f), y(0.68f), x(0f), y(0.5f), x(0f), y(0.3f)); cubicTo(x(0f), y(0.02f), x(0.36f), y(-0.05f), x(0.5f), y(0.2f))
                    cubicTo(x(0.64f), y(-0.05f), x(1f), y(0.02f), x(1f), y(0.3f)); cubicTo(x(1f), y(0.5f), x(0.88f), y(0.68f), x(0.5f), y(0.97f)); close()
                }
                else -> addRoundRect(RoundRect(r, CornerRadius(36f)))
            }
        }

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

        fun haze(b: Bitmap): ImageBitmap {
            val w = 90; val h = 160
            // The part of it that fills a story, small.
            val wide = min(b.width.toFloat(), b.height * WIDE / TALL).toInt().coerceAtLeast(1); val tall = min(b.height.toFloat(), b.width * TALL / WIDE).toInt().coerceAtLeast(1)
            val s = Bitmap.createScaledBitmap(Bitmap.createBitmap(b, (b.width - wide) / 2, (b.height - tall) / 2, wide, tall), w, h, true)
            var px = IntArray(w * h).also { s.getPixels(it, 0, w, 0, 0, w, h) }
            repeat(3) { px = smear(smear(px, w, h, 7), h, w, 7) }
            return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
        }

        /** Every pixel becomes the middle of its row around it. Rows come out as columns, so twice does both ways. */
        fun smear(px: IntArray, w: Int, h: Int, r: Int): IntArray {
            val out = IntArray(px.size)
            for (y in 0 until h) for (x in 0 until w) {
                var red = 0; var green = 0; var blue = 0
                for (d in -r..r) { val c = px[y * w + (x + d).coerceIn(0, w - 1)]; red += c shr 16 and 255; green += c shr 8 and 255; blue += c and 255 }
                val n = 2 * r + 1
                out[x * h + y] = (0xFF shl 24) or (red / n shl 16) or (green / n shl 8) or blue / n
            }
            return out
        }
    }
}

/** [image] fills [box], cut where it is too long. */
internal fun DrawScope.fitted(image: ImageBitmap, box: Rect) {
    val k = max(box.width / image.width, box.height / image.height)
    val w = (box.width / k).toInt().coerceIn(1, image.width); val h = (box.height / k).toInt().coerceIn(1, image.height)
    drawImage(image, IntOffset((image.width - w) / 2, (image.height - h) / 2), IntSize(w, h), IntOffset(box.left.toInt(), box.top.toInt()), IntSize(box.width.toInt(), box.height.toInt()), filterQuality = FilterQuality.Medium)
}

/** A soft shadow, in a few steps: blurring for real isn't there on every device. */
internal fun DrawScope.shade(box: Rect, corner: Float) = repeat(5) { val i = 5 - it; val d = i * min(box.width, box.height) * 0.008f; drawRoundRect(Color.Black.copy(alpha = 0.05f), Offset(box.left - d, box.top - d * 0.4f), Size(box.width + 2 * d, box.height + 2.2f * d), CornerRadius(corner + d)) }

/**
 * Draws all of [d], whatever the size of what it is drawn on. The preview and the finished picture both come from here.
 * With a [hole] where the photo is, a film below can be seen through it.
 */
fun DrawScope.story(d: Draft, art: Art, ms: Long = 0, part: Float = 0f, hole: Boolean = false) = withTransform({ scale(size.width / WIDE, size.width / WIDE, Offset.Zero) }) {
    val all = Size(WIDE, TALL)
    val tint = d.tint
    when (d.ground.kind) {
        Ground.Kind.PHOTO -> drawRect(Brush.verticalGradient(listOf(Color(tint.of(art.ground.first)), Color(tint.of(art.ground.second))), 0f, TALL), size = all)
        Ground.Kind.BLUR -> { drawImage(art.haze, dstSize = IntSize(WIDE.toInt(), TALL.toInt()), colorFilter = tint.filter(), filterQuality = FilterQuality.High); drawRect(Color.Black.copy(alpha = 0.18f), size = all) }
        Ground.Kind.COLOUR -> drawRect(Brush.linearGradient(listOf(Color(d.ground.from), Color(d.ground.to)), Offset.Zero, Offset(WIDE, TALL)), size = all)
    }
    val p = d.photo; val k = art.whole * p.size
    withTransform({ translate(p.x, p.y); rotate(p.turn, Offset.Zero); scale(k, k, Offset.Zero) }) {
        val w = art.photo.width.toFloat(); val h = art.photo.height.toFloat(); val box = Rect(-w / 2, -h / 2, w / 2, h / 2)
        fun photo() = if (hole) drawRect(Color.Black, box.topLeft, box.size, blendMode = BlendMode.Clear) else drawImage(art.photo, dstOffset = IntOffset(-art.photo.width / 2, -art.photo.height / 2), dstSize = IntSize(art.photo.width, art.photo.height), colorFilter = tint.filter(), filterQuality = FilterQuality.Medium)
        when (d.frame) {
            Frame.NONE -> photo()
            Frame.ROUND -> clipPath(Path().apply { addRoundRect(RoundRect(box, CornerRadius(min(w, h) * 0.07f))) }) { photo() }
            Frame.PRINT -> { with(art) { print(min(w, h) * 0.05f, box) }; photo() }
        }
    }
    val dark = d.filter.corners * d.strength
    if (dark > 0) drawRect(Brush.radialGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = dark), center = Offset(WIDE / 2, TALL / 2), radius = 1180f), size = all)
    drawing(d.ink)
    with(art) { d.things.forEach { thing(it, ms, part) } }
}

fun Tint.filter(): ColorFilter? = if (this === Tint.NONE) null else ColorFilter.colorMatrix(ColorMatrix(m))

/** The whole of [d] as a picture that is [wide] pixels wide. */
internal fun render(d: Draft, art: Art, wide: Int, hole: Boolean = false): ImageBitmap {
    val out = ImageBitmap(wide, (wide * TALL / WIDE).toInt())
    CanvasDrawScope().draw(PLAIN_DENSITY, LayoutDirection.Ltr, Canvas(out), Size(out.width.toFloat(), out.height.toFloat())) { story(d, art, hole = hole) }
    return out
}

/** The finished picture. Takes a moment. */
fun bake(d: Draft, photo: ImageBitmap, fonts: FontFamily.Resolver): ByteArray =
    // With an art of its own: the one on the screen may be drawing right now.
    ByteArrayOutputStream().also { render(d, Art(photo, fonts), WIDE.toInt()).asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()

/** What lies on top of a film: all of [d] but the film itself. */
fun bakeOver(d: Draft, still: ImageBitmap, fonts: FontFamily.Resolver): ByteArray = ByteArrayOutputStream().also {
    @Suppress("DEPRECATION") render(d, Art(still, fonts), WIDE.toInt(), hole = true).asAndroidBitmap().compress(Bitmap.CompressFormat.WEBP, 90, it)
}.toByteArray()

/** Where the film lies. A little larger than its hole, so that nothing shines through between them. */
fun Art.spot(d: Draft): FilmPost.Spot {
    val k = whole * d.photo.size
    return FilmPost.Spot(d.photo.x, d.photo.y, photo.width * k + 2, photo.height * k + 2, d.photo.turn, d.tint.takeIf { it !== Tint.NONE }?.m?.toList())
}

fun Bitmap.picture(): ImageBitmap = asImageBitmap()
