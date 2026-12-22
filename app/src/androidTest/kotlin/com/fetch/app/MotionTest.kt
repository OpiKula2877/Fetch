package com.fetch.app

import android.graphics.Color
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fetch.core.designsystem.Motion
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MotionTest {
    private fun bytes(s: String) = Base64.decode(s, Base64.DEFAULT)

    /** 48 by 32 pixels: red for 200 ms, then blue for 200 ms. */
    private val moving = bytes("R0lGODlhMAAgAIEAAP8AAAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQEFAAAACwAAAAAMAAgAAAIQQABCBxIsKDBgwgTKlzIsKHDhxAjSpxIsaLFixgzatzIsaPHjyBDihxJsqTJkyhTqlzJsqXLlzBjypxJs6bNmQEBACH5BAQUAAAALAAAAAAwACAAgQAA/wAAAAAAAAAAAAhBAAEIHEiwoMGDCBMqXMiwocOHECNKnEixosWLGDNq3Mixo8ePIEOKHEmypMmTKFOqXMmypcuXMGPKnEmzps2ZAQEAOw==")
    private val still = bytes("R0lGODlhMAAgAIEAAP8AAAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQEFAAAACwAAAAAMAAgAEAIQQABCBxIsKDBgwgTKlzIsKHDhxAjSpxIsaLFixgzatzIsaPHjyBDihxJsqTJkyhTqlzJsqXLlzBjypxJs6bNmQEBADs=")

    @Test fun gifBecomesASheetWithItsFramesInOrder() {
        val data = Motion.fromGif(moving)!!
        assertTrue("${data.size} bytes", data.size <= Motion.MAX_BYTES)
        val m = Motion.decode(data)!!
        fun color(frame: Int) = m.sheet.getPixel(frame % m.columns * m.side + m.side / 2, frame / m.columns * m.side + m.side / 2)
        assertTrue("starts red", Color.red(color(0)) > 200 && Color.blue(color(0)) < 60)
        val blue = m.frameAt(300)
        assertTrue("then blue", Color.blue(color(blue)) > 200 && Color.red(color(blue)) < 60)
        assertNotNull(Motion.still(data))
    }

    @Test fun picturesThatDontMoveAreNotMotion() {
        assertNull(Motion.fromGif(still))
        assertNull(Motion.fromGif(byteArrayOf(1, 2, 3)))
    }

    /** It arrives from other people, so anything can be in there. */
    @Test fun damagedMotionIsRefused() {
        val good = Motion.fromGif(moving)!!
        fun changed(at: Int, to: Int) = good.copyOf().also { it[at] = to.toByte() }
        assertNull(Motion.decode(ByteArray(0)))
        assertNull(Motion.decode(good.copyOf(6)))
        assertNull("wrong mark", Motion.decode(changed(0, 0)))
        assertNull("one frame", Motion.decode(changed(1, 1)))
        assertNull("too many frames", Motion.decode(changed(1, 200)))
        assertNull("no columns", Motion.decode(changed(2, 0)))
        assertNull("no delay", Motion.decode(good.copyOf().also { it[3] = 0; it[4] = 0 }))
        assertNull("not a picture", Motion.decode(good.copyOf(6) + ByteArray(200) { 7 }))
    }
}
