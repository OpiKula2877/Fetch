package com.fetch.feature.conversation

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.fetch.core.call.Media
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import com.fetch.windows.media.Microphone
import com.fetch.windows.media.Recorder
import com.fetch.windows.media.picture
import dev.onvoid.webrtc.media.audio.HeadlessAudioDeviceModule
import dev.onvoid.webrtc.media.video.VideoDeviceSource
import dev.onvoid.webrtc.media.video.VideoFrame
import dev.onvoid.webrtc.media.video.VideoTrackSink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

/** Films with the computer's camera and microphone. */
class RoundCamera(private val onPicture: (Bitmap) -> Unit) {
    private val silent = HeadlessAudioDeviceModule()
    private val factory = Media.factory(silent)
    private var halt: () -> Unit = {}
    private var film: Recorder? = null
    private var microphone: Microphone? = null
    private var target: File? = null
    private var from = 0L
    private var startedAt = 0L
    private val busy = AtomicBoolean()
    private var closed = false

    private val sink = VideoTrackSink { f ->
        write(f)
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
            val (source, stop) = if (Media.fake) Media.Bars(WIDTH, HEIGHT, 30).let { it.source to it::stop } else {
                val device = Media.pickedCamera() ?: return false
                val s = VideoDeviceSource()
                s.setVideoCaptureDevice(device)
                s.setVideoCaptureCapability(Media.size(device, HEIGHT, 30))
                s.start()
                s to { s.stop(); s.dispose() }
            }
            val track = factory.createVideoTrack("round", source)
            track.addSink(sink)
            halt = { runCatching { track.removeSink(sink) }; runCatching { stop() }; runCatching { track.dispose() } }
        }.isSuccess
    }

    @Synchronized
    private fun write(f: VideoFrame) {
        val r = film ?: return
        if (from == 0L) from = f.timestampNs
        val raw = f.buffer.toI420()
        // The middle in 4:3, all of it that a round picture shows.
        val w = minOf(raw.width, raw.height * WIDTH / HEIGHT); val h = minOf(raw.height, raw.width * HEIGHT / WIDTH)
        val cut = raw.cropAndScale((raw.width - w) / 2, (raw.height - h) / 2, w, h, WIDTH, HEIGHT)
        val small = cut.toI420()
        runCatching { r.picture(small, (f.timestampNs - from) / 1000) }
        // toI420 hands back the same buffer when it is one already, and that must be let go only once.
        if (small !== cut) small.release()
        cut.release()
        if (raw !== f.buffer) raw.release()
    }

    @Synchronized
    fun start(file: File): Boolean = runCatching {
        target = file
        val r = Recorder(file, Recorder.Sound(RATE, 40_000), Recorder.Picture(WIDTH, HEIGHT, 650_000))
        film = r
        if (Media.fake) r.sound(ShortArray(RATE)) else microphone = Microphone(RATE, MAX_MS + 1_000, r::sound).also { it.start() }
        from = 0
        startedAt = System.currentTimeMillis()
    }.onFailure { drop() }.isSuccess

    /** The take and its length, or null when there is nothing worth keeping. */
    fun stop(): Pair<File, Long>? {
        // The microphone's thread needs the lock to finish its last piece.
        microphone?.finish(); microphone = null
        synchronized(this) {
            val r = film ?: return null
            film = null
            val ms = System.currentTimeMillis() - startedAt
            val f = target; target = null
            val ok = from != 0L && runCatching { r.finish() }.isSuccess
            r.close()
            return if (ok && f != null && ms >= 700) f to ms else { f?.delete(); null }
        }
    }

    private fun drop() { microphone?.finish(); microphone = null; film?.close(); film = null; target?.delete(); target = null }

    fun close() {
        microphone?.finish(); microphone = null
        // Not under the lock: stopping waits for the picture being written.
        synchronized(this) { if (closed) return; closed = true; drop() }
        halt()
        runCatching { factory.dispose() }
        runCatching { silent.dispose() }
    }

    companion object {
        const val MAX_MS = 60_000L
        private const val RATE = 32_000
        private const val WIDTH = 640
        private const val HEIGHT = 480
    }
}

@Composable
fun RoundCameraScreen(newFile: () -> File, onSend: (File, Long) -> Unit, onProblem: (String) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    var live by remember { mutableStateOf<ImageBitmap?>(null) }
    var camera by remember { mutableStateOf<RoundCamera?>(null) }
    var recording by remember { mutableStateOf(false) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var take by remember { mutableStateOf<Pair<File, Long>?>(null) }
    LaunchedEffect(Unit) {
        val made = withContext(Dispatchers.IO) { RoundCamera { live = it.asImageBitmap() } }
        camera = made
        if (!withContext(Dispatchers.IO) { made.open() }) {
            onProblem(if (Media.pickedCamera() == null) "This computer has no camera" else "The camera isn't available right now")
            onDismiss()
        }
    }
    DisposableEffect(Unit) { onDispose { camera?.let { Thread(it::close, "fetch-camera-off").start() } } }
    fun finish() { if (!recording) return; recording = false; val r = camera?.stop(); if (r == null) { onProblem("That was too short"); onDismiss() } else take = r }
    LaunchedEffect(recording) {
        val from = System.currentTimeMillis()
        while (recording) { elapsed = System.currentTimeMillis() - from; if (elapsed >= RoundCamera.MAX_MS) finish(); delay(40) }
        elapsed = 0
    }
    fun leave() { take?.first?.delete(); onDismiss() }
    Dialog(::leave, Device.wholeScreen) {
        Column(Modifier.fillMaxSize().background(c.bg.copy(alpha = 0.96f)), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(8.dp)) { IconBtn(FetchIcons.Close, "Close", ::leave, tint = c.text) }
            Spacer(Modifier.weight(1f))
            val side = 300.dp
            Box(Modifier.size(side + 16.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(side).clip(CircleShape).background(c.surface), contentAlignment = Alignment.Center) {
                    val done = take
                    if (done == null) Canvas(Modifier.fillMaxSize()) {
                        val f = live ?: return@Canvas
                        val k = maxOf(size.width / f.width, size.height / f.height)
                        val w = f.width * k; val h = f.height * k
                        // Like a mirror, which is how people know themselves.
                        scale(-1f, 1f) { drawImage(f, dstOffset = IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()), dstSize = IntSize(w.toInt(), h.toInt()), filterQuality = FilterQuality.Medium) }
                    } else {
                        val film = remember(done.first) { FilmState() }
                        Film(done.first, film, Modifier.cover(side, if (film.ratio > 0) film.ratio else 4 / 3f), loop = true)
                    }
                }
                Canvas(Modifier.size(side + 12.dp)) {
                    drawCircle(c.stroke, style = Stroke(1.dp.toPx()))
                    if (recording) drawArc(c.danger, -90f, 360f * elapsed / RoundCamera.MAX_MS, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(take?.let { clock(it.second) } ?: if (recording) "${clock(elapsed)} of 1:00" else "Up to a minute", style = Fetch.type.meta, color = c.textSecondary)
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(96.dp), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                val done = take
                if (done != null) {
                    FetchButton("Again", { done.first.delete(); take = null }, secondary = true, icon = FetchIcons.Refresh)
                    FetchButton("Send", { onSend(done.first, done.second); onDismiss() }, icon = FetchIcons.Send)
                } else Box(
                    Modifier.size(72.dp).clip(CircleShape).border(2.dp, c.text, CircleShape).clickable(enabled = live != null) {
                        if (recording) finish() else if (camera?.start(newFile()) == true) recording = true else { onProblem("Couldn't use the microphone"); onDismiss() }
                    }.semantics { contentDescription = if (recording) "Stop" else "Record" },
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.size(if (recording) 26.dp else 56.dp).clip(if (recording) RoundedCornerShape(7.dp) else CircleShape).background(c.danger)) }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
