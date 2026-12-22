package com.fetch.core.designsystem

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import java.io.ByteArrayOutputStream

/**
 * A moving picture small enough to travel with a profile: up to [MAX_FRAMES] square frames on one
 * WebP sheet behind a short header. Old phones can draw it and it can't hide anything but pixels.
 */
class Motion private constructor(val sheet: Bitmap, val frames: Int, val columns: Int, val delayMs: Int, val bounce: Boolean) {
    val side: Int get() = sheet.width / columns

    /** Which frame to show [ms] after the start. */
    fun frameAt(ms: Long): Int = frameAt(ms, frames, delayMs, bounce)

    companion object {
        const val MAX_FRAMES = 16
        const val MAX_BYTES = 18_000
        private const val MAGIC = 0x4D
        private const val HEADER = 6

        internal fun frameAt(ms: Long, frames: Int, delayMs: Int, bounce: Boolean): Int {
            val i = ms / delayMs
            if (!bounce) return (i % frames).toInt()
            val round = 2L * (frames - 1)
            val p = i % round
            return (if (p < frames) p else round - p).toInt()
        }

        fun decode(data: ByteArray): Motion? = runCatching {
            if (data.size <= HEADER || data[0].toInt() != MAGIC) return null
            val frames = data[1].toInt() and 0xff
            val columns = data[2].toInt() and 0xff
            val delay = ((data[3].toInt() and 0xff) shl 8) or (data[4].toInt() and 0xff)
            if (frames !in 2..MAX_FRAMES || columns !in 1..frames || delay !in 30..2_000) return null
            // It comes from somebody else: look at the size before spending memory on it.
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, HEADER, data.size - HEADER, size)
            val side = size.outWidth / columns
            val rows = (frames + columns - 1) / columns
            if (size.outWidth !in 16..1024 || size.outHeight !in 16..1024 || side * rows > size.outHeight) return null
            val sheet = BitmapFactory.decodeByteArray(data, HEADER, data.size - HEADER) ?: return null
            Motion(sheet, frames, columns, delay, data[5].toInt() == 1)
        }.getOrNull()

        /** For stickers, which bring their first frame along as well. */
        const val MAX_STICKER_BYTES = 14_000

        /** Turns a GIF into a sheet, or null if it isn't one or doesn't move. A [sticker] is shown whole and keeps its holes. */
        @Suppress("DEPRECATION")
        fun fromGif(bytes: ByteArray, sticker: Boolean = false): ByteArray? = runCatching {
            // Movie is old, but the only way to jump to a moment of a GIF on every Android we run on.
            val movie = android.graphics.Movie.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val length = movie.duration()
            if (length < 60 || movie.width() <= 0 || movie.height() <= 0) return null
            for ((side, count) in listOf(96 to 16, 96 to 12, 80 to 12, 64 to 12, 64 to 8)) {
                val delay = (length / count).coerceIn(50, 125)
                val sheet = draw(movie, side, count, delay, sticker) ?: return null
                for (quality in intArrayOf(75, 55, 35)) {
                    val out = ByteArrayOutputStream()
                    // Longer than what fits: play it back and forth, so there is no jump at the end.
                    val bounce = length > delay * count * 3 / 2
                    out.write(byteArrayOf(MAGIC.toByte(), count.toByte(), 4, (delay shr 8).toByte(), delay.toByte(), if (bounce) 1 else 0))
                    sheet.compress(Bitmap.CompressFormat.WEBP, quality, out)
                    if (out.size() <= (if (sticker) MAX_STICKER_BYTES else MAX_BYTES)) return out.toByteArray()
                }
            }
            null
        }.getOrNull()

        /** The first frame of a moving sticker, small enough to ride next to its sheet. */
        fun firstFrame(data: ByteArray): ByteArray? = decode(data)?.let { m ->
            val b = Bitmap.createBitmap(m.sheet, 0, 0, m.side, m.side)
            listOf(80, 55, 30, 10).firstNotNullOfOrNull { q -> StickerArt.webp(b, q).takeIf { it.size <= 4_000 } }
        }

        /** The first frame alone, for places where nothing moves. */
        fun still(data: ByteArray): ByteArray? = decode(data)?.let { m ->
            ByteArrayOutputStream().also { Bitmap.createBitmap(m.sheet, 0, 0, m.side, m.side).compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        }

        @Suppress("DEPRECATION")
        private fun draw(movie: android.graphics.Movie, side: Int, count: Int, delay: Int, whole: Boolean): Bitmap? {
            val w = movie.width()
            val h = movie.height()
            val crop = if (whole) maxOf(w, h) else minOf(w, h)
            val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val rows = (count + 3) / 4
            val sheet = Bitmap.createBitmap(side * 4, side * rows, Bitmap.Config.ARGB_8888)
            val out = Canvas(sheet)
            val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
            var first: Bitmap? = null
            // Android calls every GIF a second long, even one with a single frame.
            var moves = false
            repeat(count) { i ->
                frame.eraseColor(if (whole) android.graphics.Color.TRANSPARENT else android.graphics.Color.BLACK)
                movie.setTime((i * delay).coerceAtMost(movie.duration() - 1))
                movie.draw(Canvas(frame), 0f, 0f)
                val start = first
                if (start == null) first = frame.copy(Bitmap.Config.ARGB_8888, false) else if (!moves) moves = !start.sameAs(frame)
                val x = (i % 4) * side
                val y = (i / 4) * side
                if (whole) {
                    val fw = side * w / crop
                    val fh = side * h / crop
                    out.drawBitmap(frame, null, android.graphics.Rect(x + (side - fw) / 2, y + (side - fh) / 2, x + (side + fw) / 2, y + (side + fh) / 2), smooth)
                } else {
                    val from = android.graphics.Rect((w - crop) / 2, (h - crop) / 2, (w + crop) / 2, (h + crop) / 2)
                    out.drawBitmap(frame, from, android.graphics.Rect(x, y, x + side, y + side), smooth)
                }
            }
            return sheet.takeIf { moves }
        }
    }
}
