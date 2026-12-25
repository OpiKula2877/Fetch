package com.fetch.core.data

import android.content.Context
import android.net.Uri
import com.fetch.windows.media.Decoder
import com.fetch.windows.media.Recorder
import org.bytedeco.ffmpeg.avutil.AVChannelLayout
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.ffmpeg.global.swresample
import org.bytedeco.ffmpeg.swresample.SwrContext
import org.bytedeco.javacpp.Pointer
import org.bytedeco.javacpp.PointerPointer
import org.bytedeco.javacpp.ShortPointer
import java.io.Closeable
import java.io.File
import java.io.IOException

/** One channel of samples. */
class Pcm(val samples: ShortArray, val rate: Int) {
    val durationMs: Long get() = samples.size * 1000L / rate.coerceAtLeast(1)
}

/** Brings whatever a decoder gives to one or two channels of 16-bit samples. */
class Mixer(private val rate: Int, private val channels: Int = 1) : Closeable {
    private var swr: SwrContext? = null

    fun mix(f: AVFrame): ShortArray {
        val s = swr ?: SwrContext(null).also { made ->
            val to = AVChannelLayout(); avutil.av_channel_layout_default(to, channels)
            if (swresample.swr_alloc_set_opts2(made, to, avutil.AV_SAMPLE_FMT_S16, rate, f.ch_layout(), f.format(), f.sample_rate(), 0, null) < 0 || swresample.swr_init(made) < 0) throw IOException("Couldn't read that sound")
            swr = made
        }
        return convert(s, PointerPointer<Pointer>(f.extended_data()), f.nb_samples())
    }

    /** What is still inside at the end. */
    fun rest(): ShortArray = swr?.let { convert(it, null, 0) } ?: ShortArray(0)

    private fun convert(s: SwrContext, from: PointerPointer<*>?, n: Int): ShortArray {
        val room = swresample.swr_get_out_samples(s, n).coerceAtLeast(1)
        ShortPointer((room * channels).toLong()).use { out ->
            val got = swresample.swr_convert(s, PointerPointer<Pointer>(1).put(0, out), room, from, n)
            if (got <= 0) return ShortArray(0)
            return ShortArray(got * channels).also { out.get(it) }
        }
    }

    override fun close() { swr?.let { swresample.swr_free(it) }; swr = null }
}

/** Turns sound files into samples and back. */
object AudioFiles {
    /** [maxMs] of it at most, starting at [fromMs]. */
    fun decode(context: Context, uri: Uri, maxMs: Long = Long.MAX_VALUE, fromMs: Long = 0): Pcm = decode(uri.file, maxMs, fromMs)

    /** How long a sound file takes, in milliseconds. */
    fun length(context: Context, uri: Uri): Long = try {
        Decoder(uri.file, sound = true).use { it.durationUs / 1000 }.takeIf { it > 0 } ?: decode(uri.file, 180_000).durationMs
    } catch (e: IOException) { throw e } catch (e: Exception) { throw IOException("Couldn't read that sound", e) }

    fun decode(file: File, maxMs: Long = Long.MAX_VALUE, fromMs: Long = 0): Pcm = try {
        Decoder(file, sound = true).use { d ->
            val rate = d.context.sample_rate().coerceIn(8_000, 48_000)
            val most = if (maxMs == Long.MAX_VALUE) Int.MAX_VALUE else (maxMs * rate / 1000).toInt()
            var all = ShortArray(rate * 4)
            var size = 0
            fun add(s: ShortArray) { if (size + s.size > all.size) all = all.copyOf(maxOf(all.size * 2, size + s.size)); s.copyInto(all, size); size += s.size }
            // A file can only be entered at certain places, which may lie a little before the one that was asked for.
            var skip = 0
            if (fromMs > 0) d.seek(fromMs * 1000)
            Mixer(rate).use { m ->
                var first = fromMs > 0
                while (size < most.toLong() + skip) {
                    val f = d.next() ?: break
                    if (first) { first = false; skip = ((fromMs * 1000 - d.timeUs(f)).coerceAtLeast(0) * rate / 1_000_000).toInt() }
                    add(m.mix(f))
                }
                add(m.rest())
            }
            skip = skip.coerceAtMost(size)
            Pcm(all.copyOfRange(skip, minOf(size.toLong(), skip + most.toLong()).toInt()), rate)
        }
    } catch (e: IOException) { throw e } catch (e: Exception) { throw IOException("Couldn't read that sound", e) }

    /** Writes [pcm] as AAC in an .m4a file. */
    fun encode(pcm: Pcm, file: File, bitRate: Int = 40_000) = try {
        Recorder(file, Recorder.Sound(pcm.rate, bitRate)).use { it.sound(pcm.samples); it.finish() }
    } catch (e: IOException) { throw e } catch (e: Exception) { throw IOException("Couldn't save that sound", e) }

    /** How loud it is along the way, in [n] steps from 0 to 100. */
    fun waveform(pcm: Pcm, n: Int = 48): List<Int> = List(n) { i ->
        val from = (i.toLong() * pcm.samples.size / n).toInt()
        val to = ((i + 1L) * pcm.samples.size / n).toInt()
        var peak = 0
        for (k in from until to) peak = maxOf(peak, kotlin.math.abs(pcm.samples[k].toInt()))
        (kotlin.math.sqrt(peak / 32767f) * 100).toInt().coerceIn(0, 100)
    }
}
