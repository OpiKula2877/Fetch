package com.fetch.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.pow

/**
 * WCAG contrast helpers. [scrimFor] answers "how dark must a black scrim over this
 * background be so text of [text] colour reaches [target]:1". Used wherever the user
 * can pick a background, so text can never become unreadable.
 */
object Contrast {
    fun luminance(c: Color): Float {
        fun ch(v: Float) = if (v <= 0.03928f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
        return 0.2126f * ch(c.red) + 0.7152f * ch(c.green) + 0.0722f * ch(c.blue)
    }

    fun ratio(a: Float, b: Float): Float {
        val hi = maxOf(a, b)
        val lo = minOf(a, b)
        return (hi + 0.05f) / (lo + 0.05f)
    }

    fun ratio(a: Color, b: Color) = ratio(luminance(a), luminance(b))

    /** The lightest surface text and names are drawn on, in any tone. */
    private val SURFACE = Color(0xFF1C1C1E)

    /**
     * [color] lightened just enough to be read on every dark surface. The same step makes it light
     * enough to carry near-black text, so it works as a bubble too.
     */
    fun legible(color: Color, target: Float = 7f): Color {
        var c = color.copy(alpha = 1f)
        var i = 0
        while (ratio(c, SURFACE) < target && i++ < 40) c = lerp(c, Color.White, 0.06f)
        return c
    }

    /**
     * [first] and [second] as somebody picked them, and black or white to write on them. Between them the text can always
     * be read; only two colours too far apart for that move towards each other, as little as it takes.
     */
    fun onto(first: Color, second: Color? = null, target: Float = 4.5f): Triple<Color, Color?, Color> {
        val both = listOfNotNull(first, second)
        val dark = Color(0xFF050505)
        val text = if (both.minOf { ratio(dark, it) } >= both.minOf { ratio(Color.White, it) }) dark else Color.White
        val away = if (text == dark) Color.White else Color.Black
        fun fit(c: Color): Color { var n = c; var i = 0; while (ratio(text, n) < target && i++ < 40) n = lerp(n, away, 0.06f); return n }
        return Triple(fit(first), second?.let(::fit), text)
    }

    /** Alpha of a black scrim (0..1) needed over a background of [bgLuminance]. */
    fun scrimFor(text: Color, bgLuminance: Float, target: Float = 7f): Float {
        val lt = luminance(text)
        if (ratio(lt, bgLuminance) >= target) return 0f
        // Black scrim multiplies luminance (approximately, in linear space).
        val wanted = (lt + 0.05f) / target - 0.05f
        if (wanted <= 0f) return 1f
        return (1f - wanted / bgLuminance).coerceIn(0f, 1f)
    }
}
