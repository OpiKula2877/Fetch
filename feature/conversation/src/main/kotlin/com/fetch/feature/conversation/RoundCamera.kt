package com.fetch.feature.conversation

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.WholeScreen
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.abs

/** Films with the system camera. One take per [open]: afterwards it has to be opened again. */
class RoundCamera(private val context: Context, private val wide: Int = 640, private val tall: Int = 480, private val bits: Int = 650_000, private val onProblem: (String) -> Unit) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("round-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var recorder: MediaRecorder? = null
    private var preview: Surface? = null
    private var target: File? = null
    private var startedAt = 0L
    /** Goes up with every [open], so a camera that opens late doesn't disturb the next one. */
    private var turn = 0
    @Volatile var ready = false; private set
    /** Width to height of what it sees, held upright. */
    @Volatile var ratio = tall.toFloat() / wide; private set
    @Volatile var recording = false; private set

    fun has(front: Boolean) = find(front) != null

    private fun find(front: Boolean): String? = runCatching {
        manager.cameraIdList.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK }
    }.getOrNull()

    @SuppressLint("MissingPermission") // the screen asks first
    @Synchronized
    fun open(texture: SurfaceTexture, file: File, front: Boolean) {
        close()
        val mine = ++turn
        val id = find(front) ?: find(!front) ?: return onProblem("This phone has no camera")
        try {
            val about = manager.getCameraCharacteristics(id)
            val size = about.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(MediaRecorder::class.java)
                ?.minByOrNull { abs(it.width - wide) + abs(it.height - tall) } ?: Size(wide, tall)
            val tilt = about.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            ratio = if (tilt % 180 == 0) size.width.toFloat() / size.height else size.height.toFloat() / size.width
            texture.setDefaultBufferSize(size.width, size.height)
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
            recorder = r
            target = file
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setVideoSize(size.width, size.height)
            r.setVideoFrameRate(30)
            r.setVideoEncodingBitRate(bits)
            r.setAudioSamplingRate(32_000)
            r.setAudioEncodingBitRate(40_000)
            r.setOrientationHint(tilt)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            val screen = Surface(texture).also { preview = it }
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) = synchronized(this@RoundCamera) { if (turn != mine) d.close() else { device = d; begin(d, screen, r.surface) } }
                override fun onDisconnected(d: CameraDevice) { d.close(); lost("Another app took the camera") }
                override fun onError(d: CameraDevice, error: Int) { d.close(); lost("The camera isn't available right now") }
                private fun lost(why: String) { if (turn == mine) { ready = false; onProblem(why) } }
            }, handler)
        } catch (e: Exception) {
            close()
            onProblem("The camera isn't available right now")
        }
    }

    @Suppress("DEPRECATION") // the newer way needs Android 9
    private fun begin(d: CameraDevice, screen: Surface, film: Surface) {
        d.createCaptureSession(listOf(screen, film), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) = synchronized(this@RoundCamera) {
                if (device !== d) return
                session = s
                runCatching { s.setRepeatingRequest(request(d, screen), null, handler); ready = true }.onFailure { onProblem("The camera isn't available right now") }
                Unit
            }
            override fun onConfigureFailed(s: CameraCaptureSession) = onProblem("The camera isn't available right now")
        }, handler)
    }

    private fun request(d: CameraDevice, vararg to: Surface): CaptureRequest =
        d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply { to.forEach(::addTarget); set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) }.build()

    @Synchronized
    fun start(): Boolean {
        val d = device ?: return false
        val s = session ?: return false
        val r = recorder ?: return false
        if (!ready || recording) return false
        return runCatching {
            s.setRepeatingRequest(request(d, preview!!, r.surface), null, handler)
            r.start()
            startedAt = System.currentTimeMillis()
            recording = true
        }.isSuccess
    }

    /** The take and its length, or null when there is nothing worth keeping. */
    @Synchronized
    fun stop(): Pair<File, Long>? {
        if (!recording) return null
        recording = false
        val ms = System.currentTimeMillis() - startedAt
        val f = target
        val ok = runCatching { recorder?.stop() }.isSuccess
        target = null
        close()
        return if (ok && f != null && ms >= 700) f to ms else { f?.delete(); null }
    }

    @Synchronized
    fun close() {
        turn++
        ready = false
        if (recording) { recording = false; runCatching { recorder?.stop() } }
        runCatching { session?.close() }; session = null
        runCatching { device?.close() }; device = null
        recorder?.release(); recorder = null
        preview?.release(); preview = null
        target?.delete(); target = null
    }

    fun quit() { close(); thread.quitSafely() }

    companion object { const val MAX_MS = 60_000L }
}

/** The camera for videos that are seen whole. */
class Reel internal constructor(context: Context, private val newFile: () -> File, private val onProblem: (String) -> Unit) {
    internal val camera = RoundCamera(context, 1280, 720, 6_000_000) { m -> ContextCompat.getMainExecutor(context).execute { onProblem(m) } }
    internal var texture by mutableStateOf<SurfaceTexture?>(null)
    internal var front by mutableStateOf(false)
    var ready by mutableStateOf(false)
        internal set
    /** Width to height of what it sees. */
    var ratio by mutableFloatStateOf(9 / 16f)
        internal set
    val both = camera.has(true) && camera.has(false)
    fun flip() { front = !front }
    fun start(): Boolean = camera.start()
    /** Null when there is nothing worth keeping. */
    fun stop(): File? = camera.stop()?.first
    internal fun open() { val t = texture ?: return; ready = false; camera.open(t, newFile(), front) }
}

/** The camera, or null until it may be used. */
@Composable
fun rememberReel(newFile: () -> File, onProblem: (String) -> Unit): Reel? {
    val context = LocalContext.current
    val needed = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    var allowed by remember { mutableStateOf(needed.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> if (r.values.all { it }) allowed = true else onProblem("Recording a video needs the camera and the microphone. You can allow them in the phone's settings") }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(needed) }
    DisposableEffect(Unit) {
        val activity = context.activity()
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose { if (activity?.isChangingConfigurations == false) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    if (!allowed) return null
    val reel = remember { Reel(context, newFile, onProblem) }
    DisposableEffect(reel) { onDispose { reel.camera.quit() } }
    LaunchedEffect(reel.texture, reel.front) { reel.open(); while (true) { reel.ratio = reel.camera.ratio; reel.ready = reel.camera.ready; delay(60) } }
    // Another app gets the camera while we are away.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (reel.texture != null && !reel.camera.ready && !reel.camera.recording) reel.open() }
    return reel
}

@Composable
fun ReelView(reel: Reel, modifier: Modifier) = AndroidView(
    factory = { ctx ->
        TextureView(ctx).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { reel.texture = t }
                override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) = Unit
                override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { reel.texture = null; reel.camera.close(); return true }
                override fun onSurfaceTextureUpdated(t: SurfaceTexture) = Unit
            }
            keepScreenOn = true
        }
    },
    modifier = modifier,
)

@Composable
fun RoundCameraScreen(newFile: () -> File, onSend: (File, Long) -> Unit, onProblem: (String) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val context = LocalContext.current
    val needed = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    var allowed by remember { mutableStateOf(needed.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) allowed = true else { onProblem("A video message needs the camera and the microphone"); onDismiss() }
    }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(needed) }
    if (!allowed) return
    val camera = remember { RoundCamera(context) { m -> ContextCompat.getMainExecutor(context).execute { onProblem(m); onDismiss() } } }
    var texture by remember { mutableStateOf<SurfaceTexture?>(null) }
    var front by remember { mutableStateOf(true) }
    var recording by remember { mutableStateOf(false) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var take by remember { mutableStateOf<Pair<File, Long>?>(null) }
    DisposableEffect(Unit) { onDispose { camera.quit() } }
    LaunchedEffect(texture, front, take) { val t = texture; if (t != null && take == null) camera.open(t, newFile(), front) }
    fun finish() { if (!recording) return; recording = false; val r = camera.stop(); if (r == null) { onProblem("That was too short"); onDismiss() } else take = r }
    LaunchedEffect(recording) {
        val from = System.currentTimeMillis()
        while (recording) { elapsed = System.currentTimeMillis() - from; if (elapsed >= RoundCamera.MAX_MS) finish(); delay(40) }
        elapsed = 0
    }
    fun leave() { take?.first?.delete(); onDismiss() }
    WholeScreen(::leave) {
        Column(Modifier.fillMaxSize().background(c.bg.copy(alpha = 0.96f)).statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(8.dp)) { IconBtn(FetchIcons.Close, "Close", ::leave, tint = c.text) }
            Spacer(Modifier.weight(1f))
            val side = 300.dp
            Box(Modifier.size(side + 16.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(side).clip(CircleShape).background(c.surface), contentAlignment = Alignment.Center) {
                    val done = take
                    if (done == null) AndroidView(
                        factory = { ctx ->
                            TextureView(ctx).apply {
                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { texture = t }
                                    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) = Unit
                                    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { texture = null; camera.close(); return true }
                                    override fun onSurfaceTextureUpdated(t: SurfaceTexture) = Unit
                                }
                            }
                        },
                        modifier = Modifier.cover(side, 0.75f),
                    ) else {
                        val film = remember(done.first) { FilmState() }
                        Film(done.first, film, Modifier.cover(side, if (film.ratio > 0) film.ratio else 0.75f), loop = true)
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
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(96.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                val done = take
                if (done != null) {
                    FetchButton("Again", { done.first.delete(); take = null }, secondary = true, icon = FetchIcons.Refresh)
                    FetchButton("Send", { onSend(done.first, done.second); onDismiss() }, icon = FetchIcons.Send)
                } else {
                    Spacer(Modifier.size(48.dp))
                    Box(
                        Modifier.size(72.dp).clip(CircleShape).border(2.dp, c.text, CircleShape).clickable {
                            if (recording) finish() else if (camera.start()) recording = true
                        }.semantics { contentDescription = if (recording) "Stop" else "Record" },
                        contentAlignment = Alignment.Center,
                    ) { Box(Modifier.size(if (recording) 26.dp else 56.dp).clip(if (recording) RoundedCornerShape(7.dp) else CircleShape).background(c.danger)) }
                    if (!recording && camera.has(true) && camera.has(false)) IconBtn(FetchIcons.Flip, "Other camera", { front = !front }, tint = c.text, size = 48.dp) else Spacer(Modifier.size(48.dp))
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
