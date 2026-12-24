@file:Suppress("unused", "UNUSED_PARAMETER", "PropertyName")

package android.graphics

import org.jetbrains.skia.Bitmap as SkBitmap
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorFilter as SkColorFilter
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.PathEffect as SkPathEffect
import org.jetbrains.skia.SamplingMode
import java.io.File
import java.io.InputStream
import java.io.OutputStream

// The handful of Android's drawing classes the shared code uses, drawn by Skia: the same library Android draws with.

object Color {
    const val WHITE = 0xFFFFFFFF.toInt()
    const val BLACK = 0xFF000000.toInt()
    const val TRANSPARENT = 0
    fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b
    fun alpha(c: Int) = c ushr 24
    fun red(c: Int) = (c shr 16) and 255
    fun green(c: Int) = (c shr 8) and 255
    fun blue(c: Int) = c and 255

    fun colorToHSV(c: Int, out: FloatArray) {
        val r = red(c) / 255f; val g = green(c) / 255f; val b = blue(c) / 255f
        val max = maxOf(r, g, b); val d = max - minOf(r, g, b)
        out[0] = when { d == 0f -> 0f; max == r -> ((g - b) / d).mod(6f); max == g -> (b - r) / d + 2; else -> (r - g) / d + 4 } * 60f
        out[1] = if (max == 0f) 0f else d / max
        out[2] = max
    }

    fun HSVToColor(hsv: FloatArray): Int {
        val c = hsv[2] * hsv[1]; val h = hsv[0].mod(360f) / 60f
        val x = c * (1 - kotlin.math.abs(h % 2 - 1)); val m = hsv[2] - c
        val (r, g, b) = when (h.toInt()) { 0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x); 3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x) }
        fun p(v: Float) = ((v + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return argb(255, p(r), p(g), p(b))
    }
}

class Rect(@JvmField var left: Int, @JvmField var top: Int, @JvmField var right: Int, @JvmField var bottom: Int) {
    fun width() = right - left
    fun height() = bottom - top
    internal fun sk() = org.jetbrains.skia.Rect.makeLTRB(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
}

class RectF(@JvmField var left: Float = 0f, @JvmField var top: Float = 0f, @JvmField var right: Float = 0f, @JvmField var bottom: Float = 0f) {
    fun set(l: Float, t: Float, r: Float, b: Float) { left = l; top = t; right = r; bottom = b }
    fun offset(x: Float, y: Float) { left += x; right += x; top += y; bottom += y }
    fun width() = right - left
    fun height() = bottom - top
    internal fun sk() = org.jetbrains.skia.Rect.makeLTRB(left, top, right, bottom)
}

class Matrix {
    internal var sk = Matrix33.IDENTITY
    fun reset() { sk = Matrix33.IDENTITY }
    fun setScale(x: Float, y: Float) { sk = Matrix33.makeScale(x, y) }
    fun setTranslate(x: Float, y: Float) { sk = Matrix33.makeTranslate(x, y) }
    fun postScale(x: Float, y: Float): Boolean { sk = Matrix33.makeScale(x, y).makeConcat(sk); return true }
    fun postRotate(degrees: Float): Boolean { sk = Matrix33.makeRotate(degrees).makeConcat(sk); return true }
    fun postTranslate(x: Float, y: Float): Boolean { sk = Matrix33.makeTranslate(x, y).makeConcat(sk); return true }
    internal fun map(x: Float, y: Float): Pair<Float, Float> { val m = sk.mat; return (m[0] * x + m[1] * y + m[2]) to (m[3] * x + m[4] * y + m[5]) }
}

class Bitmap internal constructor(val sk: SkBitmap) {
    enum class Config { ARGB_8888 }
    enum class CompressFormat(internal val sk: EncodedImageFormat) { JPEG(EncodedImageFormat.JPEG), PNG(EncodedImageFormat.PNG), WEBP(EncodedImageFormat.WEBP) }

    val width: Int get() = sk.width
    val height: Int get() = sk.height
    val config = Config.ARGB_8888

    fun copy(config: Config, mutable: Boolean): Bitmap = createBitmap(width, height, config).also { Canvas(it).sk.writePixels(sk, 0, 0) }

    fun getPixels(out: IntArray, offset: Int, stride: Int, x: Int, y: Int, w: Int, h: Int) {
        val raw = sk.readPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL), w * 4, x, y) ?: return
        val from = java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        for (row in 0 until h) { from.position(row * w); from.get(out, offset + row * stride, w) }
    }

    fun getPixel(x: Int, y: Int): Int = IntArray(1).also { getPixels(it, 0, 1, x, y, 1, 1) }[0]
    fun eraseColor(color: Int) { sk.erase(color); sk.notifyPixelsChanged() }

    fun sameAs(other: Bitmap): Boolean = width == other.width && height == other.height && sk.readPixels().contentEquals(other.sk.readPixels())

    fun compress(format: CompressFormat, quality: Int, to: OutputStream): Boolean {
        val source = if (format != CompressFormat.JPEG) this else createBitmap(width, height, config).also { it.eraseColor(Color.BLACK); Canvas(it).drawBitmap(this, 0f, 0f, null) }
        val data = Image.makeFromBitmap(source.sk).use { it.encodeToData(format.sk, quality) } ?: return false
        to.write(data.bytes)
        return true
    }

    fun recycle() = Unit

    companion object {
        fun createBitmap(w: Int, h: Int, config: Config): Bitmap {
            val b = SkBitmap()
            check(b.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))) { "Too large a picture" }
            b.erase(0)
            return Bitmap(b)
        }

        fun createBitmap(pixels: IntArray, w: Int, h: Int, config: Config): Bitmap {
            val raw = java.nio.ByteBuffer.allocate(w * h * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until w * h) {
                val c = pixels[i]; val a = c ushr 24
                raw.putInt(if (a == 255) c else (a shl 24) or (((c shr 16 and 255) * a + 127) / 255 shl 16) or (((c shr 8 and 255) * a + 127) / 255 shl 8) or ((c and 255) * a + 127) / 255)
            }
            val b = SkBitmap()
            b.installPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL), raw.array(), w * 4)
            return Bitmap(b)
        }

        fun createBitmap(src: Bitmap, x: Int, y: Int, w: Int, h: Int): Bitmap = createBitmap(w, h, Config.ARGB_8888).also { Canvas(it).drawBitmap(src, -x.toFloat(), -y.toFloat(), null) }

        fun createBitmap(src: Bitmap, x: Int, y: Int, w: Int, h: Int, m: Matrix, smooth: Boolean): Bitmap {
            val corners = listOf(m.map(0f, 0f), m.map(w.toFloat(), 0f), m.map(0f, h.toFloat()), m.map(w.toFloat(), h.toFloat()))
            val left = corners.minOf { it.first }; val top = corners.minOf { it.second }
            val out = createBitmap(Math.round(corners.maxOf { it.first } - left).coerceAtLeast(1), Math.round(corners.maxOf { it.second } - top).coerceAtLeast(1), Config.ARGB_8888)
            val c = Canvas(out).sk
            c.translate(-left, -top)
            c.concat(m.sk)
            c.clipRect(org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()))
            Image.makeFromBitmap(src.sk).use { c.drawImageRect(it, org.jetbrains.skia.Rect.makeXYWH(0f, 0f, src.width.toFloat(), src.height.toFloat()), org.jetbrains.skia.Rect.makeXYWH(-x.toFloat(), -y.toFloat(), src.width.toFloat(), src.height.toFloat()), if (smooth) SMOOTH else SamplingMode.DEFAULT, null, true) }
            return out
        }

        fun createScaledBitmap(src: Bitmap, w: Int, h: Int, smooth: Boolean): Bitmap = createBitmap(w, h, Config.ARGB_8888).also { out ->
            Image.makeFromBitmap(src.sk).use { Canvas(out).sk.drawImageRect(it, org.jetbrains.skia.Rect.makeWH(src.width.toFloat(), src.height.toFloat()), org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), if (smooth) SMOOTH else SamplingMode.DEFAULT, null, true) }
        }
    }
}

internal val SMOOTH: SamplingMode = org.jetbrains.skia.FilterMipmap(org.jetbrains.skia.FilterMode.LINEAR, org.jetbrains.skia.MipmapMode.LINEAR)

object BitmapFactory {
    class Options {
        @JvmField var inJustDecodeBounds = false
        @JvmField var inSampleSize = 1
        @JvmField var outWidth = -1
        @JvmField var outHeight = -1
    }

    fun decodeFile(path: String, o: Options? = null): Bitmap? = runCatching { File(path).readBytes() }.getOrNull()?.let { decodeByteArray(it, 0, it.size, o) }
    fun decodeStream(s: InputStream, pad: Rect?, o: Options?): Bitmap? = s.readBytes().let { decodeByteArray(it, 0, it.size, o) }

    fun decodeByteArray(bytes: ByteArray, offset: Int, length: Int, o: Options? = null): Bitmap? = runCatching {
        Data.makeFromBytes(bytes, offset, length).use { data ->
            Codec.makeFromData(data).use { codec ->
                o?.outWidth = codec.width
                o?.outHeight = codec.height
                if (o?.inJustDecodeBounds == true) return null
                val whole = SkBitmap()
                if (!whole.allocPixels(ImageInfo(codec.width, codec.height, ColorType.BGRA_8888, ColorAlphaType.PREMUL))) return null
                codec.readPixels(whole)
                val s = (o?.inSampleSize ?: 1).coerceAtLeast(1)
                val b = Bitmap(whole)
                if (s == 1) b else Bitmap.createScaledBitmap(b, (b.width / s).coerceAtLeast(1), (b.height / s).coerceAtLeast(1), true)
            }
        }
    }.getOrNull()
}

/** Moving GIFs, one frame at a time. */
class Movie private constructor(private val codec: Codec) {
    private val lengths = codec.framesInfo.map { it.duration.let { d -> if (d <= 0) 100 else d } }
    private val frame = SkBitmap().apply { allocPixels(ImageInfo(codec.width, codec.height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)) }
    private var at = 0
    fun width() = codec.width
    fun height() = codec.height
    fun duration() = if (lengths.size < 2) 0 else lengths.sum()

    fun setTime(ms: Int): Boolean {
        var left = ms; var i = 0
        while (i < lengths.size - 1 && left >= lengths[i]) { left -= lengths[i]; i++ }
        at = i
        return true
    }

    fun draw(c: Canvas, x: Float, y: Float) {
        codec.readPixels(frame, at)
        frame.notifyPixelsChanged()
        Image.makeFromBitmap(frame).use { c.sk.drawImage(it, x, y) }
    }

    companion object {
        fun decodeByteArray(bytes: ByteArray, offset: Int, length: Int): Movie? = runCatching { Movie(Codec.makeFromData(Data.makeFromBytes(bytes, offset, length))) }.getOrNull()
    }
}

class Typeface internal constructor(val sk: org.jetbrains.skia.Typeface?) {
    companion object {
        const val NORMAL = 0
        val MONOSPACE by lazy { Typeface(FontMgr.default.matchFamilyStyle("Consolas", FontStyle.NORMAL)) }
        fun create(name: String, style: Int) = Typeface(FontMgr.default.matchFamilyStyle("Segoe UI", if ("medium" in name) FontStyle(500, 5, org.jetbrains.skia.FontSlant.UPRIGHT) else FontStyle.NORMAL))
        fun of(bytes: ByteArray) = Typeface(FontMgr.default.makeFromData(Data.makeFromBytes(bytes)))
        fun resource(path: String) = of(checkNotNull(Typeface::class.java.classLoader.getResourceAsStream(path)) { "No $path" }.use { it.readBytes() })
    }
}

abstract class Shader {
    enum class TileMode(internal val sk: FilterTileMode) { CLAMP(FilterTileMode.CLAMP), REPEAT(FilterTileMode.REPEAT) }
    private var matrix: Matrix33? = null
    private var made: org.jetbrains.skia.Shader? = null
    fun setLocalMatrix(m: Matrix) { matrix = m.sk; made = null }
    protected abstract fun make(m: Matrix33?): org.jetbrains.skia.Shader
    internal val sk get() = made ?: make(matrix).also { made = it }
}

class BitmapShader(private val b: Bitmap, private val x: TileMode, private val y: TileMode) : Shader() {
    override fun make(m: Matrix33?) = Image.makeFromBitmap(b.sk).makeShader(x.sk, y.sk, SamplingMode.LINEAR, m)
}

class LinearGradient(private val x0: Float, private val y0: Float, private val x1: Float, private val y1: Float, private val c0: Int, private val c1: Int, tile: TileMode) : Shader() {
    override fun make(m: Matrix33?) = org.jetbrains.skia.Shader.makeLinearGradient(x0, y0, x1, y1, intArrayOf(c0, c1))
}

object PorterDuff { enum class Mode(internal val sk: BlendMode) { CLEAR(BlendMode.CLEAR), SRC_IN(BlendMode.SRC_IN), MULTIPLY(BlendMode.MODULATE) } }
class PorterDuffXfermode(internal val mode: PorterDuff.Mode)
class PorterDuffColorFilter(internal val color: Int, internal val mode: PorterDuff.Mode)
class DashPathEffect(internal val on: FloatArray, internal val phase: Float)

class Path {
    internal val sk = org.jetbrains.skia.Path()
    fun moveTo(x: Float, y: Float) { sk.moveTo(x, y) }
    fun lineTo(x: Float, y: Float) { sk.lineTo(x, y) }
}

class Paint(flags: Int = 0) {
    enum class Style(internal val sk: PaintMode) { FILL(PaintMode.FILL), STROKE(PaintMode.STROKE) }
    enum class Cap(internal val sk: PaintStrokeCap) { ROUND(PaintStrokeCap.ROUND) }
    enum class Join(internal val sk: PaintStrokeJoin) { ROUND(PaintStrokeJoin.ROUND) }
    enum class Align { LEFT, CENTER, RIGHT }

    internal val sk = org.jetbrains.skia.Paint().apply { isAntiAlias = flags and ANTI_ALIAS_FLAG != 0 }
    private var font: Font? = null
    var isFilterBitmap = flags and FILTER_BITMAP_FLAG != 0
    var typeface: Typeface? = null
        set(v) { field = v; font = null }
    var textSize = 12f
        set(v) { field = v; font = null }
    var letterSpacing = 0f
    var textAlign = Align.LEFT
    var color: Int get() = sk.color; set(v) { sk.color = v }
    var alpha: Int get() = sk.alpha; set(v) { sk.alpha = v.coerceIn(0, 255) }
    var style = Style.FILL
        set(v) { field = v; sk.mode = v.sk }
    var strokeWidth: Float get() = sk.strokeWidth; set(v) { sk.strokeWidth = v }
    var strokeCap = Cap.ROUND
        set(v) { field = v; sk.strokeCap = v.sk }
    var strokeJoin = Join.ROUND
        set(v) { field = v; sk.strokeJoin = v.sk }
    var shader: Shader? = null
    var xfermode: PorterDuffXfermode? = null
        set(v) { field = v; sk.blendMode = v?.mode?.sk ?: BlendMode.SRC_OVER }
    var colorFilter: PorterDuffColorFilter? = null
        set(v) { field = v; sk.colorFilter = v?.let { SkColorFilter.makeBlend(it.color, it.mode.sk) } }
    var pathEffect: DashPathEffect? = null
        set(v) { field = v; sk.pathEffect = v?.let { SkPathEffect.makeDash(it.on, it.phase) } }

    internal fun ready() = sk.also { it.shader = shader?.sk }
    internal fun font() = font ?: Font(typeface?.sk ?: Typeface.create("", 0).sk, textSize).apply { isSubpixel = true }.also { font = it }
    fun measureText(s: String): Float = font().measureTextWidth(s) + s.length * letterSpacing * textSize

    companion object {
        const val ANTI_ALIAS_FLAG = 1
        const val FILTER_BITMAP_FLAG = 2
    }
}

class Canvas(internal val sk: org.jetbrains.skia.Canvas) {
    constructor(b: Bitmap) : this(org.jetbrains.skia.Canvas(b.sk))

    private inline fun image(b: Bitmap, block: (Image) -> Unit) = Image.makeFromBitmap(b.sk).use(block)
    private fun sampling(p: Paint?) = if (p?.isFilterBitmap == true) SMOOTH else SamplingMode.DEFAULT

    fun save() = sk.save()
    fun restore() { sk.restore() }
    fun translate(x: Float, y: Float) { sk.translate(x, y) }
    fun clipRect(l: Float, t: Float, r: Float, b: Float): Boolean { sk.clipRect(org.jetbrains.skia.Rect.makeLTRB(l, t, r, b)); return true }
    fun drawColor(c: Int) { sk.drawPaint(org.jetbrains.skia.Paint().apply { color = c }) }
    fun drawRect(l: Float, t: Float, r: Float, b: Float, p: Paint) { if (r > l && b > t) sk.drawRect(org.jetbrains.skia.Rect.makeLTRB(l, t, r, b), p.ready()) }
    fun drawLine(x0: Float, y0: Float, x1: Float, y1: Float, p: Paint) { sk.drawLine(x0, y0, x1, y1, p.ready()) }
    fun drawCircle(x: Float, y: Float, r: Float, p: Paint) { sk.drawCircle(x, y, r, p.ready()) }
    fun drawPath(path: Path, p: Paint) { sk.drawPath(path.sk, p.ready()) }
    fun drawBitmap(b: Bitmap, x: Float, y: Float, p: Paint?) = image(b) { sk.drawImage(it, x, y, p?.ready()) }
    fun drawBitmap(b: Bitmap, from: Rect?, to: Rect, p: Paint?) = drawBitmap(b, from, RectF(to.left.toFloat(), to.top.toFloat(), to.right.toFloat(), to.bottom.toFloat()), p)
    fun drawBitmap(b: Bitmap, from: Rect?, to: RectF, p: Paint?) = image(b) {
        sk.drawImageRect(it, from?.sk() ?: org.jetbrains.skia.Rect.makeWH(b.width.toFloat(), b.height.toFloat()), to.sk(), sampling(p), p?.ready(), true)
    }

    fun drawText(s: String, x: Float, y: Float, p: Paint) {
        var at = when (p.textAlign) { Paint.Align.LEFT -> x; Paint.Align.CENTER -> x - p.measureText(s) / 2; Paint.Align.RIGHT -> x - p.measureText(s) }
        val font = p.font()
        if (p.letterSpacing == 0f) { sk.drawString(s, at, y, font, p.ready()); return }
        for (ch in s) { val one = ch.toString(); sk.drawString(one, at, y, font, p.ready()); at += font.measureTextWidth(one) + p.letterSpacing * p.textSize }
    }
}
