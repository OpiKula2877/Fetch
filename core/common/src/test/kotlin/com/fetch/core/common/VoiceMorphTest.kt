package com.fetch.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class VoiceMorphTest {
    private val rate = 32_000
    private fun tone(hz: Double, seconds: Double = 1.0) = ShortArray((rate * seconds).toInt()) { (sin(2 * PI * hz * it / rate) * 12_000).toInt().toShort() }

    /** Strength of one frequency. */
    private fun power(s: ShortArray, hz: Double): Double {
        var re = 0.0; var im = 0.0
        for (i in s.indices) { val a = 2 * PI * hz * i / rate; re += s[i] * kotlin.math.cos(a); im += s[i] * sin(a) }
        return (re * re + im * im) / s.size
    }
    private fun loudest(s: ShortArray) = (60..700 step 2).maxBy { power(s, it.toDouble()) }

    @Test fun plainIsUntouched() { val t = tone(200.0); assertSame(t, VoiceMorph.NONE.apply(t, rate)) }

    @Test fun deepAndHighMoveTheNoteAndKeepTheLength() {
        val t = tone(220.0)
        val deep = VoiceMorph.DEEP.apply(t, rate); val high = VoiceMorph.HIGH.apply(t, rate)
        assertEquals(t.size, deep.size); assertEquals(t.size, high.size)
        assertTrue("deep ${loudest(deep)}", abs(loudest(deep) - 158) < 22)
        assertTrue("high ${loudest(high)}", abs(loudest(high) - 341) < 22)
    }

    @Test fun radioDropsTheBass() {
        val low = VoiceMorph.RADIO.apply(ShortArray(rate) { i -> (tone100[i] + tone1000[i]).toShort() }, rate)
        assertTrue(power(low, 1000.0) > power(low, 100.0) * 20)
    }
    private val tone100 = tone(100.0); private val tone1000 = tone(1000.0)

    @Test fun echoComesBackAfterTheVoiceStops() {
        val out = VoiceMorph.ECHO.apply(tone(300.0, 0.3), rate)
        val after = out.drop((rate * 0.46).toInt()).take(rate / 20)
        assertTrue(after.maxOf { abs(it.toInt()) } > 1_000)
    }

    @Test fun nothingClipsOrGoesSilent() {
        val loud = ShortArray(rate) { (sin(2 * PI * 180 * it / rate) * 32_000).toInt().toShort() }
        VoiceMorph.entries.forEach { m ->
            val peak = m.apply(loud, rate).maxOf { abs(it.toInt()) }
            assertTrue("$m $peak", peak in 20_000..32_767)
            assertEquals(0, m.apply(ShortArray(0), rate).size)
        }
    }
}
