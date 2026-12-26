package com.fetch.core.data

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads videos and makes them small, with what Android itself can do. */
object FilmFiles {
    /** Null if it isn't a video this phone can read. */
    fun facts(file: File): FilmFile? = read(file) { r ->
        fun number(key: Int) = r.extractMetadata(key)?.toLongOrNull()
        val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: return@read null
        val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: return@read null
        val ms = number(MediaMetadataRetriever.METADATA_KEY_DURATION) ?: return@read null
        if (w <= 0 || h <= 0) return@read null
        val lies = (number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) ?: 0) % 180 != 0L
        FilmFile(file, ms, if (lies) h else w, if (lies) w else h)
    }

    /** The picture at each of [at], in milliseconds, upright and with [most] pixels at the longer side. [quick]: the nearest one that is easy to get will do. */
    fun frames(file: File, at: List<Long>, most: Int, quick: Boolean, onFrame: (Int, Bitmap) -> Unit) {
        read(file) { r ->
            at.forEachIndexed { i, ms ->
                val b = r.getFrameAtTime(ms * 1000, if (quick) MediaMetadataRetriever.OPTION_CLOSEST_SYNC else MediaMetadataRetriever.OPTION_CLOSEST) ?: r.getFrameAtTime(ms * 1000) ?: return@forEachIndexed
                val k = minOf(1f, most.toFloat() / maxOf(b.width, b.height))
                onFrame(i, if (k == 1f) b else Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true))
            }
        }
    }

    private fun <T> read(file: File, use: (MediaMetadataRetriever) -> T?): T? {
        val r = MediaMetadataRetriever()
        return try { r.setDataSource(file.absolutePath); use(r) } catch (_: RuntimeException) { null } finally { r.release() }
    }

    /**
     * Writes [ms] of [from], beginning at [fromMs], as a small MP4 that every device can play, with [sound] to it. It
     * comes out upright, and without what else the file told, such as where it was taken.
     */
    fun cut(from: File, to: File, fromMs: Long, ms: Long, sound: Pcm?, onProgress: (Float) -> Unit) {
        val heard = sound?.let { File(to.path + ".m4a").also { f -> AudioFiles.encode(it, f, Films.SOUND_BITS) } }
        try {
            // Not every encoder takes every size.
            var last: Exception? = null
            for (side in intArrayOf(Films.SIDE, 960, 640)) {
                try { Cutter(from, to, fromMs * 1000, ms * 1000, heard, side, onProgress).use { it.run() }; return } catch (e: TooLarge) { last = e }
            }
            throw IOException("This phone can't make that video smaller", last)
        } catch (e: IOException) { throw e } catch (e: IllegalStateException) { if (e is java.util.concurrent.CancellationException) throw e; throw IOException("Couldn't read that video", e) } catch (e: RuntimeException) { throw IOException("Couldn't read that video", e) } finally { heard?.delete() }
    }

    private class TooLarge(e: Exception) : Exception(e)

    /** One way from a file to a smaller one: a decoder paints onto a texture, and that is painted onto what the encoder sees. */
    private class Cutter(from: File, to: File, private val fromUs: Long, private val us: Long, heard: File?, side: Int, private val onProgress: (Float) -> Unit) : Closeable {
        private val open = ArrayDeque<() -> Unit>()
        private fun <T> T.closing(how: (T) -> Unit): T = also { open.addFirst { runCatching { how(it) } } }

        private val ex: MediaExtractor
        private val encoder: MediaCodec
        private val decoder: MediaCodec
        private val stage: Stage
        private val muxer: MediaMuxer
        private val tune: MediaExtractor?
        private var track = -1
        private var tuneTrack = -1
        private val room = ByteBuffer.allocateDirect(256 * 1024)

        init {
            try {
                ex = MediaExtractor().closing { it.release() }
                ex.setDataSource(from.absolutePath)
                val n = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: throw IOException("There is no picture in that file")
                ex.selectTrack(n)
                ex.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val f = ex.getTrackFormat(n)
                val turn = if (f.containsKey(TURN)) f.getInteger(TURN) else 0
                // We turn it ourselves.
                if (turn != 0) f.setInteger(TURN, 0)
                if (Build.VERSION.SDK_INT >= 31) f.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                val fw = f.getInteger(MediaFormat.KEY_WIDTH); val fh = f.getInteger(MediaFormat.KEY_HEIGHT)
                val (w, h) = if (turn % 180 == 0) Films.size(fw, fh, side) else Films.size(fh, fw, side)
                encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).closing { runCatching { it.stop() }; it.release() }
                val into = try {
                    encoder.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        setInteger(MediaFormat.KEY_BIT_RATE, Films.BITS); setInteger(MediaFormat.KEY_FRAME_RATE, 30); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                    }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    encoder.createInputSurface().closing { it.release() }.also { encoder.start() }
                } catch (e: RuntimeException) { throw TooLarge(e) }
                stage = Stage(into, w, h, turn).closing { it.close() }
                decoder = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!).closing { runCatching { it.stop() }; it.release() }
                decoder.configure(f, stage.surface, null, 0)
                decoder.start()
                tune = heard?.let { MediaExtractor().closing { t -> t.release() }.apply { setDataSource(it.absolutePath); selectTrack(0) } }
                muxer = MediaMuxer(to.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).closing { it.release() }
            } catch (e: Throwable) { close(); throw e }
        }

        fun run() {
            val info = MediaCodec.BufferInfo()
            val endUs = fromUs + us
            var fed = false; var seen = false; var last = -1L; var still = System.nanoTime()
            while (true) {
                if (!fed) decoder.dequeueInputBuffer(0).takeIf { it >= 0 }?.let { i ->
                    val n = ex.readSampleData(decoder.getInputBuffer(i)!!, 0)
                    // Pictures don't come in the order they are shown: a few after the end are still needed.
                    if (n < 0 || ex.sampleTime > endUs + 500_000) { decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                    else { decoder.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() }
                    still = System.nanoTime()
                }
                if (!seen) {
                    val o = decoder.dequeueOutputBuffer(info, 2_000)
                    if (o >= 0) {
                        still = System.nanoTime()
                        val at = info.presentationTimeUs
                        val over = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val show = info.size > 0 && at >= fromUs && at < endUs && (last < 0 || at - last >= Films.APART)
                        decoder.releaseOutputBuffer(o, show)
                        if (show) { stage.paint((at - fromUs) * 1000); last = at; onProgress(((at - fromUs).toFloat() / us).coerceIn(0f, 1f)) }
                        if (over || at >= endUs) { if (last < 0) throw IOException("There is no picture in that part of the video"); encoder.signalEndOfInputStream(); seen = true }
                    }
                }
                if (drain(info, if (seen) 5_000 else 0)) break
                if (System.nanoTime() - still > 15_000_000_000) throw IOException("Couldn't read that video")
            }
            sound(Long.MAX_VALUE)
            muxer.stop()
        }

        /** True when there is nothing more to come. */
        private fun drain(info: MediaCodec.BufferInfo, wait: Long): Boolean {
            while (true) {
                val o = encoder.dequeueOutputBuffer(info, wait)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(encoder.outputFormat)
                    tune?.let { tuneTrack = muxer.addTrack(it.getTrackFormat(0)) }
                    muxer.start()
                    continue
                }
                if (o < 0) return false
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && track >= 0) {
                    // Sound and picture lie side by side in the file, so that a player needn't jump.
                    sound(info.presentationTimeUs)
                    muxer.writeSampleData(track, encoder.getOutputBuffer(o)!!, info)
                }
                encoder.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
            }
        }

        private fun sound(until: Long) {
            val t = tune ?: return
            val info = MediaCodec.BufferInfo()
            while (t.sampleTime in 0..until) {
                val n = t.readSampleData(room, 0)
                if (n < 0) return
                info.set(0, n, t.sampleTime, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                muxer.writeSampleData(tuneTrack, room, info)
                t.advance()
            }
        }

        override fun close() { while (open.isNotEmpty()) open.removeFirst()() }
    }

    private const val TURN = "rotation-degrees"

    /** Paints every picture of a decoder onto [into], turned upright. */
    private class Stage(into: Surface, private val w: Int, private val h: Int, turn: Int) : Closeable {
        private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val context: EGLContext
        private val window: EGLSurface
        private val program: Int
        private val picture: SurfaceTexture
        private val worker = HandlerThread("fetch-film").apply { start() }
        private val lock = Object()
        private var came = 0
        val surface: Surface
        private val place = FloatArray(16).also { Matrix.setRotateM(it, 0, -turn.toFloat(), 0f, 0f, 1f) }
        private val cut = FloatArray(16)
        private val corners = floats(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        private val parts = floats(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)

        private fun floats(vararg v: Float) = ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(v); position(0) }

        init {
            val version = IntArray(2)
            check(EGL14.eglInitialize(display, version, 0, version, 1)) { "No EGL" }
            val configs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, RECORDABLE, 1, EGL14.EGL_NONE), 0, configs, 0, 1, n, 0)
            check(n[0] > 0) { "No EGL config" }
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            window = EGL14.eglCreateWindowSurface(display, configs[0], into, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, window, window, context)) { "No EGL surface" }
            program = GLES20.glCreateProgram()
            for ((kind, text) in listOf(GLES20.GL_VERTEX_SHADER to VERTEX, GLES20.GL_FRAGMENT_SHADER to FRAGMENT)) {
                val s = GLES20.glCreateShader(kind); GLES20.glShaderSource(s, text); GLES20.glCompileShader(s); GLES20.glAttachShader(program, s)
            }
            GLES20.glLinkProgram(program)
            val ok = IntArray(1); GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0); check(ok[0] == 1) { "No shader" }
            val id = IntArray(1); GLES20.glGenTextures(1, id, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id[0])
            for ((k, v) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE))
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, k, v)
            picture = SurfaceTexture(id[0])
            picture.setOnFrameAvailableListener({ synchronized(lock) { came++; lock.notifyAll() } }, Handler(worker.looper))
            surface = Surface(picture)
        }

        fun paint(ns: Long) {
            synchronized(lock) {
                val until = System.nanoTime() + 3_000_000_000
                while (came == 0) { val left = (until - System.nanoTime()) / 1_000_000; if (left <= 0) throw IOException("Couldn't read that video"); lock.wait(left) }
                came--
            }
            picture.updateTexImage()
            picture.getTransformMatrix(cut)
            GLES20.glViewport(0, 0, w, h)
            GLES20.glUseProgram(program)
            fun give(name: String, from: java.nio.FloatBuffer) = GLES20.glGetAttribLocation(program, name).let { GLES20.glEnableVertexAttribArray(it); GLES20.glVertexAttribPointer(it, 2, GLES20.GL_FLOAT, false, 0, from) }
            give("corner", corners); give("part", parts)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "place"), 1, false, place, 0)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "cut"), 1, false, cut, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            EGLExt.eglPresentationTimeANDROID(display, window, ns)
            if (!EGL14.eglSwapBuffers(display, window)) throw IOException("Couldn't write that video")
        }

        override fun close() {
            surface.release(); picture.release(); worker.quitSafely()
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, window); EGL14.eglDestroyContext(display, context); EGL14.eglReleaseThread()
        }

        private companion object {
            /** EGL_RECORDABLE_ANDROID */
            const val RECORDABLE = 0x3142
            const val VERTEX = "attribute vec4 corner; attribute vec4 part; uniform mat4 place; uniform mat4 cut; varying vec2 at; void main() { gl_Position = place * corner; at = (cut * part).xy; }"
            const val FRAGMENT = "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 at; uniform samplerExternalOES film; void main() { gl_FragColor = vec4(texture2D(film, at).rgb, 1.0); }"
        }
    }
}
