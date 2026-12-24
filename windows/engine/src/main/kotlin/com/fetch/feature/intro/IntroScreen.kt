package com.fetch.feature.intro

import android.graphics.Typeface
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
import com.fetch.core.model.IntroLength
import com.fetch.windows.Win

/**
 * The launch sequence, filling the window. Plays [length] once, then calls [onFinished]. A click skips to a short
 * fade. With Windows' animations turned off, or [IntroLength.OFF], it finishes at once.
 */
@Composable
fun IntroScreen(length: IntroLength, sound: Boolean, vibration: Boolean, onFinished: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val finish by rememberUpdatedState(onFinished)
    if (length == IntroLength.OFF || !Win.animations()) {
        LaunchedEffect(Unit) { finish() }
        return
    }
    val tl = remember(length) { if (length == IntroLength.FULL) Timeline.FULL else Timeline.SHORT }
    val density = LocalDensity.current.density
    val renderer = remember { IntroRenderer(Typeface.resource("font/geist_mono.ttf"), density) }
    val player = remember { if (sound) IntroSound(context) else null }
    var elapsed by remember { mutableLongStateOf(0L) }
    var skipAt by remember { mutableLongStateOf(-1L) }

    LaunchedEffect(tl) {
        player?.play(tl)
        val start = withFrameNanos { it }
        while (true) {
            elapsed = (withFrameNanos { it } - start) / 1_000_000
            if (elapsed >= if (skipAt >= 0) skipAt + SKIP_FADE else tl.end) break
        }
        finish()
    }
    DisposableEffect(Unit) { onDispose { player?.release() } }

    Box(
        modifier
            .fillMaxSize()
            .testTag("intro")
            .semantics { contentDescription = "Fetch intro. Click to skip." }
            .graphicsLayer {
                alpha = if (skipAt >= 0) 1f - ((elapsed - skipAt).toFloat() / SKIP_FADE).coerceIn(0f, 1f)
                else 1f - ((elapsed - tl.fadeStart).toFloat() / (tl.end - tl.fadeStart)).coerceIn(0f, 1f)
            }
            .background(Color.Black)
            .pointerInput(Unit) { detectTapGestures { if (skipAt < 0) { skipAt = elapsed; player?.stop() } } },
    ) {
        Canvas(Modifier.fillMaxSize().crt(time = { elapsed }, glitch = { renderer.glitch(elapsed, tl) })) {
            drawIntoCanvas { renderer.draw(android.graphics.Canvas(it.nativeCanvas), size.width, size.height, elapsed, tl, skipping = skipAt >= 0) }
        }
    }
}

private const val SKIP_FADE = 220L
