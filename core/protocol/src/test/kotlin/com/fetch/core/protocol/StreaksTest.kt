package com.fetch.core.protocol

import com.fetch.core.protocol.Streaks.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class StreaksTest {
    private val d = Streaks.BIRTH + 100
    private fun run(days: Int, from: Long = d) = (0 until days).fold(null as StreakW?) { s, i -> Streaks.posted(s, from + i) }!!

    @Test fun birth_isTheDayItSays() = assertEquals(LocalDate.of(2026, 12, 25).toEpochDay(), Streaks.BIRTH)

    @Test fun theDay_endsAtMidnightInPrague() {
        fun at(text: String) = java.time.Instant.parse(text).toEpochMilli()
        val may = LocalDate.of(2027, 5, 24).toEpochDay()
        assertEquals("24 May, 20:00", may, Streaks.day(at("2027-05-24T18:00:00Z")))
        assertEquals(may, Streaks.day(at("2027-05-24T21:59:59Z"))); assertEquals("25 May, 00:00", may + 1, Streaks.day(at("2027-05-24T22:00:00Z")))
        assertEquals(at("2027-05-24T22:00:00Z"), Streaks.end(may))
        assertEquals("an hour later in winter", at("2026-12-26T23:00:00Z"), Streaks.end(LocalDate.of(2026, 12, 26).toEpochDay()))
        assertEquals("the day the clocks change", 23 * Streaks.HOUR, LocalDate.of(2027, 3, 28).toEpochDay().let { Streaks.end(it) - Streaks.end(it - 1) })
    }

    @Test fun aFriendElsewhere_hasTheirOwnClock() {
        val at = java.time.Instant.parse("2027-05-24T08:34:00Z").toEpochMilli()
        fun seen(there: String, here: String = "Europe/Prague") = PlaceW.here(at, ZoneId.of(there)).clean()!!.clock(at, ZoneId.of(here))
        assertEquals("Japan 17:34", seen("Asia/Tokyo")); assertEquals("United States 04:34", seen("America/New_York")); assertEquals("India 14:04", seen("Asia/Kolkata"))
        assertEquals("the other way round", "Czechia 10:34", seen("Europe/Prague", "Asia/Tokyo"))
        assertNull("the same clock", seen("Europe/Prague")); assertNull("another country with the same clock", seen("Europe/Berlin"))
        assertEquals("nobody knows where", "Local time 08:34", seen("UTC"))
        assertEquals("CZ", PlaceW.country("Europe/Prague")); assertEquals("GB", PlaceW.country("Europe/London")); assertEquals("AU", PlaceW.country("Australia/Sydney"))
        assertNull(PlaceW("CZ", 9_000).clean()); assertEquals("", PlaceW("<b>", 60).clean()!!.country)
    }

    @Test fun oneMoreForEveryDay() {
        val s = run(3)
        assertEquals(3, s.count); assertEquals(d + 2, s.last)
        assertEquals("a second photo on the same day changes nothing", s, Streaks.posted(s, d + 2))
        assertEquals(Phase.DONE, Streaks.phase(s, d + 2, 23)); assertEquals(Phase.OPEN, Streaks.phase(s, d + 3, 23))
        assertEquals(3, Streaks.current(s, d + 3, 23))
    }

    @Test fun aMissedDay_canBeSavedUntilNoon_andOnlyOnce() {
        val s = run(3)
        assertEquals(Phase.RESCUE, Streaks.phase(s, d + 4, 0)); assertEquals(Phase.RESCUE, Streaks.phase(s, d + 4, 11))
        assertEquals(Phase.NONE, Streaks.phase(s, d + 4, 12)); assertEquals(0, Streaks.current(s, d + 4, 12))
        val red = Streaks.red("ada", s, d + 3)
        val won = Streaks.spun(s, "ada", red); val lost = Streaks.spun(s, "ada", !red)
        assertFalse(won.lost); assertEquals("the saved day isn't a photo", 3, won.count); assertEquals(Phase.OPEN, Streaks.phase(won, d + 4, 8))
        assertEquals(4, Streaks.posted(won, d + 4).count)
        assertTrue(lost.lost); assertEquals(Phase.NONE, Streaks.phase(lost, d + 4, 8))
        val again = Streaks.posted(lost, d + 4)
        assertEquals(1, again.count); assertEquals(3, again.best)
        assertEquals("not right after a saved one", Phase.NONE, Streaks.phase(won, d + 5, 8))
    }

    @Test fun theWheel_isFair_andAlwaysSaysTheSame() {
        val s = run(3)
        val reds = (0 until 2_000).count { Streaks.red("person$it", s, d) }
        assertTrue("$reds", reds in 880..1_120)
        assertEquals(Streaks.red("ada", s, d), Streaks.red("ada", s, d))
    }

    @Test fun aDeletedPhoto_doesNotCount() {
        val s = run(3)
        val today = Streaks.withdrawn(s, d + 2, d + 2)
        assertEquals(2, today.count); assertEquals(Phase.OPEN, Streaks.phase(today, d + 2, 9)); assertEquals(s, Streaks.posted(today, d + 2))
        val earlier = Streaks.withdrawn(s, d + 1, d + 2)
        assertEquals(2, earlier.count); assertEquals("the run goes on", Phase.OPEN, Streaks.phase(earlier, d + 3, 9))
        assertEquals("the day can't be filled again", earlier, Streaks.posted(earlier, d + 2))
        val first = Streaks.withdrawn(run(1), d, d)
        assertEquals(0, first.count); assertEquals(Phase.NONE, Streaks.phase(first, d, 9)); assertEquals(1, Streaks.posted(first, d).count)
    }

    @Test fun friends_dontBelieveEverything() {
        val s = run(5); val t = d + 4
        fun says(said: StreakW, known: StreakW? = s, today: Long = t) = Streaks.believe(known, said, "ada", today)
        assertEquals(s, says(s)); assertEquals(s, says(s, null))
        assertNull("older than it was", says(StreakW(d - 50, "p".repeat(55))))
        assertNull("days that haven't been yet", says(StreakW(d, "p".repeat(30))))
        assertNull("before there was anything", says(StreakW(Streaks.BIRTH - 9, "p"), null))
        assertEquals("a best run out of nowhere", 5, says(s.copy(best = 900))!!.best)
        assertTrue(says(s.copy(best = 900), null)!!.best <= 107)
        val red = Streaks.red("ada", s, d + 5); val letter = if (red) 'r' else 'b'
        assertNull("won against the wheel", says(s.copy(log = s.log + if (red) 'b' else 'r'), s, d + 6))
        assertEquals(s.log + letter, says(s.copy(log = s.log + letter), s, d + 6)!!.log)
        assertNull("two saved days in a row", says(s.copy(log = s.log + letter + "rb".first { (it == 'r') == Streaks.red("ada", s, d + 6) }), s, d + 7))
        val lost = Streaks.spun(s, "ada", !red)
        assertEquals(lost, says(lost, s, d + 6))
        assertNull("a lost bet undone", says(s.copy(log = s.log + letter), lost, d + 6))
        assertEquals("a new run after it", 1, says(Streaks.posted(lost, d + 6), lost, d + 6)!!.count)
        assertNull("a photo that was taken down is back", says(s, Streaks.withdrawn(s, d + 1, t)))
        assertEquals("a day somewhere else", 6, says(run(6), s, t)!!.count)
        assertNull("nonsense", says(StreakW(d, "pxp"), null))
    }

    @Test fun notices_comeInTheEvening_andInTheMorningAfter() {
        val zone = Streaks.ZONE; val s = run(3)
        fun at(day: Long, h: Int, m: Int = 0) = LocalDateTime.of(LocalDate.ofEpochDay(day), java.time.LocalTime.of(h, m)).atZone(zone).toInstant().toEpochMilli()
        assertEquals("not today, there is one", at(d + 3, 20), Streaks.nextNotice(s, at(d + 2, 15)))
        assertEquals(at(d + 4, 8), Streaks.nextNotice(s, at(d + 3, 20)))
        assertNull(Streaks.nextNotice(s, at(d + 4, 8)))
        assertEquals(Phase.OPEN, Streaks.notice(s, d + 3, 21)); assertNull(Streaks.notice(s, d + 3, 9)); assertEquals(Phase.RESCUE, Streaks.notice(s, d + 4, 8)); assertNull(Streaks.notice(s, d + 4, 3))
    }

    private fun roundTrip(b: Body): Body = WireJson.decodeFromString(Body.serializer(), WireJson.encodeToString(Body.serializer(), b))

    @Test fun theNewBodies_surviveTheWire() {
        listOf(
            Body.Hello(Level.NOW, 3), Body.StoryNote("s", "n", 5, "hi"), Body.StoryNotes("s", listOf(NoteW("n", "tag", "Ada", 5, "hi")), listOf("x")), Body.StoryLike("s", true), Body.Streak(run(4)),
        ).forEach { assertEquals(it, roundTrip(it)) }
        assertEquals("a hello from before 1.3.3", Body.Hello(), WireJson.decodeFromString(Body.serializer(), WireJson.encodeToString(Body.serializer(), Body.Hello())))
        assertNotEquals("the mark of one writer is another one under every story", NoteW.tag("s", "ada"), NoteW.tag("t", "ada"))
    }

    @Test fun aHello_isReadByOlderVersions() {
        // What 1.3.2 has in its place.
        val json = WireJson.encodeToString(Body.serializer(), Body.Hello(Level.NOW, 1))
        assertTrue(json, "\"v\"" in json)
        assertEquals(OldHello, WireJson.decodeFromString(OldHello.serializer(), json))
    }

    @kotlinx.serialization.Serializable private data object OldHello

    @Test fun `what moves on a story is only taken over if it can be drawn`() {
        val good = SongW(SongW.WAVE, 540f, 1300f, 640f, 130f, 380f, 0xFFFFFFFF, ByteArray(40) { it.toByte() })
        assertEquals(20f, good.clean().turn); assertEquals(40, good.clean().wave!!.size)
        listOf(good.copy(x = Float.NaN), good.copy(wide = 1e9f), good.copy(tall = 0f), good.copy(wave = null), good.copy(wave = ByteArray(5_000)), good.copy(kind = "dance"), SongW(SongW.STILL)).forEach { assertEquals(SongW(SongW.STILL), it.clean()) }
        assertNull("a record has no waves", good.copy(kind = SongW.SPIN).clean().wave)
        assertEquals(SongW(SongW.HIDDEN), SongW(SongW.HIDDEN).clean())
        val b = good.clean(); assertEquals(b, WireJson.decodeFromString(SongW.serializer(), WireJson.encodeToString(SongW.serializer(), b)))
        assertTrue("small", WireJson.encodeToString(SongW.serializer(), b).length < 200)
    }

    @Test fun `names in a comment are only taken over where they stand`() {
        val a = "a".repeat(24); val b = "b".repeat(24); val text = "@Ada and @Bruno"
        val good = listOf(TagW(a, 0, 4), TagW(b, 9, 15))
        assertEquals(good, TagW.clean(text, good.reversed()))
        listOf(TagW(a, 0, 99), TagW(a, 5, 8), TagW(a, 9, 10), TagW("a", 0, 4), TagW(a, -1, 4), TagW(a, 9, 0)).forEach { assertEquals("$it", emptyList<TagW>(), TagW.clean(text, listOf(it))) }
        assertEquals("not one over another", listOf(good[0]), TagW.clean(text, listOf(good[0], TagW(b, 0, 8))))
        assertEquals(TagW.MOST, TagW.clean("@x".repeat(60), List(60) { TagW(a, it * 2, it * 2 + 2) }).size)
        val n = Body.StoryNote("s", "n", 5, text, good); assertEquals(n, roundTrip(n))
        assertTrue("nothing new for older versions without names", "\"g\"" !in WireJson.encodeToString(Body.serializer(), Body.StoryNote("s", "n", 5, "hi")))
    }

    @Test fun `the film of a story is only taken over if it can be shown`() {
        fun held(mime: String, size: Long, ms: Long = 0) = Body.Media(mime, size, url = "https://blobs.example/1", sha256 = "a".repeat(64), key = ByteArray(32), durationMs = ms, width = 368, height = 640)
        val good = FilmW(held("video/mp4", 3_000_000, 8_000), held("image/webp", 90_000), 540f, 960f, 1080f, 1920f, 380f, List(20) { it / 10f })
        assertEquals(20f, good.clean()!!.turn); assertEquals(20, good.clean()!!.tint!!.size)
        assertNull("a filter that isn't one", good.copy(tint = List(7) { 1f }).clean()!!.tint)
        listOf(good.copy(x = Float.NaN), good.copy(wide = 0f), good.copy(tall = 1e9f), good.copy(film = good.over), good.copy(over = good.film), good.copy(film = held("video/mp4", 3_000_000, 0)),
            good.copy(film = held("video/mp4", 3_000_000, 90_000)), good.copy(film = held("video/mp4", Body.Story.MAX_FILM + 1L, 8_000))).forEachIndexed { i, f -> assertNull("$i", f.clean()) }
    }
}
