package com.fetch.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceTest {
    private val mb = 1_000_000L

    @Test fun `it says how long the rest takes, by the speed of the last seconds`() {
        val p = Pace()
        assertNull("nothing to go by yet", p.left(0, 142 * mb, 0))
        assertNull(p.left(1 * mb, 142 * mb, 1_000))
        for (s in 2..10) p.left(s * mb, 142 * mb, s * 1_000L)
        assertEquals("about 3 min left", p.left(11 * mb, 142 * mb, 11_000))
        // Ten times as fast from now on: the slow start is soon forgotten.
        for (s in 1..5) p.left((11 + s * 10) * mb, 142 * mb, 11_000 + s * 1_000L)
        assertEquals("less than a minute left", p.left(71 * mb, 142 * mb, 17_000))
    }

    @Test fun `a connection that hangs is said, and forgotten once it goes on`() {
        val p = Pace()
        for (s in 0..5) p.left(s * mb, 142 * mb, s * 1_000L)
        for (s in 6..25) p.left(5 * mb, 142 * mb, s * 1_000L)
        assertEquals("waiting for the connection", p.left(5 * mb, 142 * mb, 26_000))
        assertTrue(p.left(6 * mb, 142 * mb, 27_000)!!.startsWith("about "))
        assertNull("begun anew", p.left(0, 142 * mb, 28_000))
    }

    @Test fun `words and numbers`() {
        assertEquals("about 2 h left", Pace().run { left(0, 142 * mb, 0); left(100_000, 142 * mb, 5_000) })
        assertEquals("99 %", percent(1f)); assertEquals("43 %", percent(0.439f))
        assertEquals("61.4 of 142.6 MB", megabytes(61_400_000, 142_644_224))
    }
}
