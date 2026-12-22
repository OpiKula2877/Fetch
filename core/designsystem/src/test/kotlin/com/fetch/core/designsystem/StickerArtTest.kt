package com.fetch.core.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerArtTest {
    private val white = 0xFFFFFFFF.toInt()
    private val red = 0xFFD02020.toInt()

    /** A red ring on white. The hole inside can't be reached from the edge. */
    private fun ring(size: Int, paper: (Int) -> Int) = IntArray(size * size) { i ->
        val dx = i % size - size / 2
        val dy = i / size - size / 2
        val r = dx * dx + dy * dy
        if (r in 36..100) red else paper(i)
    }

    @Test fun plainBackgroundGoes_andTheHoleStays() {
        val n = 32
        val bg = StickerArt.background(ring(n) { white }, n, n, 0.2f)
        assertTrue(bg[0] && bg[n - 1] && bg[n * n - 1])
        assertFalse(bg[(n / 2) * n + n / 2 + 8])
        assertFalse("inside of the ring", bg[(n / 2) * n + n / 2])
    }

    @Test fun shadedPaperIsStillPaper() {
        val n = 32
        val bg = StickerArt.background(ring(n) { i -> val v = 225 + i / n / 2; (0xff shl 24) or (v shl 16) or (v shl 8) or v }, n, n, 0.2f)
        assertEquals("only the ring and its inside are left", 32 * 32 - bg.count { it }, ring(n) { white }.indices.count { i -> val dx = i % n - 16; val dy = i / n - 16; dx * dx + dy * dy <= 100 })
    }

    @Test fun aBlackThingOnAClearBackgroundStays() {
        val n = 24
        val bg = StickerArt.background(IntArray(n * n) { i -> if (i % n in 6..17 && i / n in 6..23) 0xff000000.toInt() else 0 }, n, n, 0.4f)
        assertEquals(n * n - 12 * 18, bg.count { it })
    }

    @Test fun nothingIsCutFromAPictureWithoutABackground() {
        val n = 24
        val r = java.util.Random(4)
        val bg = StickerArt.background(IntArray(n * n) { 0xff000000.toInt() or r.nextInt(0xffffff) }, n, n, 0f)
        assertTrue(bg.count { it } < n * n / 4)
    }

    @Test fun clocks() {
        assertEquals("00:05", digits(5_000))
        assertEquals("00:01", digits(1))
        assertEquals("01:00:00", digits(3_600_000))
        assertEquals("6d 00:00:00", digits(6 * 86_400_000L))
        assertEquals("00:00", digits(-5))
    }
}
