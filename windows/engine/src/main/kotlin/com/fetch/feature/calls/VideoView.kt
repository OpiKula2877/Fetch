package com.fetch.feature.calls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.fetch.windows.media.picture
import dev.onvoid.webrtc.media.video.VideoTrackSink
import org.webrtc.EglBase
import org.webrtc.VideoTrack
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

/**
 * [fill] crops the picture to the space; otherwise all of it is shown, which a shared screen needs. A phone held upright
 * fills a wide window badly, only a piece of the face would be left: when that much is lost, all of it is shown too.
 */
@Composable
fun Video(track: VideoTrack?, egl: EglBase.Context, modifier: Modifier = Modifier, fill: Boolean = true, mirror: Boolean = false) {
    var frame by remember(track) { mutableStateOf<ImageBitmap?>(null) }
    DisposableEffect(track) {
        val busy = AtomicBoolean()
        val sink = VideoTrackSink { f ->
            // One picture at a time: a slow window leaves pictures out instead of falling behind.
            if (busy.compareAndSet(false, true)) {
                val p = runCatching { f.picture() }.getOrNull()
                SwingUtilities.invokeLater { if (p != null) frame = p.asImageBitmap(); busy.set(false) }
            }
        }
        // A track that ended with its connection can't be touched any more.
        track?.let { runCatching { it.addSink(sink) } }
        onDispose { track?.let { runCatching { it.removeSink(sink) } } }
    }
    Box(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        val f = frame ?: return@Box
        val shape = f.width.toFloat() / f.height
        Canvas(if (fill) Modifier.fillMaxSize() else Modifier.aspectRatio(shape)) {
            val wide = size.width / f.width; val high = size.height / f.height
            val k = if (minOf(wide, high) < maxOf(wide, high) * 0.6f) minOf(wide, high) else maxOf(wide, high)
            val w = f.width * k; val h = f.height * k
            scale(if (mirror) -1f else 1f, 1f) {
                drawImage(f, dstOffset = IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()), dstSize = IntSize(w.toInt(), h.toInt()), filterQuality = FilterQuality.Medium)
            }
        }
    }
}
