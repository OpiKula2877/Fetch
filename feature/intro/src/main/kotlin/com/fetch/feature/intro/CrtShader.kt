package com.fetch.feature.intro

/** The picture tube, in the shading language Android and Skia share. */
internal const val CRT_AGSL = """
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
