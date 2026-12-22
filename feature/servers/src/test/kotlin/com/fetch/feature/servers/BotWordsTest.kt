package com.fetch.feature.servers

import com.fetch.core.protocol.BotAction
import com.fetch.core.protocol.BotRuleW
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.RoleW
import com.fetch.core.protocol.RoomKind
import com.fetch.core.protocol.RoomW
import com.fetch.core.protocol.ServerStateW
import com.fetch.core.protocol.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class BotWordsTest {
    private val prague = ZoneId.of("Europe/Prague")
    private val s = ServerStateW(
        IdentityW("s", "d", "i"), 1, "The Den", owner = "me", members = emptyList(), rooms = listOf(RoomW("g", "general", RoomKind.TEXT), RoomW("i", "ideas", RoomKind.FORUM)),
        roles = listOf(RoleW("r", "Night owl")),
    )

    @Test fun daysAreNamedTheWayPeopleSayThem() {
        assertEquals("Every day", BotWords.days(Trigger.EVERY_DAY))
        assertEquals("Weekdays", BotWords.days(Trigger.WEEKDAYS))
        assertEquals("Weekends", BotWords.days(Trigger.WEEKEND))
        assertEquals("Mon, Wed", BotWords.days(0b101))
    }

    @Test fun spans() = assertEquals(listOf("5 minutes", "hour", "90 minutes", "6 hours", "day", "7 days"), listOf(5, 60, 90, 360, 1440, 10080).map(BotWords::span))

    @Test fun triggersReadAsSentences() {
        assertEquals("Weekdays at 09:05", BotWords.trigger(s, Trigger.Daily(545, Trigger.WEEKDAYS, "Europe/Prague"), prague))
        assertEquals("Every day at 09:00, New York time", BotWords.trigger(s, Trigger.Daily(540, zone = "America/New_York"), prague))
        assertEquals("When someone writes “a”, “b” or “c” in general", BotWords.trigger(s, Trigger.Keyword(listOf("a", "b", "c"), listOf("g"))))
        assertEquals("When someone writes “a”, “b”, “c” or 2 more", BotWords.trigger(s, Trigger.Keyword(listOf("a", "b", "c", "d", "e"))))
        assertEquals("When someone reacts with 🔥 in a deleted room", BotWords.trigger(s, Trigger.Reacted("x", "🔥")))
    }

    @Test fun actionsReadAsSentences() {
        val r = BotRuleW("12345678", Trigger.Joined, listOf(BotAction.Say(listOf("Hi {name}", "Hey"), "g"), BotAction.Role("r")))
        assertEquals("Write “Hi {name}” or 1 more in general, then give the role Night owl", BotWords.actions(s, r))
    }

    @Test fun nextRun() {
        val now = ZonedDateTime.of(2026, 12, 22, 10, 0, 0, 0, prague).toInstant().toEpochMilli()
        fun at(t: Trigger, on: Boolean = true) = BotWords.next(BotRuleW("12345678", t, emptyList(), on, since = now), now, prague)
        assertEquals("tomorrow 09:00", at(Trigger.Daily(540, zone = "Europe/Prague")))
        assertEquals("today 21:30", at(Trigger.Daily(1290, zone = "Europe/Prague")))
        assertEquals("Sat 09:00", at(Trigger.Daily(540, Trigger.WEEKEND, "Europe/Prague")))
        assertNull(at(Trigger.Daily(540), on = false))
        assertNull(at(Trigger.Joined))
    }

    @Test fun wordsAreSplitOnCommasNotSpaces() = assertEquals(listOf("bad word", "worse"), BotWords.words(" bad word, worse,\n, Worse"))

    @Test fun startsPointAtARealRoom() = BotStart.entries.forEach { start ->
        val r = start.rule("12345678", s, prague)
        assertTrue(r.actions.filterIsInstance<BotAction.Say>().all { it.room == "g" })
    }
}
