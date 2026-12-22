package com.fetch.feature.intro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkullMaskTest {
    private val cells = SkullMask.cells

    @Test fun isMirrorSymmetric() {
        for (r in 0 until SkullMask.ROWS) for (c in 0 until SkullMask.COLS / 2) {
            assertEquals("row $r col $c", cells[r][c], cells[r][SkullMask.COLS - 1 - c])
        }
    }

    @Test fun hasHollowEyesAndASeparateJaw() {
        val r = SkullMask.EYE_ROW.toInt()
        assertEquals(SkullMask.EMPTY, cells[r][SkullMask.EYE_COL_L.toInt()])
        assertEquals(SkullMask.EMPTY, cells[r][SkullMask.EYE_COL_R.toInt()])
        // Bone between the eyes, and the jaw only below the grin.
        assertEquals(SkullMask.HEAD, cells[r - 4][SkullMask.COLS / 2])
        cells.forEachIndexed { row, line ->
            if (SkullMask.JAW in line) assertTrue("jaw at row $row", row > SkullMask.MOUTH_ROW)
        }
        assertTrue(cells.last().any { it == SkullMask.JAW })
    }

    @Test fun fillsTheGridWithoutTouchingItsEdgesTooMuch() {
        val filled = cells.sumOf { line -> line.count { it != SkullMask.EMPTY } }
        val share = filled.toFloat() / (SkullMask.ROWS * SkullMask.COLS)
        assertTrue("skull covers $share of its grid", share in 0.5f..0.8f)
    }

    @Test fun jawTimingStaysInRange() {
        for (tl in listOf(Timeline.FULL, Timeline.SHORT)) {
            for (t in 0L..tl.end step 7) assertTrue(tl.jaw(t) in 0f..1f)
            assertEquals(0f, tl.jaw(tl.laughStart - 1))
            assertTrue(tl.collapseStart < tl.wordStart && tl.wordStart < tl.fadeStart && tl.fadeStart < tl.end)
        }
    }

    @Test fun soundIsTheLengthOfTheIntro() {
        val pcm = IntroSound.synthesize(Timeline.SHORT, 0.5f)
        assertEquals((Timeline.SHORT.end * IntroSound.RATE / 1000).toInt(), pcm.size)
        assertTrue(pcm.any { it.toInt() != 0 })
    }

    @Test fun buzzesExactlyWhenTheMouthOpens() {
        for (tl in listOf(Timeline.FULL, Timeline.SHORT)) {
            assertEquals(0, IntroHaptics.dueLaughs(tl.laughStart - 1, tl))
            tl.laughTimes().forEachIndexed { i, t ->
                assertEquals(i + 1, IntroHaptics.dueLaughs(t, tl))
                assertTrue("mouth opens at $t", tl.jaw(t + 40) > 0f)
            }
            assertEquals(tl.laughs, IntroHaptics.dueLaughs(tl.end, tl))
            // One buzz ends before the next laugh starts, so they read as separate hits.
            val period = (tl.laughEnd - tl.laughStart) / tl.laughs
            assertTrue(IntroHaptics.TIMINGS.sum() < period * 0.75)
            assertEquals(IntroHaptics.TIMINGS.size, IntroHaptics.AMPLITUDES.size)
        }
    }

    @Test fun printSkull() {
        println(cells.joinToString("\n") { line -> line.joinToString("") { " #J"[it].toString() } })
    }
}
