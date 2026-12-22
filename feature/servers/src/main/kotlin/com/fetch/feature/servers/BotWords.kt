package com.fetch.feature.servers

import com.fetch.core.designsystem.QUICK_REACTIONS
import com.fetch.core.protocol.BotAction
import com.fetch.core.protocol.BotClock
import com.fetch.core.protocol.BotRuleW
import com.fetch.core.protocol.RoomKind
import com.fetch.core.protocol.ServerStateW
import com.fetch.core.protocol.Trigger
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Says a rule in plain English, so nobody has to open it to know what it does. */
internal object BotWords {
    private val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    fun clock(minute: Int): String = "%02d:%02d".format(Locale.ROOT, minute / 60, minute % 60)

    fun days(mask: Int): String = when (val m = mask and Trigger.EVERY_DAY) {
        0 -> "Never"
        Trigger.EVERY_DAY -> "Every day"
        Trigger.WEEKDAYS -> "Weekdays"
        Trigger.WEEKEND -> "Weekends"
        else -> DAYS.filterIndexed { i, _ -> m and (1 shl i) != 0 }.joinToString(", ")
    }

    fun span(minutes: Int): String {
        fun n(count: Int, unit: String) = if (count == 1) unit else "$count ${unit}s"
        return when {
            minutes % (24 * 60) == 0 -> n(minutes / (24 * 60), "day")
            minutes % 60 == 0 -> n(minutes / 60, "hour")
            else -> n(minutes, "minute")
        }
    }

    private fun quoted(all: List<String>, most: Int = 3): String {
        val list = all.filter { it.isNotBlank() }
        val shown = list.take(most).map { "“${it.trim()}”" }
        val rest = list.size - shown.size
        return when {
            rest > 0 -> shown.joinToString(", ") + " or $rest more"
            shown.size > 1 -> shown.dropLast(1).joinToString(", ") + " or " + shown.last()
            else -> shown.firstOrNull() ?: "a word"
        }
    }

    private fun room(s: ServerStateW, id: String) = s.room(id)?.name ?: "a deleted room"

    fun trigger(s: ServerStateW, t: Trigger, zone: ZoneId = ZoneId.systemDefault()): String = when (t) {
        is Trigger.Daily -> "${days(t.days)} at ${clock(t.minute)}" + if (BotClock.zone(t.zone) == zone) "" else ", ${t.zone.substringAfterLast('/').replace('_', ' ')} time"
        is Trigger.Once -> Instant.ofEpochMilli(t.at).atZone(zone).let { "Once, ${DATE.format(it)} at ${clock(it.hour * 60 + it.minute)}" }
        is Trigger.Every -> "Every ${span(t.minutes)}"
        Trigger.Joined -> "When someone joins"
        is Trigger.Keyword -> "When someone writes ${quoted(t.words)}" + when (t.rooms.size) {
            0 -> ""
            1 -> " in ${room(s, t.rooms[0])}"
            else -> " in ${t.rooms.size} rooms"
        }
        is Trigger.Reacted -> "When someone reacts with ${t.emoji} " + (if (t.message != null) "to one message in " else "in ") + room(s, t.room)
    }

    fun action(s: ServerStateW, a: BotAction): String = when (a) {
        is BotAction.Say -> {
            val text = a.texts.firstOrNull().orEmpty().replace('\n', ' ').trim()
            (if (a.reply) "answer " else "write ") + "“${if (text.length > 60) text.take(58).trimEnd() + "…" else text}”" +
                (if (a.texts.size > 1) " or ${a.texts.size - 1} more" else "") + (a.room?.let { " in ${room(s, it)}" } ?: "")
        }
        is BotAction.Role -> (if (a.take) "take the role " else "give the role ") + (s.roles.firstOrNull { it.id == a.role }?.name ?: "that was deleted")
        BotAction.Delete -> "delete the message"
        BotAction.Pin -> "pin the message"
    }

    fun actions(s: ServerStateW, r: BotRuleW): String = r.actions.joinToString(", then ") { action(s, it) }.replaceFirstChar { it.uppercase() }

    /** "today 09:00", "Thu 09:00" or "3 Jan 09:00", or null when it won't run any more. */
    fun next(r: BotRuleW, now: Long, zone: ZoneId = ZoneId.systemDefault()): String? {
        if (!r.enabled) return null
        val at = BotClock.next(r.on, r.since, now) ?: return null
        val then = Instant.ofEpochMilli(at).atZone(zone)
        val days = java.time.temporal.ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), then.toLocalDate())
        val day = when {
            days == 0L -> "today"
            days == 1L -> "tomorrow"
            days < 7 -> DAYS[then.dayOfWeek.value - 1]
            else -> DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH).format(then)
        }
        return "$day ${clock(then.hour * 60 + then.minute)}"
    }

    /** Splits what was typed into words: commas and new lines part them, spaces don't. */
    fun words(text: String): List<String> = text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
}

/** Ready-made beginnings. Whoever picks one still chooses the room and may change every word. */
internal enum class BotStart(val title: String, val about: String, val bot: String, val color: Long) {
    MORNING("Good morning", "Writes at a time you choose", "Herald", 0xFFC9A87C),
    WELCOME("Welcome", "Greets everyone who joins", "Doorman", 0xFF9DB59A),
    FILTER("Word filter", "Deletes messages with words you list", "Bouncer", 0xFFC08A8A),
    ROLES("Roles by reaction", "React to a message, get a role", "Registrar", 0xFFA893C4);

    fun rule(id: String, s: ServerStateW, zone: ZoneId = ZoneId.systemDefault()): BotRuleW {
        val room = s.rooms.filter { it.kind == RoomKind.TEXT }.minByOrNull { it.position }?.id
        return when (this) {
            MORNING -> BotRuleW(id, Trigger.Daily(9 * 60, Trigger.EVERY_DAY, zone.id), listOf(BotAction.Say(listOf("Good morning, {server}. It's {day}, {date}."), room)))
            WELCOME -> BotRuleW(id, Trigger.Joined, listOf(BotAction.Say(listOf("Welcome, {name}. That makes {members} of us."), room)))
            FILTER -> BotRuleW(id, Trigger.Keyword(emptyList()), listOf(BotAction.Delete))
            ROLES -> BotRuleW(id, Trigger.Reacted(room.orEmpty(), QUICK_REACTIONS.first()), listOf(BotAction.Role("")))
        }
    }
}
