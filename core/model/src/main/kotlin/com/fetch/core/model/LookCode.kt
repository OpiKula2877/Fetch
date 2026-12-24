package com.fetch.core.model

/**
 * How the app looks, as a short line of text to hand to somebody:
 * `fetch-look:<accent>-<second colour>-<tone, bubbles, density, grain, lines>-<background>~<scene>`.
 * Versions before 1.2 stop reading at the `~`; codes from them have no scene and leave ours alone.
 */
data class LookCode(
    val accent: Long, val accent2: Long, val tone: Tone, val bubbles: BubbleStyle, val density: Density,
    val grain: Boolean, val lines: Boolean, /** One of the drawn backgrounds; photos stay at home. */ val background: String?,
    /** What moves behind the app. */ val scene: String? = null,
) {
    fun write(): String = PREFIX + listOf(
        hex(accent), if (accent2 == 0L) "0" else hex(accent2),
        "${tone.ordinal}${bubbles.ordinal}${density.ordinal}${if (grain) 1 else 0}${if (lines) 1 else 0}", background ?: "none",
    ).joinToString("-") + (scene?.let { "~$it" } ?: "")

    fun on(s: AppSettings) = s.copy(accent = accent, accent2 = accent2, tone = tone, bubbleStyle = bubbles, density = density, grain = grain, crtEffect = lines, globalChatBackground = background?.let { "$PRESET$it" }, scene = scene ?: s.scene)

    companion object {
        const val PREFIX = "fetch-look:"
        private const val PRESET = "preset:"
        private val SHAPE = Regex("""fetch-look:([0-9a-f]{6})-(0|[0-9a-f]{6})-([0-9]{5})-([a-z]{2,12})(?:~([a-z]{2,12}))?""", RegexOption.IGNORE_CASE)

        private fun hex(colour: Long) = "%06x".format(java.util.Locale.ROOT, colour and 0xFFFFFF)

        fun of(s: AppSettings) = LookCode(
            s.accent, s.accent2, s.tone, s.bubbleStyle, s.density, s.grain, s.crtEffect,
            s.globalChatBackground?.takeIf { it.startsWith(PRESET) }?.removePrefix(PRESET), s.scene,
        )

        /** Finds a code anywhere in [text], so a whole pasted message works too. Null when there is none or it makes no sense. */
        fun read(text: String): LookCode? {
            val (a, b, flags, bg, scene) = SHAPE.find(text)?.destructured ?: return null
            fun colour(h: String) = 0xFF000000L or h.toLong(16)
            return LookCode(
                colour(a), if (b == "0") 0 else colour(b),
                Tone.entries.getOrNull(flags[0] - '0') ?: return null, BubbleStyle.entries.getOrNull(flags[1] - '0') ?: return null,
                Density.entries.getOrNull(flags[2] - '0') ?: return null, flags[3] == '1', flags[4] == '1', bg.lowercase().takeIf { it != "none" }, scene.lowercase().ifEmpty { null },
            )
        }
    }
}
