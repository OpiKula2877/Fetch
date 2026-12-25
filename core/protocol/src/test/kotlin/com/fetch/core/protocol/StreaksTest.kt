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
        val zone = ZoneId.of("Europe/Prague"); val s = run(3)
        fun at(day: Long, h: Int, m: Int = 0) = LocalDateTime.of(LocalDate.ofEpochDay(day), java.time.LocalTime.of(h, m)).atZone(zone).toInstant().toEpochMilli()
        assertEquals("not today, there is one", at(d + 3, 20), Streaks.nextNotice(s, at(d + 2, 15), zone))
        assertEquals(at(d + 4, 8), Streaks.nextNotice(s, at(d + 3, 20), zone))
        assertNull(Streaks.nextNotice(s, at(d + 4, 8), zone))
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
}
