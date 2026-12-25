package com.fetch.feature.stories

/**
 * What a filter does to every colour of a photo: five numbers for each of red, green, blue and see-through, the last of
 * them added as it is (0..255). The graphics chip does the work, so it costs nothing to try them all.
 */
class Tint(val m: FloatArray) {
    /** First this one, then [next]. */
    fun then(next: Tint): Tint = Tint(FloatArray(20) { i ->
        val row = i / 5; val col = i % 5
        var v = 0f
        for (k in 0 until 4) v += next.m[row * 5 + k] * m[k * 5 + col]
        if (col == 4) v + next.m[row * 5 + 4] else v
    })

    /** [k] of it, from nothing (0) to all (1). */
    fun part(k: Float): Tint = Tint(FloatArray(20) { NONE.m[it] + (m[it] - NONE.m[it]) * k })

    /** The colour [argb] after it. */
    fun of(argb: Int): Int {
        val c = floatArrayOf((argb shr 16 and 255).toFloat(), (argb shr 8 and 255).toFloat(), (argb and 255).toFloat(), 255f)
        fun row(r: Int): Int { var v = m[r * 5 + 4]; for (k in 0 until 4) v += m[r * 5 + k] * c[k]; return v.coerceIn(0f, 255f).toInt() }
        return (0xFF shl 24) or (row(0) shl 16) or (row(1) shl 8) or row(2)
    }

    companion object {
        val NONE = Tint(FloatArray(20) { if (it % 6 == 0) 1f else 0f })

        /** 0 is black and white, 1 as it was, more is louder. */
        fun colour(s: Float): Tint {
            val r = 0.213f * (1 - s); val g = 0.715f * (1 - s); val b = 0.072f * (1 - s)
            return Tint(floatArrayOf(r + s, g, b, 0f, 0f, r, g + s, b, 0f, 0f, r, g, b + s, 0f, 0f, 0f, 0f, 0f, 1f, 0f))
        }

        /** Darker shadows and brighter lights around the middle; [light] moves all of it. */
        fun contrast(k: Float, light: Float = 0f): Tint { val o = 127.5f * (1 - k) + light; return scale(k, k, k, o, o, o) }

        fun scale(r: Float, g: Float, b: Float, plusR: Float = 0f, plusG: Float = 0f, plusB: Float = 0f): Tint =
            Tint(floatArrayOf(r, 0f, 0f, 0f, plusR, 0f, g, 0f, 0f, plusG, 0f, 0f, b, 0f, plusB, 0f, 0f, 0f, 1f, 0f))
    }
}

enum class Filter(val label: String, val tint: Tint, /** How dark the corners get. */ val corners: Float = 0f) {
    NONE("None", Tint.NONE),
    NOIR("Noir", Tint.colour(0f).then(Tint.contrast(1.45f, -8f)), 0.55f),
    SILVER("Silver", Tint.colour(0f).then(Tint.contrast(0.92f, 10f))),
    EMBER("Ember", Tint.colour(1.1f).then(Tint.scale(1.12f, 1f, 0.82f, 8f, 0f, -6f)), 0.2f),
    FROST("Frost", Tint.colour(0.85f).then(Tint.scale(0.9f, 1f, 1.14f, 0f, 4f, 12f))),
    FADED("Faded", Tint.colour(0.72f).then(Tint.scale(0.84f, 0.84f, 0.84f, 30f, 27f, 26f))),
    DUSK("Dusk", Tint.colour(0.95f).then(Tint.scale(1.06f, 0.88f, 1.02f, 6f, 0f, 26f)), 0.3f),
    FILM("Film", Tint.colour(0.88f).then(Tint.contrast(1.1f)).then(Tint.scale(1.02f, 0.99f, 0.88f, 12f, 8f, 14f)), 0.35f),
    MOSS("Moss", Tint.colour(0.8f).then(Tint.scale(0.92f, 1.04f, 0.84f, 2f, 6f, 4f)), 0.15f),
    NEON("Neon", Tint.colour(1.55f).then(Tint.contrast(1.14f))),
    NIGHT("Night", Tint.colour(0.55f).then(Tint.scale(0.6f, 0.74f, 1.02f, 0f, 2f, 14f)), 0.6f),
    RUST("Rust", Tint.colour(0.1f).then(Tint.scale(1.08f, 0.9f, 0.7f, 14f, 4f, 0f)), 0.25f),
}
