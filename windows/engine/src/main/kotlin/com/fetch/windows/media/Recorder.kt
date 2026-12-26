package com.fetch.windows.media

import dev.onvoid.webrtc.media.video.I420Buffer
import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avformat.AVIOContext
import org.bytedeco.ffmpeg.avformat.AVStream
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avformat
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.FloatPointer
import org.bytedeco.javacpp.PointerPointer
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** Writes sound (AAC) and, if wanted, pictures (H.264) into an MP4, as they come and from any thread. */
class Recorder(private val file: File, sound: Sound?, picture: Picture? = null) : Closeable {
    class Sound(val rate: Int, val bitRate: Int)
    class Picture(val width: Int, val height: Int, val bitRate: Int)
    private class Track(val codec: AVCodecContext, val stream: AVStream)

    private val out = AVFormatContext(null)
    private val packet: AVPacket = avcodec.av_packet_alloc()
    private var closed = false
    private var heard: Track? = null
    private var seen: Track? = null
    private var rest = ShortArray(0)
    private var samples = 0L
    private var lastPicture = -1L

    init {
        avutil.av_log_set_level(avutil.AV_LOG_QUIET)
        try {
            must(avformat.avformat_alloc_output_context2(out, null, "mp4", file.absolutePath))
            if (picture != null) seen = listOf("libopenh264", "h264_mf").firstNotNullOfOrNull { name -> runCatching { track(name) { film(it, picture) } }.getOrNull() } ?: throw IOException("This computer can't record video")
            if (sound != null) heard = track("aac") {
                it.sample_rate(sound.rate); it.bit_rate(sound.bitRate.toLong()); it.sample_fmt(avutil.AV_SAMPLE_FMT_FLTP)
                it.time_base().num(1).den(sound.rate)
                avutil.av_channel_layout_default(it.ch_layout(), 1)
            }
            val io = AVIOContext(null)
            must(avformat.avio_open(io, file.absolutePath, avformat.AVIO_FLAG_WRITE))
            out.pb(io)
            must(avformat.avformat_write_header(out, null as PointerPointer<*>?))
        } catch (e: Exception) { close(); throw e }
    }

    private fun must(result: Int) { if (result < 0) throw IOException("Couldn't write that file ($result)") }

    private fun film(c: AVCodecContext, p: Picture) {
        c.width(p.width); c.height(p.height); c.pix_fmt(avutil.AV_PIX_FMT_YUV420P)
        c.bit_rate(p.bitRate.toLong()); c.gop_size(60); c.max_b_frames(0)
        c.time_base().num(1).den(90_000)
        c.framerate().num(30).den(1)
    }

    private fun track(encoder: String, set: (AVCodecContext) -> Unit): Track {
        val found = avcodec.avcodec_find_encoder_by_name(encoder) ?: throw IOException("No $encoder")
        val c = avcodec.avcodec_alloc_context3(found)
        try {
            set(c)
            c.flags(c.flags() or avcodec.AV_CODEC_FLAG_GLOBAL_HEADER)
            must(avcodec.avcodec_open2(c, found, null as PointerPointer<*>?))
        } catch (e: Exception) { avcodec.avcodec_free_context(c); throw e }
        val s = avformat.avformat_new_stream(out, null)
        avcodec.avcodec_parameters_from_context(s.codecpar(), c)
        s.time_base(c.time_base())
        return Track(c, s)
    }

    private fun drain(t: Track) {
        while (avcodec.avcodec_receive_packet(t.codec, packet) == 0) {
            avcodec.av_packet_rescale_ts(packet, t.codec.time_base(), t.stream.time_base())
            packet.stream_index(t.stream.index())
            must(avformat.av_interleaved_write_frame(out, packet))
        }
    }

    @Synchronized
    fun sound(more: ShortArray) {
        val t = heard ?: return
        if (closed) return
        val all = rest + more
        val n = t.codec.frame_size().takeIf { it > 0 } ?: 1024
        var at = 0
        while (at + n <= all.size) { piece(t, all, at, n); at += n }
        rest = all.copyOfRange(at, all.size)
    }

    private fun piece(t: Track, s: ShortArray, at: Int, n: Int) {
        val f = avutil.av_frame_alloc()
        try {
            f.nb_samples(n); f.format(avutil.AV_SAMPLE_FMT_FLTP); f.sample_rate(t.codec.sample_rate())
            avutil.av_channel_layout_default(f.ch_layout(), 1)
            must(avutil.av_frame_get_buffer(f, 0))
            FloatPointer(f.data(0)).capacity(n.toLong()).put(FloatArray(n) { s[at + it] / 32768f }, 0, n)
            f.pts(samples)
            samples += n
            must(avcodec.avcodec_send_frame(t.codec, f))
            drain(t)
        } finally { avutil.av_frame_free(f) }
    }

    /** One picture, [us] microseconds after the first. */
    fun picture(b: I420Buffer, us: Long) = picture(us) { f ->
        plane(b.dataY, b.strideY, f.data(0), f.linesize(0), f.width(), f.height())
        plane(b.dataU, b.strideU, f.data(1), f.linesize(1), f.width() / 2, f.height() / 2)
        plane(b.dataV, b.strideV, f.data(2), f.linesize(2), f.width() / 2, f.height() / 2)
    }

    /** The same with the three planes of a picture as large as the film, one row right after the other. */
    fun picture(planes: List<ByteArray>, us: Long) = picture(us) { f ->
        planes.forEachIndexed { i, p -> val w = if (i == 0) f.width() else f.width() / 2; plane(ByteBuffer.wrap(p), w, f.data(i), f.linesize(i), w, p.size / w) }
    }

    @Synchronized
    private fun picture(us: Long, fill: (org.bytedeco.ffmpeg.avutil.AVFrame) -> Unit) {
        val t = seen ?: return
        val pts = us * 9 / 100
        if (closed || pts <= lastPicture) return
        lastPicture = pts
        val f = avutil.av_frame_alloc()
        try {
            f.width(t.codec.width()); f.height(t.codec.height()); f.format(avutil.AV_PIX_FMT_YUV420P)
            must(avutil.av_frame_get_buffer(f, 0))
            fill(f)
            f.pts(pts)
            must(avcodec.avcodec_send_frame(t.codec, f))
            drain(t)
        } finally { avutil.av_frame_free(f) }
    }

    private fun plane(from: ByteBuffer, stride: Int, to: BytePointer, line: Int, w: Int, h: Int) {
        val row = ByteArray(w)
        for (y in 0 until h) { from.get(y * stride, row); BytePointer(to).position(y.toLong() * line).put(row, 0, w) }
    }

    /** Without this the file can't be played. */
    @Synchronized
    fun finish() {
        if (closed) return
        heard?.let { if (rest.isNotEmpty()) piece(it, rest, 0, rest.size) }
        listOfNotNull(seen, heard).forEach { avcodec.avcodec_send_frame(it.codec, null); drain(it) }
        must(avformat.av_write_trailer(out))
        close()
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        avcodec.av_packet_free(packet)
        listOfNotNull(seen, heard).forEach { avcodec.avcodec_free_context(it.codec) }
        if (!out.isNull) { out.pb()?.takeIf { !it.isNull }?.let { avformat.avio_close(it) }; avformat.avformat_free_context(out) }
    }
}
