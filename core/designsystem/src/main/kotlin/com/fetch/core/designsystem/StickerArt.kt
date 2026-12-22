package com.fetch.core.designsystem

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Makes a sticker out of a picture: finds its background, draws an outline, packs it small. */
object StickerArt {
    const val MAX_BYTES = 18_000
    const val SIDE = 288

    // Plain arithmetic instead of android.graphics.Color, so this part can be tested without a phone.
    private fun alpha(c: Int) = c ushr 24
    private fun red(c: Int) = c shr 16 and 0xff
    private fun green(c: Int) = c shr 8 and 0xff
    private fun blue(c: Int) = c and 0xff
    private fun rgb(r: Int, g: Int, b: Int) = (0xff shl 24) or (r shl 16) or (g shl 8) or b

    /**
     * Which pixels are background: everything that can be reached from the picture's edge without leaving the
     * edge's own colours. [tolerance] is 0..1. Good for plain backgrounds; the rest is up to the eraser.
     */
    fun background(px: IntArray, w: Int, h: Int, tolerance: Float): BooleanArray {
        val out = BooleanArray(px.size)
        if (w < 2 || h < 2) return out
        val edge = buildList { for (x in 0 until w) { add(x); add((h - 1) * w + x) }; for (y in 1 until h - 1) { add(y * w); add(y * w + w - 1) } }
        // The colours most of the edge is made of. A thing that merely touches the edge isn't one of them.
        // A picture that stands on nothing already has its background gone. What touches its edge is the thing itself.
        val solid = edge.filter { alpha(px[it]) >= 24 }
        val common = (if (solid.size * 2 < edge.size) emptyList() else solid).groupBy { bucket(px[it]) }.values.sortedByDescending { it.size }.filter { it.size * 12 >= edge.size }.take(5).map { l -> average(l, px) }
        val limit = (10 + tolerance.coerceIn(0f, 1f) * 150).let { it * it }
        fun near(c: Int) = alpha(c) < 24 || common.any { distance(it, c) <= limit }
        val queue = IntArray(px.size)
        var head = 0
        var tail = 0
        fun visit(i: Int) { if (!out[i] && near(px[i])) { out[i] = true; queue[tail++] = i } }
        edge.forEach(::visit)
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            if (x > 0) visit(i - 1)
            if (x < w - 1) visit(i + 1)
            if (i >= w) visit(i - w)
            if (i < px.size - w) visit(i + w)
        }
        return out
    }

    private fun bucket(c: Int) = (red(c) shr 5 shl 6) or (green(c) shr 5 shl 3) or (blue(c) shr 5)
    private fun average(at: List<Int>, px: IntArray): Int =
        rgb(at.sumOf { red(px[it]) } / at.size, at.sumOf { green(px[it]) } / at.size, at.sumOf { blue(px[it]) } / at.size)

    private fun distance(a: Int, b: Int): Float {
        val r = (red(a) - red(b)).toFloat()
        val g = (green(a) - green(b)).toFloat()
        val l = (blue(a) - blue(b)).toFloat()
        // The eye tells greens apart best.
        return (2 * r * r + 4 * g * g + 3 * l * l) / 3
    }

    /** [src] without its background. Pixels next to it turn half transparent, so the cut isn't jagged. */
    fun cut(src: Bitmap, original: Bitmap, tolerance: Float): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        // Judged by the untouched picture, so cutting again with another range still knows the background.
        val bg = background(IntArray(w * h).also { original.getPixels(it, 0, w, 0, 0, w, h) }, w, h, tolerance)
        for (i in px.indices) {
            if (bg[i]) { px[i] = 0; continue }
            val x = i % w
            var open = 0
            if (x > 0 && bg[i - 1]) open++
            if (x < w - 1 && bg[i + 1]) open++
            if (i >= w && bg[i - w]) open++
            if (i < px.size - w && bg[i + w]) open++
            if (open > 0) px[i] = (px[i] and 0x00ffffff) or ((alpha(px[i]) * (4 - minOf(open, 3)) / 5) shl 24)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Puts a line around whatever is left of [src]. Leaves the picture's size alone. */
    fun outline(src: Bitmap, color: Int, width: Float): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        if (width > 0) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN) }
            repeat(28) { i ->
                val a = i * 2 * PI / 28
                c.drawBitmap(src, (cos(a) * width).toFloat(), (sin(a) * width).toFloat(), p)
            }
        }
        c.drawBitmap(src, 0f, 0f, null)
        return out
    }

    /** A finished sticker, cropped to what is visible and small enough to travel inside a message. Null if nothing is left. */
    fun pack(src: Bitmap): ByteArray? {
        val box = bounds(src) ?: return null
        val crop = Bitmap.createBitmap(src, box.left, box.top, box.width(), box.height())
        for (side in intArrayOf(SIDE, 232, 176, 128)) {
            val k = minOf(1f, side.toFloat() / maxOf(crop.width, crop.height))
            val scaled = Bitmap.createScaledBitmap(crop, (crop.width * k).toInt().coerceAtLeast(1), (crop.height * k).toInt().coerceAtLeast(1), true)
            for (q in intArrayOf(88, 72, 55)) webp(scaled, q).let { if (it.size <= MAX_BYTES) return it }
        }
        return null
    }

    fun webp(b: Bitmap, quality: Int): ByteArray = ByteArrayOutputStream().also {
        @Suppress("DEPRECATION") b.compress(Bitmap.CompressFormat.WEBP, quality, it)
    }.toByteArray()

    private fun bounds(b: Bitmap): Rect? {
        val w = b.width
        val px = IntArray(w * b.height).also { b.getPixels(it, 0, w, 0, 0, w, b.height) }
        var l = w; var t = b.height; var r = -1; var bottom = -1
        for (i in px.indices) if (alpha(px[i]) > 12) {
            val x = i % w
            val y = i / w
            if (x < l) l = x
            if (x > r) r = x
            if (y < t) t = y
            if (y > bottom) bottom = y
        }
        return if (r < l) null else Rect(l, t, r + 1, bottom + 1)
    }
}
