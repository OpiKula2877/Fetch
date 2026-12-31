package com.fetch.core.designsystem

import org.junit.Assert.assertEquals
import org.junit.Test

class TracksTest {
    private val all = listOf(
        Track("1", "Příliš žluťoučký kůň", "Karel", "kun.mp3", "Download", 1),
        Track("2", "Rain", null, "rain_final.mp3", "Music", 1),
        Track("3", "Rain", "Karel", "03.mp3", "Alba", 1),
    )
    private fun found(q: String) = all.matching(q).map { it.address }

    @Test fun `without words everything stays, in its order`() = assertEquals(listOf("1", "2", "3"), found("  "))
    @Test fun `accents and capitals don't matter`() { assertEquals(listOf("1"), found("ZLUTOUCKY kun")); assertEquals(listOf("1"), found("kůň")) }
    @Test fun `every word has to be there, in any order`() = assertEquals(listOf("3"), found("karel rain"))
    @Test fun `the file and its folder count too`() { assertEquals(listOf("2"), found("final")); assertEquals(listOf("1"), found("download")) }
    @Test fun `what isn't there isn't found`() = assertEquals(emptyList<String>(), found("piano"))
}
