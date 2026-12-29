package com.fetch.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RankTest {
    @Test fun `a rank comes on its day and not before`() {
        assertNull(Rank.of(19, Rank.HIGHEST))
        assertEquals(Rank.PHOTOGRAPHER, Rank.of(20, Rank.HIGHEST))
        assertEquals(Rank.PHOTOGRAPHER, Rank.of(49, Rank.HIGHEST))
        assertEquals(Rank.ETERNAL, Rank.of(5_000, Rank.HIGHEST))
    }

    @Test fun `one of the lower ones can be worn`() = assertEquals(Rank.ARTIST, Rank.of(400, 50))

    @Test fun `nobody wears what they haven't earned`() {
        assertEquals(Rank.ARTIST, Rank.of(60, 1000))
        assertNull(Rank.of(3, 1000))
        assertEquals(Rank.CENTURION, Rank.of(100, 12345))
    }

    @Test fun `hidden stays hidden`() = assertNull(Rank.of(1000, Rank.HIDDEN))

    @Test fun `they go up, and no two share a day`() = assertTrue(Rank.entries.zipWithNext().all { (a, b) -> a.days < b.days })
}
