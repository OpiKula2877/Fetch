package com.fetch.windows.media

import android.graphics.Bitmap
import android.graphics.Matrix
import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.avutil.AVRational
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avformat
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.ffmpeg.global.swscale
import org.bytedeco.ffmpeg.swscale.SwsContext
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.DoublePointer
import org.bytedeco.javacpp.IntPointer
import org.bytedeco.javacpp.Pointer
import org.bytedeco.javacpp.PointerPointer
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.io.Closeable
import java.io.File
import java.io.IOException

class Facts(val durationMs: Long?, val width: Int?, val height: Int?, val rotation: Int)

/** Reads one stream, sound or picture, of a file from anywhere in it. Not for several threads at once. */
class Decoder(file: File, sound: Boolean) : Closeable {
    val format = AVFormatContext(null)
    private val codec: AVCodecContext
    private val packet: AVPacket = avcodec.av_packet_alloc()
    private val frame: AVFrame = avutil.av_frame_alloc()
    private val index: Int
    private var drained = false
    private var closed = false
    private val base: AVRational
    val durationUs: Long
    val rotation: Int
    val context get() = codec

    init {
        avutil.av_log_set_level(avutil.AV_LOG_QUIET)
        // A file from somebody else may name other files or addresses. Only this very file may be opened.
        val o = AVDictionary(null)
        avutil.av_dict_set(o, "protocol_whitelist", "file", 0)
        if (avformat.avformat_open_input(format, file.absolutePath, null, o) < 0) throw IOException("Couldn't open that file")
        avutil.av_dict_free(o)
        try {
            if (avformat.avformat_find_stream_info(format, null as PointerPointer<*>?) < 0) throw IOException("Couldn't read that file")
            index = avformat.av_find_best_stream(format, if (sound) avutil.AVMEDIA_TYPE_AUDIO else avutil.AVMEDIA_TYPE_VIDEO, -1, -1, null as PointerPointer<*>?, 0)
            if (index < 0) throw IOException(if (sound) "There is no sound in that file" else "There is no picture in that file")
            val stream = format.streams(index)
            base = stream.time_base()
            durationUs = format.duration().takeIf { it > 0 } ?: 0
            val par = stream.codecpar()
            val found = avcodec.avcodec_find_decoder(par.codec_id()) ?: throw IOException("Unknown kind of file")
            codec = avcodec.avcodec_alloc_context3(found)
            avcodec.avcodec_parameters_to_context(codec, par)
            if (!sound) codec.thread_count(0)
            if (avcodec.avcodec_open2(codec, found, null as PointerPointer<*>?) < 0) { avcodec.avcodec_free_context(codec); throw IOException("Couldn't read that file") }
            val side = avcodec.av_packet_side_data_get(par.coded_side_data(), par.nb_coded_side_data(), avcodec.AV_PKT_DATA_DISPLAYMATRIX)
            rotation = if (side == null || side.isNull) 0 else {
                val d = avutil.av_display_rotation_get(IntPointer(side.data()))
                if (d.isNaN()) 0 else ((-d).toInt() + 360 + 45) / 90 * 90 % 360
            }
        } catch (e: Exception) {
            avformat.avformat_close_input(format); avcodec.av_packet_free(packet); avutil.av_frame_free(frame)
            throw e
        }
    }

    /** The next piece, or null at the end. It is good only until the next call. */
    fun next(): AVFrame? {
        while (true) {
            when (avcodec.avcodec_receive_frame(codec, frame)) {
                0 -> return frame
                avutil.AVERROR_EOF() -> return null
                avutil.AVERROR_EAGAIN() -> Unit
                else -> if (drained) return null
            }
            if (drained) return null
            if (avformat.av_read_frame(format, packet) < 0) { drained = true; avcodec.avcodec_send_packet(codec, null); continue }
            if (packet.stream_index() == index) avcodec.avcodec_send_packet(codec, packet)
            avcodec.av_packet_unref(packet)
        }
    }

    /** When [f] is shown or heard, from the start of the file. */
    fun timeUs(f: AVFrame): Long {
        val t = f.best_effort_timestamp()
        if (t == avutil.AV_NOPTS_VALUE) return 0
        val start = format.start_time().takeIf { it != avutil.AV_NOPTS_VALUE } ?: 0
        return avutil.av_rescale_q(t, base, US) - start
    }

    fun seek(us: Long) {
        val start = format.start_time().takeIf { it != avutil.AV_NOPTS_VALUE } ?: 0
        avformat.av_seek_frame(format, -1, us + start, avformat.AVSEEK_FLAG_BACKWARD)
        avcodec.avcodec_flush_buffers(codec)
        drained = false
    }

    override fun close() {
        if (closed) return
        closed = true
        avutil.av_frame_free(frame)
        avcodec.av_packet_free(packet)
        avcodec.avcodec_free_context(codec)
        avformat.avformat_close_input(format)
    }

    private companion object { val US: AVRational = AVRational().num(1).den(1_000_000) }
}

/** Turns decoded pictures into bitmaps, at most [most] pixels on the longer side. */
class Painter(private val most: Int = Int.MAX_VALUE) : Closeable {
    private var sws: SwsContext? = null

    fun paint(f: AVFrame): Bitmap {
        val k = minOf(1f, most.toFloat() / maxOf(f.width(), f.height()))
        val w = (f.width() * k).toInt().coerceAtLeast(2); val h = (f.height() * k).toInt().coerceAtLeast(2)
        val ctx = swscale.sws_getCachedContext(sws, f.width(), f.height(), f.format(), w, h, avutil.AV_PIX_FMT_BGRA, swscale.SWS_BILINEAR, null, null, null as DoublePointer?) ?: throw IOException("Unknown kind of picture")
        sws = ctx
        val stride = w * 4
        val raw = ByteArray(stride * h)
        val out = BytePointer(avutil.av_malloc((stride * h + 64).toLong())).capacity((stride * h).toLong())
        try {
            swscale.sws_scale(ctx, PointerPointer<Pointer>(f), f.linesize(), 0, f.height(), PointerPointer<Pointer>(4).put(0, out), IntPointer(stride, 0, 0, 0))
            out.get(raw)
        } finally { avutil.av_free(out) }
        val b = org.jetbrains.skia.Bitmap()
        b.installPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), raw, stride)
        b.setImmutable()
        return Bitmap(b)
    }

    override fun close() { sws?.let { swscale.sws_freeContext(it) }; sws = null }
}

/** Turns decoded pictures into the three planes an encoder wants, [w] to [h] before they are turned upright. */
class Flat(private val w: Int, private val h: Int, private val rotation: Int) : Closeable {
    private var sws: SwsContext? = null
    private val sizes = listOf(w to h, w / 2 to h / 2, w / 2 to h / 2)
    private val room = sizes.map { (a, b) -> BytePointer(avutil.av_malloc((a.toLong() * b + 64))).capacity(a.toLong() * b) }

    fun of(f: AVFrame): List<ByteArray> {
        val ctx = swscale.sws_getCachedContext(sws, f.width(), f.height(), f.format(), w, h, avutil.AV_PIX_FMT_YUV420P, swscale.SWS_BILINEAR, null, null, null as DoublePointer?) ?: throw IOException("Unknown kind of picture")
        sws = ctx
        val to = PointerPointer<Pointer>(4); room.forEachIndexed { i, p -> to.put(i.toLong(), p) }
        swscale.sws_scale(ctx, PointerPointer<Pointer>(f), f.linesize(), 0, f.height(), to, IntPointer(w, w / 2, w / 2, 0))
        return room.mapIndexed { i, p -> val (a, b) = sizes[i]; ByteArray(a * b).also { p.get(it) }.let { turned(it, a, b) } }
    }

    /** One plane, turned clockwise. */
    private fun turned(p: ByteArray, a: Int, b: Int): ByteArray = when (rotation) {
        90 -> ByteArray(p.size).also { o -> for (y in 0 until b) for (x in 0 until a) o[x * b + (b - 1 - y)] = p[y * a + x] }
        180 -> p.reversedArray()
        270 -> ByteArray(p.size).also { o -> for (y in 0 until b) for (x in 0 until a) o[(a - 1 - x) * b + y] = p[y * a + x] }
        else -> p
    }

    override fun close() { room.forEach { avutil.av_free(it) }; sws?.let { swscale.sws_freeContext(it) }; sws = null }
}

object Av {
    fun facts(file: File): Facts = runCatching { Decoder(file, sound = false).use { d -> Facts((d.durationUs / 1000).takeIf { it > 0 }, d.context.width(), d.context.height(), d.rotation) } }
        .recoverCatching { Decoder(file, sound = true).use { d -> Facts((d.durationUs / 1000).takeIf { it > 0 }, null, null, 0) } }
        .getOrDefault(Facts(null, null, null, 0))

    /** What a sound file says about itself: its title, who made it, and the picture that came with it. */
    class Tags(val title: String?, val artist: String?, val cover: ByteArray?)
    fun tags(file: File): Tags = runCatching {
        Decoder(file, sound = true).use { d ->
            // MP3 keeps them with the file, Ogg with the sound.
            val all = listOf(d.format.metadata()) + (0 until d.format.nb_streams()).map { d.format.streams(it).metadata() }
            fun tag(key: String) = all.firstNotNullOfOrNull { m -> if (m == null || m.isNull) null else avutil.av_dict_get(m, key, null, 0)?.takeIf { !it.isNull }?.value()?.getString(Charsets.UTF_8) }
            val cover = (0 until d.format.nb_streams()).map { d.format.streams(it) }.firstOrNull { it.disposition() and avformat.AV_DISPOSITION_ATTACHED_PIC != 0 }?.attached_pic()
                ?.takeIf { it.size() in 1..COVER }?.let { p -> ByteArray(p.size()).also { out -> p.data().get(out) } }
            Tags(tag("title"), tag("artist"), cover)
        }
    }.getOrDefault(Tags(null, null, null))

    private const val COVER = 16 * 1024 * 1024

    /** The picture at [us], the right way up. */
    fun frame(file: File, us: Long): Bitmap? = runCatching {
        Decoder(file, sound = false).use { d ->
            if (us > 0) d.seek(us)
            Painter(1920).use { p ->
                var got = d.next() ?: return null
                while (d.timeUs(got) < us) got = d.next() ?: break
                turned(p.paint(got), d.rotation)
            }
        }
    }.getOrNull()

    fun turned(b: Bitmap, degrees: Int): Bitmap = if (degrees == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
}
