package com.fetch.feature.intro

/** Every moment of the intro, in ms. Visuals and the synthesized sound read the same table. */
internal data class Timeline(
    val crtEnd: Long,
    val logStart: Long,
    val logEnd: Long,
    val skullStart: Long,
    val laughStart: Long,
    val laughEnd: Long,
    val laughs: Int,
    val collapseStart: Long,
    val wordStart: Long,
    val fadeStart: Long,
    val end: Long,
    val glitches: List<LongRange>,
) {
    val hasLog get() = logEnd > logStart

    /** Jaw opening 0..1 at time t. Each laugh is a quick open, a held gape, a snap shut. */
    fun jaw(t: Long): Float {
        if (t < laughStart || t > laughEnd) return 0f
        val period = (laughEnd - laughStart).toFloat() / laughs
        val p = ((t - laughStart) % period.toLong()) / period
        return when {
            p < 0.25f -> p / 0.25f
            p < 0.55f -> 1f
            p < 0.75f -> 1f - (p - 0.55f) / 0.2f
            else -> 0f
        }
    }

    /** Start times of each "ha", for the sound. */
    fun laughTimes(): List<Long> {
        val period = (laughEnd - laughStart) / laughs
        return List(laughs) { laughStart + it * period }
    }

    companion object {
        /** Static, boot log, the skull slams in, laughs three times, punches into the lens, wordmark. */
        val FULL = Timeline(
            crtEnd = 320,
            logStart = 320,
            logEnd = 1260,
            skullStart = 1300,
            laughStart = 1680,
            laughEnd = 2700,
            laughs = 3,
            collapseStart = 2860,
            wordStart = 3080,
            fadeStart = 3680,
            end = 3920,
            glitches = listOf(1290L..1430L, 1960L..2020L, 2330L..2390L, 2840L..3080L),
        )
        /** Warm start: the skull, one laugh, the punch, the wordmark. */
        val SHORT = Timeline(
            crtEnd = 0,
            logStart = 0,
            logEnd = 0,
            skullStart = 0,
            laughStart = 240,
            laughEnd = 620,
            laughs = 1,
            collapseStart = 680,
            wordStart = 860,
            fadeStart = 1240,
            end = 1440,
            glitches = listOf(0L..130L, 660L..860L),
        )
    }
}

internal fun hash(a: Int, b: Int = 0): Float {
    var h = a * 374761393 + b * 668265263
    h = (h xor (h ushr 13)) * 1274126177
    h = h xor (h ushr 16)
    return (h and 0xFFFFFF) / 16777215f
}
