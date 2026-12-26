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

    @Test fun `the archive has every month since the first photo, in weeks from Monday`() {
        fun day(y: Int, m: Int, d: Int) = java.time.LocalDate.of(y, m, d).toEpochDay()
        assertEquals(listOf("2027-02", "2027-01", "2026-12"), months(day(2026, 12, 25), day(2027, 2, 1)).map { it.toString() })
        assertEquals(listOf("2027-02"), months(null, day(2027, 2, 1)).map { it.toString() })
        val dec = weeks(java.time.YearMonth.of(2026, 12))
        assertTrue(dec.all { it.size == 7 }); assertEquals("a Tuesday", listOf(null, day(2026, 12, 1)), dec.first().take(2)); assertEquals(31, dec.flatten().count { it != null })
        assertEquals("exactly four weeks", 4, weeks(java.time.YearMonth.of(2027, 2)).size)
        assertEquals("25 December 2026", dated(day(2026, 12, 25)))
    }

    @Test fun `a comment names whom it says`() {
        fun p(tag: String, name: String, shown: String = name) = com.fetch.core.data.Taggable(tag, name, shown, null)
        val all = listOf(p("1", "Ann"), p("2", "Ann Lee"), p("3", "Bob"), p("4", "bob"), p("5", "Žofie"))
        fun who(text: String, picked: Map<String, String> = emptyMap()) = named(text, all, picked).map { Triple(it.who, it.from, it.to) }
        assertEquals("the longer name first", listOf(Triple("2", 0, 8)), who("@Ann Lee hi"))
        assertEquals(listOf(Triple("1", 3, 7)), who("hi @ann, look"))
        assertEquals("of two with one name the picked one", listOf(Triple("4", 0, 4)), who("@Bob", mapOf("bob" to "4")))
        assertEquals(listOf(Triple("5", 0, 6), Triple("1", 7, 11)), who("@žofie @Ann"))
        listOf("ann@ann.cz", "@Anna", "@", "Ann", "@ Ann").forEach { assertEquals(it, emptyList<Any>(), who(it)) }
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

    private fun Workbench.type(text: String, more: (Words) -> Words = { it }) { write(); text.indices.forEach { n -> writing { it.copy(text = text.take(n + 1)) } }; writing(more); written() }
    private val Workbench.texts get() = draft.things.filterIsInstance<Words>().map { it.text }

    @Test fun `words that were never written leave nothing behind`() {
        val b = Workbench(Draft())
        b.write(); assertTrue(b.writing != null); assertTrue("not on the photo yet", b.draft.things.isEmpty())
        b.written(); assertTrue(b.draft.things.isEmpty()); assertFalse("and nothing to undo", b.canUndo)
        b.type("  \n "); assertTrue("spaces are nothing", b.draft.things.isEmpty()); assertFalse(b.canUndo)
        b.type(" Alps\n"); assertEquals(listOf("Alps"), b.texts)
        b.write(b.draft.things.single() as Words); b.writing { it.copy(text = "") }
        assertTrue("while it is written it isn't also on the photo", b.shown.things.isEmpty())
        b.written(); assertTrue("emptied is gone", b.draft.things.isEmpty())
        b.undo(); assertEquals(listOf("Alps"), b.texts)
    }

    @Test fun `writing something is one step, however many letters`() {
        val b = Workbench(Draft())
        b.type("Alps") { it.copy(hand = Hand.QUOTE, colour = 0xFFE5484D) }
        val old = b.draft.things.single() as Words
        b.write(old); b.writing { it.copy(text = "The Alps", big = 120f) }; b.written()
        assertEquals("in place of what it was", listOf("The Alps"), b.texts); assertEquals(old.id, b.draft.things.single().id)
        b.undo(); assertEquals(listOf("Alps"), b.texts); b.undo(); assertTrue(b.draft.things.isEmpty()); assertFalse(b.canUndo); b.undo()
        b.redo(); b.redo(); assertEquals(listOf("The Alps"), b.texts); assertFalse(b.canRedo)
        b.undo(); b.type("Snow"); assertFalse("a new step ends what could be done again", b.canRedo)
    }

    @Test fun `the next words look like the last ones`() {
        val b = Workbench(Draft())
        b.type("One") { it.copy(hand = Hand.MONO, back = Back.GLASS, place = Place(1f, 2f)) }; b.write()
        assertEquals(Hand.MONO, b.writing!!.hand); assertEquals(Back.GLASS, b.writing!!.back); assertEquals("", b.writing!!.text)
        assertEquals("but not where they are", WIDE / 2, b.writing!!.place.x)
    }

    @Test fun `what changes nothing is no step`() {
        val b = Workbench(Draft())
        b.change { it.copy(filter = Filter.NONE) }
        b.place(null, b.gesture()) { it }
        assertFalse(b.canUndo)
        b.place(null, b.gesture()) { it.moved(40f, 0f) }; b.place(null, b.gesture()) { it.moved(40f, 0f) }
        b.undo(); assertEquals("each hand by itself", WIDE / 2 + 40, b.draft.photo.x)
    }

    @Test fun `moving brings to the front, and into the bin is the same step`() {
        val b = Workbench(Draft())
        b.type("one"); b.type("two")
        val first = b.draft.things.first().id
        val hand = b.gesture()
        b.raise(first, "$hand:$first"); b.place(first, hand) { it.moved(30f, 0f) }
        assertEquals(listOf("two", "one"), b.texts)
        b.remove(first, "$hand:$first"); assertEquals(listOf("two"), b.texts)
        b.undo(); assertEquals("back where it was", listOf("one", "two"), b.texts); assertEquals(WIDE / 2, b.draft.placeOf(first).x)
    }

    private fun song(face: Face = Face.COVER) = Song("Wind", com.fetch.core.data.Pcm(ShortArray(4_800) { (it % 100 * 200).toShort() }, 48_000), face = face)
    private val Workbench.disc get() = draft.things.filterIsInstance<Disc>().singleOrNull()

    @Test fun `a song is on the photo or only heard`() {
        val b = Workbench(Draft())
        b.song(song()); assertEquals(Face.COVER, b.disc!!.song.face)
        val id = b.disc!!.id
        b.place(id, b.gesture()) { it.moved(0f, -300f) }; val place = b.disc!!.place
        b.turn(id); assertEquals(Face.VINYL, b.disc!!.song.face); assertEquals("both know", Face.VINYL, b.draft.song!!.face); assertEquals("where it was", place, b.disc!!.place)
        repeat(12) { b.turn(id); assertTrue("a tap never hides it", b.disc != null) }
        b.song(b.draft.song!!.copy(face = Face.HIDDEN)); assertNull(b.disc); assertEquals("Wind", b.draft.song!!.name)
        b.song(b.draft.song!!.copy(face = Face.WAVE)); assertEquals(Face.WAVE, b.disc!!.song.face)
        b.remove(b.disc!!.id); assertNull(b.disc); assertEquals("in the bin it is still heard", Face.HIDDEN, b.draft.song!!.face)
        b.song(null); assertNull(b.draft.song)
        assertEquals("the next one shows as the last one did", Face.LINE, song().like(song(Face.LINE)).face)
    }

    @Test fun `a drawing is made line by line, and filling starts anew`() {
        val b = Workbench(Draft())
        fun line(vararg to: Float) { b.begin(0f, 0f); to.forEach { b.draw(it, it) }; b.lift() }
        line(10f, 20f); b.nib = Nib.ERASER; line(5f)
        assertEquals(listOf(Nib.PEN, Nib.ERASER), b.draft.ink.map { it.nib }); assertEquals(6, b.draft.ink.first().points.size)
        b.begin(0f, 0f); b.draw(1f, 1f); assertEquals("trembling adds nothing", 2, b.wet!!.points.size); assertEquals("seen at once", 3, b.shown.ink.size)
        b.flood(); b.lift(); assertEquals(listOf(Nib.FILL), b.draft.ink.map { it.nib })
        b.undo(); assertEquals(2, b.draft.ink.size); b.undo(); b.undo(); assertFalse(b.canUndo)
    }

    @Test fun `stickers with several faces come round again`() {
        Tag.Kind.entries.forEach { k -> var t: Thing = Tag(1, Place(), k, "x"); repeat(k.faces) { t = t.next()!! }; assertEquals(0, (t as Tag).face) }
        assertNull(Emoji(1, Place(), "x").next())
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
