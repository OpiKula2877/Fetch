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

private const val CRT_AGSL = """
uniform shader content;
uniform float2 size;
uniform float time;
uniform float glitch;
uniform float density;

float rnd(float x) { return fract(sin(x * 91.345) * 47453.5453); }

half4 main(float2 p) {
    // Flat and edge to edge: no tube curvature, so nothing is cropped at the corners.
    float2 c = p / size - 0.5;
    float r2 = dot(c, c);
    float2 q = p;

    float band = floor(q.y / (5.0 * density));
    float tick = floor(time * 24.0);
    float n = rnd(band + tick * 13.7);
    float shift = n > 1.0 - glitch * 0.3 ? (rnd(band * 3.1 + tick) - 0.5) * 36.0 * density * glitch : 0.0;
    float ab = (0.6 + glitch * 3.5) * density;

    half4 col;
    col.r = content.eval(q + float2(shift + ab, 0.0)).r;
    col.g = content.eval(q + float2(shift, 0.0)).g;
    col.b = content.eval(q + float2(shift - ab, 0.0)).b;
    col.a = 1.0;

    float line = 0.84 + 0.16 * sin(q.y * 3.14159 / (1.5 * density));
    col.rgb *= half(line);
    col.rgb *= half(1.0 - 0.35 * r2);
    col.rgb *= half(0.975 + 0.025 * sin(time * 110.0));
    return col;
}
"""
