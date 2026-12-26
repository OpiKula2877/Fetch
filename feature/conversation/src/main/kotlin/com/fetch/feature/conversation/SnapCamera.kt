package com.fetch.feature.conversation

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

/** The phone's camera for single photos. The Windows version has its own copy of this file. */
class Lens internal constructor(private val context: Context) {
    internal val controller = LifecycleCameraController(context).apply {
        setEnabledUseCases(CameraController.IMAGE_CAPTURE)
        imageCaptureMode = ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
        previewResolutionSelector = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
        // A little more than is sent. The full size of a sensor would only cost time and memory.
        imageCaptureResolutionSelector = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy(Size(2048, 1536), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
    }
    var ready by mutableStateOf(false); internal set
    /** Whether there is one on each side. */
    var both by mutableStateOf(false); internal set
    var hasFlash by mutableStateOf(false); internal set
    var flash by mutableStateOf(false); private set
    /** Width to height of what it sees. */
    val ratio = 3 / 4f

    fun flip() {
        ready = false
        controller.cameraSelector = if (controller.cameraSelector == CameraSelector.DEFAULT_BACK_CAMERA) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
    }

    fun light() {
        flash = !flash
        controller.imageCaptureFlashMode = if (flash) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
    }

    /** False when nothing came of it. */
    suspend fun take(into: File): Boolean = suspendCancellableCoroutine { go ->
        // Others see the front camera's photo the way they see the person, not as in a mirror.
        val out = ImageCapture.OutputFileOptions.Builder(into).setMetadata(ImageCapture.Metadata().apply { isReversedHorizontal = false }).build()
        runCatching {
            controller.takePicture(out, ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) { if (go.isActive) go.resume(true) else into.delete() }
                override fun onError(e: ImageCaptureException) { into.delete(); if (go.isActive) go.resume(false) }
            })
        }.onFailure { go.resume(false) }
    }
}

/** The camera, or null until it may be used. */
@Composable
fun rememberLens(onProblem: (String) -> Unit): Lens? {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) allowed = true else onProblem("Taking a photo needs the camera. You can allow it in the phone's settings") }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    // The buttons stay where they are, like in any camera. The photo itself still knows how the phone was held.
    DisposableEffect(Unit) {
        val activity = context.activity()
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose { if (activity?.isChangingConfigurations == false) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    if (!allowed) return null
    val lens = remember { Lens(context) }
    DisposableEffect(lens, owner) { lens.controller.bindToLifecycle(owner); onDispose { lens.controller.unbind() } }
    LaunchedEffect(lens) {
        val c = lens.controller
        while (!c.initializationFuture.isDone) delay(30)
        val back = runCatching { c.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(false)
        val front = runCatching { c.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false)
        if (!back && !front) return@LaunchedEffect onProblem("This phone has no camera")
        lens.both = back && front
        if (!back) c.cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA
        var broken = 0
        while (true) {
            val state = c.cameraInfo?.cameraState?.value
            lens.ready = state?.type == CameraState.Type.OPEN && state.error == null
            lens.hasFlash = c.cameraInfo?.hasFlashUnit() == true
            // It tries again by itself for a while, for instance when another app is just letting go of it.
            broken = if (state?.error != null) broken + 1 else 0
            if (broken > 25) return@LaunchedEffect onProblem("The camera isn't available right now")
            delay(120)
        }
    }
    return lens
}

internal fun Context.activity(): Activity? = generateSequence(this) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()

/** What the camera sees. Two fingers zoom and a touch focuses. */
@Composable
fun LensView(lens: Lens, modifier: Modifier) = AndroidView(
    factory = { ctx ->
        PreviewView(ctx).apply {
            // Drawn like everything else, so that it can have round corners.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            controller = lens.controller
        }
    },
    modifier = modifier,
    onRelease = { it.controller = null },
)
