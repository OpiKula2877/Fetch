package com.fetch.windows

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.fetch.core.call.Media
import com.fetch.core.call.ScreenGrant
import com.fetch.windows.media.picture
import dev.onvoid.webrtc.media.video.VideoFrame
import dev.onvoid.webrtc.media.video.desktop.DesktopCapturer
import dev.onvoid.webrtc.media.video.desktop.DesktopSource
import dev.onvoid.webrtc.media.video.desktop.ScreenCapturer
import dev.onvoid.webrtc.media.video.desktop.WindowCapturer

/** Everything on this computer that could be shown to others in a call. */
object Screens {
    data class Source(val grant: ScreenGrant, val title: String)

    /** Asks Windows, so not on the window's thread. */
    fun all(): List<Source> {
        if (Media.fake) return listOf(Source(ScreenGrant(0, false), "Screen 1"), Source(ScreenGrant(1, true), "A window"))
        val screens = with(ScreenCapturer()) { desktopSources.orEmpty().also { dispose() } }
        val windows = with(WindowCapturer()) { desktopSources.orEmpty().also { dispose() } }
        return screens.mapIndexed { i, s -> Source(ScreenGrant(s.id, false), if (screens.size == 1) "Whole screen" else "Screen ${i + 1}") } +
            windows.filter { it.title.isNotBlank() && !Win.ours(it.id) }.map { Source(ScreenGrant(it.id, true), it.title) }
    }

    /** What it shows right now, small. Null for what can't be looked at, such as a minimized window. */
    fun picture(s: Source): ImageBitmap? {
        if (Media.fake) return null
        val c: DesktopCapturer = if (s.grant.window) WindowCapturer() else ScreenCapturer()
        return try {
            var out: ImageBitmap? = null
            c.selectSource(DesktopSource(s.title, s.grant.id))
            c.start { result, frame -> if (result == DesktopCapturer.Result.SUCCESS && frame != null && out == null) out = small(frame) }
            // The first picture of a window may still be empty.
            var tries = 0
            while (out == null && tries++ < 4) { c.captureFrame(); if (out == null) Thread.sleep(60) }
            out
        } catch (_: Exception) {
            null
        } finally {
            c.dispose()
        }
    }

    private fun small(f: VideoFrame): ImageBitmap? = runCatching {
        val b = f.buffer
        val h = (b.height * WIDTH / b.width).coerceIn(2, WIDTH * 2) / 2 * 2
        val cut = b.cropAndScale(0, 0, b.width, b.height, WIDTH, h)
        val frame = VideoFrame(cut, f.rotation, f.timestampNs)
        frame.picture().asImageBitmap().also { frame.release() }
    }.getOrNull()

    private const val WIDTH = 480
}
