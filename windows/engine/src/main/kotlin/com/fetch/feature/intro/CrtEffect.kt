package com.fetch.feature.intro

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

/** CRT feel without a tube, with the very shader the phone uses. */
internal fun Modifier.crt(time: () -> Long, glitch: () -> Float): Modifier {
    val shader = RuntimeShaderBuilder(EFFECT)
    return graphicsLayer {
        shader.uniform("size", size.width, size.height)
        shader.uniform("time", time() / 1000f)
        shader.uniform("glitch", glitch())
        shader.uniform("density", density)
        renderEffect = ImageFilter.makeRuntimeShader(shader, "content", null).asComposeRenderEffect()
    }
}

private val EFFECT by lazy { RuntimeEffect.makeForShader(CRT_AGSL) }
