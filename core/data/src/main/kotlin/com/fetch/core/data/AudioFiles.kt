package com.fetch.core.data

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One channel of samples. */
class Pcm(val samples: ShortArray, val rate: Int) {
    val durationMs: Long get() = samples.size * 1000L / rate.coerceAtLeast(1)
}

/** Turns sound files into samples and back, with what Android itself can read. */
object AudioFiles {
    fun decode(file: File, maxMs: Long = Long.MAX_VALUE): Pcm = decode(maxMs) { it.setDataSource(file.absolutePath) }
    fun decode(context: Context, uri: Uri, maxMs: Long = Long.MAX_VALUE): Pcm = decode(maxMs) { it.setDataSource(context, uri, null) }

    private fun decode(maxMs: Long, open: (MediaExtractor) -> Unit): Pcm {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            open(ex)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: throw IOException("There is no sound in that file")
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var float = false
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(format, null, null, 0)
            c.start()
            val out = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var fed = false
            var idle = 0
            while (true) {
                if (!fed) c.dequeueInputBuffer(5_000).takeIf { it >= 0 }?.let { i ->
                    val n = ex.readSampleData(c.getInputBuffer(i)!!, 0)
                    if (n < 0 || ex.sampleTime / 1000 > maxMs) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                    else { c.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                }
                val o = c.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) c.outputFormat.let { f ->
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                }
                if (o < 0) { if (fed && ++idle > 400) break else continue }
                idle = 0
                val b = c.getOutputBuffer(o)!!
                val bytes = ByteArray(info.size)
                b.position(info.offset); b.get(bytes)
                out.write(bytes)
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            val raw = ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.nativeOrder())
            val n = channels.coerceAtLeast(1)
            val mono = if (float) raw.asFloatBuffer().let { f -> ShortArray(f.remaining() / n) { i -> var s = 0f; repeat(n) { k -> s += f.get(i * n + k) }; (s / n * 32767).toInt().coerceIn(-32768, 32767).toShort() } }
            else raw.asShortBuffer().let { f -> ShortArray(f.remaining() / n) { i -> var s = 0; repeat(n) { k -> s += f.get(i * n + k) }; (s / n).toShort() } }
            val most = if (maxMs == Long.MAX_VALUE) mono.size else (maxMs * rate / 1000).toInt()
            return Pcm(if (mono.size > most) mono.copyOf(most) else mono, rate)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Couldn't read that sound", e)
        } finally {
            codec?.let { runCatching { it.stop() }; it.release() }
            ex.release()
        }
    }

    /** Writes [pcm] as AAC in an .m4a file. */
    fun encode(pcm: Pcm, file: File, bitRate: Int = 40_000) {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, pcm.rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            val info = MediaCodec.BufferInfo()
            var at = 0
            var fed = false
            var track = -1
            while (true) {
                if (!fed) c.dequeueInputBuffer(5_000).takeIf { it >= 0 }?.let { i ->
                    val b = c.getInputBuffer(i)!!.order(ByteOrder.nativeOrder())
                    val n = minOf(b.capacity() / 2, pcm.samples.size - at)
                    val time = at * 1_000_000L / pcm.rate
                    if (n <= 0) { c.queueInputBuffer(i, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                    else { b.clear(); b.asShortBuffer().put(pcm.samples, at, n); at += n; c.queueInputBuffer(i, 0, n * 2, time, 0) }
                }
                val o = c.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = muxer.addTrack(c.outputFormat); muxer.start(); started = true }
                if (o < 0) continue
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && started) muxer.writeSampleData(track, c.getOutputBuffer(o)!!, info)
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Couldn't save that sound", e)
        } finally {
            runCatching { c.stop() }; c.release()
            if (started) runCatching { muxer.stop() }
            muxer.release()
        }
    }

    /** How loud it is along the way, in [n] steps from 0 to 100. */
    fun waveform(pcm: Pcm, n: Int = 48): List<Int> = List(n) { i ->
        val from = (i.toLong() * pcm.samples.size / n).toInt()
        val to = ((i + 1L) * pcm.samples.size / n).toInt()
        var peak = 0
        for (k in from until to) peak = maxOf(peak, kotlin.math.abs(pcm.samples[k].toInt()))
        (kotlin.math.sqrt(peak / 32767f) * 100).toInt().coerceIn(0, 100)
    }
}
