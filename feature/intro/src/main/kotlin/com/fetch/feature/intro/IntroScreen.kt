package com.fetch.feature.intro

import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalView
import android.content.ContextWrapper
import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.core.content.res.ResourcesCompat
import com.fetch.core.model.IntroLength
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.R as DesignR

/**
 * The launch sequence. Plays [length] once, then calls [onFinished]. A tap skips to a
 * short fade. With system animations turned off, or [IntroLength.OFF], it finishes at once.
 */
@Composable
fun IntroScreen(
    length: IntroLength,
    sound: Boolean,
    vibration: Boolean,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val finish by rememberUpdatedState(onFinished)
    if (length == IntroLength.OFF || animationsDisabled(context)) {
        LaunchedEffect(Unit) { finish() }
        return
    }
    val tl = remember(length) { if (length == IntroLength.FULL) Timeline.FULL else Timeline.SHORT }
    val density = LocalDensity.current.density
    val renderer = remember {
        val face = runCatching { ResourcesCompat.getFont(context, DesignR.font.geist_mono) }.getOrNull() ?: Typeface.MONOSPACE
        IntroRenderer(face, density)
    }
    val player = remember { if (sound) IntroSound(context.applicationContext) else null }
    val haptics = remember { if (vibration) IntroHaptics(context.applicationContext) else null }
    var elapsed by remember { mutableLongStateOf(0L) }
    var skipAt by remember { mutableLongStateOf(-1L) }

    LaunchedEffect(tl) {
        player?.play(tl)
        val start = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            elapsed = (now - start) / 1_000_000
            if (skipAt < 0) haptics?.onFrame(elapsed, tl)
            val endAt = if (skipAt >= 0) skipAt + SKIP_FADE else tl.end
            if (elapsed >= endAt) break
        }
        finish()
    }
    DisposableEffect(Unit) { onDispose { player?.release(); haptics?.stop() } }
    ImmersiveWhileShown()

    Box(
        modifier
            .fillMaxSize()
            .testTag("intro")
            .semantics { contentDescription = "Fetch intro. ${Device.TAP} to skip." }
            .graphicsLayer {
                alpha = if (skipAt >= 0) {
                    1f - ((elapsed - skipAt).toFloat() / SKIP_FADE).coerceIn(0f, 1f)
                } else {
                    1f - ((elapsed - tl.fadeStart).toFloat() / (tl.end - tl.fadeStart)).coerceIn(0f, 1f)
                }
            }
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures {
                    if (skipAt < 0) {
                        skipAt = elapsed
                        player?.stop()
                        haptics?.stop()
                    }
                }
            },
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .crt(time = { elapsed }, glitch = { renderer.glitch(elapsed, tl) }),
        ) {
            drawIntoCanvas { renderer.draw(it.nativeCanvas, size.width, size.height, elapsed, tl, skipping = skipAt >= 0) }
        }
    }
}

private const val SKIP_FADE = 220L

private fun animationsDisabled(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** Hides the status and navigation bars while the intro plays, so it owns the whole screen. */
@Composable
private fun ImmersiveWhileShown() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            // The clock stays away, see putClockAway.
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            controller?.show(WindowInsetsCompat.Type.navigationBars())
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
