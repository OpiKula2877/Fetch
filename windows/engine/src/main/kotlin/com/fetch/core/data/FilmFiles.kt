package com.fetch.core.data

import android.graphics.Bitmap
import com.fetch.windows.media.Av
import com.fetch.windows.media.Decoder
import com.fetch.windows.media.Flat
import com.fetch.windows.media.Painter
import com.fetch.windows.media.Recorder
import java.io.File
import java.io.IOException

/** Reads videos and makes them small, with FFmpeg. */
object FilmFiles {
    /** Null if it isn't a video this computer can read. */
    fun facts(file: File): FilmFile? = runCatching {
        Decoder(file, sound = false).use { d ->
            val w = d.context.width(); val h = d.context.height()
            // A picture is a stream of one to FFmpeg.
            if (w <= 0 || h <= 0 || d.durationUs < 100_000) null else if (d.rotation % 180 == 0) FilmFile(file, d.durationUs / 1000, w, h) else FilmFile(file, d.durationUs / 1000, h, w)
        }
    }.getOrNull()

    /** The picture at each of [at], in milliseconds, upright and with [most] pixels at the longer side. [quick]: the nearest one that is easy to get will do. */
    fun frames(file: File, at: List<Long>, most: Int, quick: Boolean, onFrame: (Int, Bitmap) -> Unit) {
        runCatching {
            Decoder(file, sound = false).use { d ->
                Painter(most).use { p ->
                    at.forEachIndexed { i, ms ->
                        d.seek(ms * 1000)
                        var got = d.next() ?: return@forEachIndexed
                        while (!quick && d.timeUs(got) < ms * 1000 - 5_000) got = d.next() ?: break
                        onFrame(i, Av.turned(p.paint(got), d.rotation))
                    }
                }
            }
        }
    }

    /**
     * Writes [ms] of [from], beginning at [fromMs], as a small MP4 that every device can play, with [sound] to it. It
     * comes out upright, and without what else the file told, such as where it was taken.
     */
    fun cut(from: File, to: File, fromMs: Long, ms: Long, sound: Pcm?, onProgress: (Float) -> Unit) = try {
        Decoder(from, sound = false).use { d ->
            val lies = d.rotation % 180 != 0
            val fw = d.context.width(); val fh = d.context.height()
            val (w, h) = if (lies) Films.size(fh, fw) else Films.size(fw, fh)
            Recorder(to, sound?.let { Recorder.Sound(it.rate, Films.SOUND_BITS) }, Recorder.Picture(w, h, Films.BITS)).use { r ->
                Flat(if (lies) h else w, if (lies) w else h, d.rotation).use { flat ->
                    var heard = 0
                    fun hear(until: Long) { val s = sound ?: return; val n = (until * s.rate / 1_000_000).coerceIn(heard.toLong(), s.samples.size.toLong()).toInt(); if (n > heard) r.sound(s.samples.copyOfRange(heard, n)); heard = n }
                    var last = -1L
                    if (fromMs > 0) d.seek(fromMs * 1000)
                    while (true) {
                        val f = d.next() ?: break
                        val at = d.timeUs(f) - fromMs * 1000
                        if (at >= ms * 1000) break
                        if (at < 0 || last >= 0 && at - last < Films.APART) continue
                        last = at
                        // Sound and picture lie side by side in the file, so that a player needn't jump.
                        hear(at)
                        r.picture(flat.of(f), at)
                        onProgress((at.toFloat() / (ms * 1000)).coerceIn(0f, 1f))
                    }
                    if (last < 0) throw IOException("There is no picture in that part of the video")
                    hear(Long.MAX_VALUE / 100_000)
                }
                r.finish()
            }
        }
    } catch (e: IOException) { throw e } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) { throw IOException("Couldn't read that video", e) }
}
