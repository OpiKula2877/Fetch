package com.fetch.feature.stories

import com.fetch.core.data.Story
import com.fetch.core.data.StoryRing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoriesTest {
    private fun words(id: Int, text: String = "a") = Words(id, Place(), text)

    @Test fun `a filter does nothing at no strength and all of it at full`() {
        val grey = 0xFF808080.toInt()
        Filter.entries.forEach { f ->
            assertEquals(f.label, 0xFF336699.toInt(), f.tint.part(0f).of(0xFF336699.toInt()))
            assertEquals(f.label, f.tint.of(grey), f.tint.part(1f).of(grey))
        }
        val c = Filter.NOIR.tint.of(0xFF336699.toInt())
        assertEquals("black and white", c and 255, c shr 8 and 255); assertEquals(c and 255, c shr 16 and 255)
    }

    @Test fun `two tints after each other are the same as both at once`() {
        val a = Tint.scale(1.1f, 0.9f, 0.8f, 5f, 0f, 3f); val b = Tint.contrast(1.1f)
        val x = b.of(a.of(0xFF607080.toInt())); val y = a.then(b).of(0xFF607080.toInt())
        for (s in intArrayOf(0, 8, 16)) assertTrue(kotlin.math.abs((x shr s and 255) - (y shr s and 255)) <= 2)
    }

    @Test fun `things stay within reach`() {
        val p = Place().moved(9_000f, -9_000f, 100f, 270f)
        assertEquals(WIDE, p.x); assertEquals(0f, p.y); assertEquals(Place.MOST, p.size); assertEquals(-90f, p.turn)
        assertEquals(Place.LEAST, Place().moved(0f, 0f, 0.0001f).size)
    }

    @Test fun `almost in the middle and almost straight is meant so`() {
        val p = Place(WIDE / 2 + 9, TALL / 2 - 9, 1f, 88f).snapped()
        assertEquals(Place(WIDE / 2, TALL / 2, 1f, 90f), p)
        val far = Place(WIDE / 2 + 60, TALL / 2 - 60, 1f, 45f)
        assertEquals(far, far.snapped())
        assertEquals("upside down either way", 180f, Place(turn = -178f).snapped().turn)
    }

    @Test fun `undo takes back whole steps`() {
        val b = Workbench(Draft())
        assertFalse(b.canUndo)
        b.add { words(it, "") }
        val id = b.chosen!!
        "Alps".indices.forEach { n -> b.words(id, "text") { it.copy(text = "Alps".take(n + 1)) } }
        b.words(id, null) { it.copy(hand = Hand.QUOTE) }
        assertEquals("Alps", (b.draft.things.single() as Words).text)
        b.undo(); assertEquals(Hand.PLAIN, (b.draft.things.single() as Words).hand); assertEquals("Alps", (b.draft.things.single() as Words).text)
        b.undo(); assertEquals("", (b.draft.things.single() as Words).text); assertEquals(id, b.chosen)
        b.undo(); assertTrue(b.draft.things.isEmpty()); assertNull("nothing left to hold", b.chosen)
        assertFalse(b.canUndo); b.undo()
    }

    @Test fun `what changes nothing is no step`() {
        val b = Workbench(Draft())
        b.change { it.copy(filter = Filter.NONE) }
        b.place(null, b.gesture()) { it }
        assertFalse(b.canUndo)
        b.place(null, b.gesture()) { it.moved(40f, 0f) }; b.place(null, b.gesture()) { it.moved(40f, 0f) }
        b.undo(); assertEquals("each hand by itself", WIDE / 2 + 40, b.draft.photo.x)
    }

    @Test fun `to the front`() {
        val b = Workbench(Draft())
        b.add { words(it, "one") }; b.add { words(it, "two") }
        val first = b.draft.things.first().id
        b.raise(first)
        assertEquals(listOf("two", "one"), b.draft.things.map { (it as Words).text })
        b.remove(first); assertEquals(listOf("two"), b.draft.things.map { (it as Words).text })
    }

    private fun ring(who: String, vararg ids: String) = StoryRing(who, false, who, null, ids.map { Story(it, false, 0, 1, false, "", "", null, null, 0) })

    @Test fun `stories follow each other from friend to friend, past those that are gone`() {
        val rings = listOf(ring("a", "1", "2"), ring("b", "3"))
        val all = { _: String -> true }
        assertEquals(Spot(0, 1), step(rings, Spot(0, 0), 1, all))
        assertEquals(Spot(1, 0), step(rings, Spot(0, 1), 1, all))
        assertNull(step(rings, Spot(1, 0), 1, all)); assertNull(step(rings, Spot(0, 0), -1, all))
        assertEquals(Spot(0, 1), step(rings, Spot(1, 0), -1, all))
        assertEquals(Spot(1, 0), step(rings, Spot(0, 0), 1) { it != "2" })
        assertEquals(Spot(0, 0), step(rings, Spot(1, 0), -1) { it != "2" })
    }

    @Test fun `times are short`() {
        val h = 3_600_000L
        assertEquals("just now", age(0, 59_000)); assertEquals("5m ago", age(0, 5 * 60_000)); assertEquals("3h ago", age(0, 3 * h + 5)); assertEquals("2d ago", age(0, 49 * h))
        assertEquals("24h", left(24 * h, 60_000)); assertEquals("1m", left(100, 0)); assertEquals("30d", left(30 * 24 * h, 1_000)); assertEquals("1m", left(0, 5_000))
    }
}
