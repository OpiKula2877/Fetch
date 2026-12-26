package com.fetch.core.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

/** Cutting a video for a story, with the phone's own coders. */
@RunWith(AndroidJUnit4::class)
class FilmFilesTest {
    private val dir = File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "filmtest")

    @Before fun clean() { dir.deleteRecursively(); dir.mkdirs() }
    @After fun gone() { dir.deleteRecursively() }

    /** Four corners in four colours. The upper left one becomes white after two seconds. */
    private fun film(to: File, w: Int, h: Int, seconds: Int, turn: Int): File {
        val f = MediaFormat.createVideoFormat("video/avc", w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface); setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000); setInteger(MediaFormat.KEY_FRAME_RATE, 15); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        val coder = MediaCodec.createEncoderByType("video/avc").apply { configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }
        val surface = coder.createInputSurface(); coder.start()
        val muxer = MediaMuxer(to.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply { setOrientationHint(turn) }
        var track = -1; var got = 0L; val info = MediaCodec.BufferInfo(); val total = seconds * 15
        fun drain(last: Boolean) {
            while (true) {
                val i = coder.dequeueOutputBuffer(info, if (last) 100_000 else 5_000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = muxer.addTrack(coder.outputFormat); muxer.start() }
                else if (i < 0) { if (!last) return }
                else {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) { info.presentationTimeUs = got++ * 1_000_000 / 15; muxer.writeSampleData(track, coder.getOutputBuffer(i)!!, info) }
                    coder.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
        val p = Paint()
        repeat(total) { n ->
            val c: Canvas = surface.lockHardwareCanvas()
            fun r(color: Int, x: Int, y: Int) { p.color = color; c.drawRect(x * w / 2f, y * h / 2f, (x + 1) * w / 2f, (y + 1) * h / 2f, p) }
            r(if (n >= 30) Color.WHITE else Color.rgb(200, 40, 40), 0, 0); r(Color.rgb(40, 170, 60), 1, 0); r(Color.rgb(50, 70, 210), 0, 1); r(Color.rgb(220, 190, 40), 1, 1)
            surface.unlockCanvasAndPost(c); Thread.sleep(12); drain(false)
        }
        coder.signalEndOfInputStream(); drain(true)
        coder.stop(); coder.release(); surface.release(); muxer.stop(); muxer.release()
        return to
    }

    private fun near(b: Bitmap, x: Float, y: Float, r: Int, g: Int, bl: Int) {
        val c = b.getPixel((b.width * x).toInt(), (b.height * y).toInt())
        assertTrue("at $x $y: ${Integer.toHexString(c)}, wanted $r $g $bl", abs(Color.red(c) - r) < 45 && abs(Color.green(c) - g) < 45 && abs(Color.blue(c) - bl) < 45)
    }

    private fun frame(f: File, at: Long): Bitmap { var got: Bitmap? = null; FilmFiles.frames(f, listOf(at), 640, false) { _, b -> got = b }; return got!! }

    @Test fun aPartComesOutUprightAndWithSound() {
        val from = film(File(dir, "from.mp4"), 640, 368, 5, turn = 90)
        val facts = FilmFiles.facts(from)!!
        assertEquals(368 to 640, facts.width to facts.height); assertTrue("${facts.ms}", facts.ms in 4_700..5_200)
        val to = File(dir, "to.mp4"); val steps = ArrayList<Float>()
        FilmFiles.cut(from, to, 1_000, 3_000, Pcm(ShortArray(3 * 44_100) { (sin(it * 0.05) * 8_000).toInt().toShort() }, 44_100)) { steps += it }
        val out = FilmFiles.facts(to)!!
        assertEquals(368 to 640, out.width to out.height); assertTrue("${out.ms}", out.ms in 2_800..3_250)
        assertTrue(AudioFiles.decode(to).durationMs in 2_800..3_250)
        assertTrue(steps.isNotEmpty() && steps == steps.sorted())
        // Turned clockwise: what was above on the left is above on the right, and turns white one second in.
        frame(to, 300).let { near(it, .75f, .25f, 200, 40, 40); near(it, .75f, .75f, 40, 170, 60); near(it, .25f, .25f, 50, 70, 210); near(it, .25f, .75f, 220, 190, 40) }
        frame(to, 2_000).let { near(it, .75f, .25f, 255, 255, 255); near(it, .25f, .25f, 50, 70, 210) }
    }

    @Test fun aLargeOneComesOutSmallerAndSilent() {
        val to = File(dir, "to.mp4")
        FilmFiles.cut(film(File(dir, "from.mp4"), 1920, 1080, 2, turn = 0), to, 0, 2_000, null) {}
        val out = FilmFiles.facts(to)!!
        assertEquals(1280 to 720, out.width to out.height); assertTrue(to.length() < 3_000_000)
        frame(to, 1_000).let { near(it, .25f, .25f, 200, 40, 40); near(it, .75f, .25f, 40, 170, 60); near(it, .25f, .75f, 50, 70, 210); near(it, .75f, .75f, 220, 190, 40) }
        assertNull(FilmFiles.facts(File(dir, "none.mp4").apply { writeText("not a film") }))
    }
}
