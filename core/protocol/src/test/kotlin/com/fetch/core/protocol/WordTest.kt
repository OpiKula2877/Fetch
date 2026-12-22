package com.fetch.core.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WordTest {
    @Test fun `accents go, spaces are tidied`() {
        assertEquals("ZLUTOUCKY KUN", Games.cleanWord("  Žluťoučký   kůň "))
        assertEquals("ROOM 42", Games.cleanWord("room 42"))
    }

    @Test fun `words nobody could type don't start a game`() {
        assertNull(Games.cleanWord("ab"))
        assertNull(Games.cleanWord("привет"))
        assertNull(Games.cleanWord("..."))
        assertNull(Games.cleanWord("a".repeat(25)))
    }
}
