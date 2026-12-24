package com.fetch.feature.intro

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import com.fetch.core.designsystem.scanlines

/**
 * CRT feel without a tube: per-channel aberration, line tearing driven by the glitch
 * amount, scanlines and a faint vignette, all edge to edge. AGSL on Android 13+,
 * scanlines only below.
 */
internal fun Modifier.crt(time: () -> Long, glitch: () -> Float): Modifier =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) crtShader(time, glitch) else scanlines(alpha = 0.22f)

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun Modifier.crtShader(time: () -> Long, glitch: () -> Float): Modifier {
    val shader = RuntimeShader(CRT_AGSL)
    return graphicsLayer {
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("time", time() / 1000f)
        shader.setFloatUniform("glitch", glitch())
        shader.setFloatUniform("density", density)
        renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }
}
