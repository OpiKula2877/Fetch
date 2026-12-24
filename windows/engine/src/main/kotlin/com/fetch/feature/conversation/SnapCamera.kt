package com.fetch.feature.conversation

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.fetch.core.call.Media
import com.fetch.windows.media.picture
import dev.onvoid.webrtc.media.audio.HeadlessAudioDeviceModule
import dev.onvoid.webrtc.media.video.VideoDeviceSource
import dev.onvoid.webrtc.media.video.VideoFrame
import dev.onvoid.webrtc.media.video.VideoTrackSink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

/** Pictures from the computer's camera, one after another: [onFrame] gets every one, [onPicture] as many as the window can show. */
internal class CameraFeed(private val width: Int, private val height: Int, private val onFrame: (VideoFrame) -> Unit = {}, private val onPicture: (Bitmap) -> Unit) {
    private val silent = HeadlessAudioDeviceModule()
    private val factory = Media.factory(silent)
    private var halt: () -> Unit = {}
    private var closed = false
    private val busy = AtomicBoolean()

    private val sink = VideoTrackSink { f ->
        onFrame(f)
        if (busy.compareAndSet(false, true)) {
            val p = runCatching { f.picture() }.getOrNull()
            SwingUtilities.invokeLater { busy.set(false); if (p != null) onPicture(p) }
        }
    }

    /** False when there is no camera, or somebody else has it. */
    @Synchronized
    fun open(): Boolean {
        if (closed) return false
        return runCatching {
            val (source, stop) = if (Media.fake) Media.Bars(width, height, 30).let { it.source to it::stop } else {
                val device = Media.pickedCamera() ?: return false
                val s = VideoDeviceSource()
                s.setVideoCaptureDevice(device)
                s.setVideoCaptureCapability(Media.size(device, height, 30))
                s.start()
                s to { s.stop(); s.dispose() }
            }
            val track = factory.createVideoTrack("camera", source)
            track.addSink(sink)
            halt = { runCatching { track.removeSink(sink) }; runCatching { stop() }; runCatching { track.dispose() } }
        }.isSuccess
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        halt()
        runCatching { factory.dispose() }
        runCatching { silent.dispose() }
    }
}

/** The computer's camera for single photos. */
class Lens internal constructor() {
    internal var live by mutableStateOf<Bitmap?>(null)
    val ready: Boolean get() = live != null
    /** Width to height of what it sees. */
    val ratio: Float get() = live?.let { it.width.toFloat() / it.height } ?: (16 / 9f)
    /** Another one is picked in the settings. */
    val both = false
    val hasFlash = false
    val flash = false
    fun flip() = Unit
    fun light() = Unit

    /** False when nothing came of it. */
    suspend fun take(into: File): Boolean {
        val now = live ?: return false
        return withContext(Dispatchers.IO) { runCatching { into.outputStream().use { now.compress(Bitmap.CompressFormat.JPEG, 95, it) } }.getOrDefault(false).also { if (!it) into.delete() } }
    }
}

/** The camera; it gets [Lens.ready] with its first picture. */
@Composable
fun rememberLens(onProblem: (String) -> Unit): Lens? {
    val lens = remember { Lens() }
    var feed by remember { mutableStateOf<CameraFeed?>(null) }
    LaunchedEffect(lens) {
        val made = withContext(Dispatchers.IO) { CameraFeed(1920, 1080) { lens.live = it } }
        feed = made
        if (!withContext(Dispatchers.IO) { made.open() }) onProblem(if (Media.pickedCamera() == null) "This computer has no camera" else "The camera isn't available right now")
    }
    DisposableEffect(Unit) { onDispose { feed?.let { Thread(it::close, "fetch-camera-off").start() } } }
    return lens
}

@Composable
fun LensView(lens: Lens, modifier: Modifier) {
    val picture = remember(lens.live) { lens.live?.asImageBitmap() }
    Canvas(modifier) {
        // Like a mirror, which is how people know themselves. The photo is the way others see them.
        if (picture != null) scale(-1f, 1f) { drawImage(picture, dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Medium) }
    }
}
