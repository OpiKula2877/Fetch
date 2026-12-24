package com.fetch.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.fetch.core.model.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContrastTest {
    @Test fun text_canBeReadOnAnyPairOfColours_andOneColourIsLeftAlone() {
        val some = listOf(0xFF000000, 0xFFFFFFFF, 0xFF0000FF, 0xFFFFFF00, 0xFFFF0000, 0xFF00FF00, 0xFF777777, 0xFF3A1D78, 0xFFE8A0B0).map { Color(it) }
        some.forEach { a ->
            assertEquals(a, Contrast.onto(a).first)
            (some + null).forEach { b ->
                val (x, y, text) = Contrast.onto(a, b)
                listOfNotNull(x, y).forEach { assertTrue("$a $b: ${Contrast.ratio(text, it)}", Contrast.ratio(text, it) >= 4.5f) }
            }
        }
    }

    private val black = Color(0xFF000000)
    private val palette = FetchColors()

    @Test fun whiteOnBlackIs21() = assertEquals(21f, Contrast.ratio(Color.White, black), 0.01f)

    @Test fun textColoursMeetAaaOnEverySurface() {
        listOf(palette.bg, palette.raised, palette.surface, palette.surfaceHigh).forEach { bg ->
            assertTrue("text on $bg", Contrast.ratio(palette.text, bg) >= 7f)
            assertTrue("secondary on $bg", Contrast.ratio(palette.textSecondary, bg) >= 7f)
            assertTrue("muted on $bg", Contrast.ratio(palette.textMuted, bg) >= 4.5f)
        }
    }

    @Test fun invertedBubbleTextIsReadable() =
        assertTrue(Contrast.ratio(palette.onAccent, palette.accent) >= 7f)

    @Test fun scrimIsZeroWhenAlreadyDark() = assertEquals(0f, Contrast.scrimFor(palette.text, 0.01f), 0f)

    @Test fun scrimOverWhiteBackgroundRestoresContrast() {
        val alpha = Contrast.scrimFor(palette.text, bgLuminance = 1f)
        val after = 1f * (1f - alpha)
        assertTrue("alpha=$alpha", alpha in 0.5f..1f)
        assertTrue(Contrast.ratio(Contrast.luminance(palette.text), after) >= 6.99f)
    }

    @Test fun scrimForMidGreyBackground() {
        val lum = Contrast.luminance(Color(0xFF808080))
        val alpha = Contrast.scrimFor(palette.text, lum)
        assertTrue(Contrast.ratio(Contrast.luminance(palette.text), lum * (1f - alpha)) >= 6.99f)
    }

    /** Every colour the mixer can produce, and some it can't. */
    private val any = (0 until 360 step 15).flatMap { h -> listOf(0.02f, 0.3f, 0.6f, 1f).flatMap { s -> listOf(0f, 0.4f, 1f).map { v -> Color.hsv(h.toFloat(), s, v) } } }

    @Test fun anyChosenColourIsReadableAsTextInEveryTone() = Tone.entries.forEach { tone ->
        val p = toneColors(tone)
        any.forEach { c -> listOf(p.bg, p.raised, p.surface, p.surfaceHigh).forEach { bg -> assertTrue("$c on $bg", Contrast.ratio(Contrast.legible(c), bg) >= 6.9f) } }
    }

    @Test fun textStaysReadableAllAlongATwoColourBubble() = any.forEach { a ->
        any.filterIndexed { i, _ -> i % 5 == 0 }.forEach { b ->
            val p = FetchColors().accented(a, b)
            listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEach { t -> assertTrue("$a to $b at $t", Contrast.ratio(p.onAccent, lerp(p.accent, p.accent2!!, t)) >= 7f) }
        }
    }

    @Test fun greysMeetAaaInEveryTone() = Tone.entries.forEach { tone ->
        val p = toneColors(tone)
        listOf(p.bg, p.raised, p.surface, p.surfaceHigh).forEach { bg ->
            assertTrue("text in $tone", Contrast.ratio(p.text, bg) >= 7f)
            assertTrue("secondary in $tone", Contrast.ratio(p.textSecondary, bg) >= 7f)
            assertTrue("muted in $tone", Contrast.ratio(p.textMuted, bg) >= 4.5f)
        }
    }

    @Test fun movingPicturesLoopOrBounce() {
        assertEquals(listOf(0, 1, 2, 0, 1), (0..4).map { Motion.frameAt(it * 100L, 3, 100, bounce = false) })
        assertEquals(listOf(0, 1, 2, 1, 0, 1), (0..5).map { Motion.frameAt(it * 100L, 3, 100, bounce = true) })
    }
}
