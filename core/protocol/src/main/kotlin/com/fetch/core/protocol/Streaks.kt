package com.fetch.core.protocol

import com.fetch.core.crypto.sha256
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * One photo a day, day after day. [log] has a letter for every day since [from], both counted from 1 January 1970 by
 * [Streaks.ZONE]: p a photo, w a photo that was taken down later, r or b a missed day the wheel saved after a bet on
 * red or black, R or B a bet that was lost, which ends the run.
 *
 * There is no number to change: it is counted from the days, and friends compare the days with those they have seen.
 */
@Serializable
data class StreakW(
    @SerialName("f") val from: Long = 0,
    @SerialName("l") val log: String = "",
    /** The longest run before this one. */
    @SerialName("b") val best: Int = 0,
    /** How many photos of friends they have looked at. */
    @SerialName("s") val seen: Int = 0,
) {
    val last: Long get() = from + log.length - 1
    /** Days with a photo. What the wheel saved keeps the run going, but isn't one. */
    val count: Int get() = log.count { it == 'p' }
    val most: Int get() = maxOf(best, count)
    /** The bet on the wheel was lost. */
    val lost: Boolean get() = log.lastOrNull()?.isUpperCase() == true
}

object Streaks {
    const val DAY = 86_400_000L
    const val HOUR = 3_600_000L
    /** Everybody's day begins and ends at the same moment, at midnight in Prague, wherever they are. */
    val ZONE: ZoneId = ZoneId.of("Europe/Prague")
    /** Nobody took part before this day, 25 December 2026. */
    const val BIRTH = 20_812L
    /** Until this hour of the next day a missed one can be saved. */
    const val RESCUE_UNTIL = 12

    /** The day it is at [at], counted from 1 January 1970. */
    fun day(at: Long): Long = Instant.ofEpochMilli(at).atZone(ZONE).toLocalDate().toEpochDay()

    /** The midnight that ends [day]. Its photo is gone from then on, however late it was taken. */
    fun end(day: Long): Long = LocalDate.ofEpochDay(day + 1).atStartOfDay(ZONE).toInstant().toEpochMilli()

    enum class Phase {
        /** No run, or it is over: the next photo starts one. */
        NONE,
        /** It goes on if there is a photo before midnight. */
        OPEN,
        /** Today's photo is there. */
        DONE,
        /** Yesterday was missed. The wheel can save it until noon. */
        RESCUE,
    }

    /** How things stand on the day [today] at [hour] o'clock. */
    fun phase(s: StreakW?, today: Long, hour: Int): Phase = when {
        s == null || s.lost -> Phase.NONE
        s.log.isNotEmpty() && s.last >= today -> Phase.DONE
        s.last == today - 1 -> if (s.log.isEmpty()) Phase.NONE else Phase.OPEN
        // One missed day can be saved. Two in a row can't, not even one by one.
        s.last == today - 2 && s.count > 0 && s.log.last() !in "rb" && hour < RESCUE_UNTIL -> Phase.RESCUE
        else -> Phase.NONE
    }

    /** What the number says now. It falls to nothing once a run can't be saved any more. */
    fun current(s: StreakW?, today: Long, hour: Int): Int = if (phase(s, today, hour) == Phase.NONE) 0 else s!!.count

    /** With a photo on the day [today]. Another one on the same day changes nothing. */
    fun posted(s: StreakW?, today: Long): StreakW = when {
        s == null -> StreakW(today, "p")
        s.log.isNotEmpty() && s.last >= today && !s.lost -> s
        s.last == today - 1 && !s.lost && s.log.isNotEmpty() -> s.copy(log = s.log + 'p')
        else -> StreakW(today, "p", s.most, s.seen)
    }

    /** Without the photo of [day]. Today can still get another one; an earlier day just doesn't count any more. */
    fun withdrawn(s: StreakW, day: Long, today: Long): StreakW {
        val i = (day - s.from).toInt()
        if (i !in s.log.indices || s.log[i] != 'p') return s
        return if (day == s.last && day >= today) s.copy(log = s.log.dropLast(1)) else s.copy(log = s.log.replaceRange(i, i + 1, "w"))
    }

    /** Where the wheel stops for this day of this person. Nobody chooses it, and turning it again changes nothing. */
    fun red(author: String, s: StreakW, day: Long): Boolean = sha256("fetch-wheel|$author|${s.from}|$day".toByteArray())[0].toInt() and 1 == 0

    /** After a bet on red or black for the day after the last one. */
    fun spun(s: StreakW, author: String, onRed: Boolean): StreakW {
        val letter = if (onRed) 'r' else 'b'
        return s.copy(log = s.log + if (red(author, s, s.last + 1) == onRed) letter else letter.uppercaseChar())
    }

    /** When there is still time to do something about it, but not in the middle of the night. */
    private const val EVENING = 20
    private const val MORNING = 8

    /** What is worth a notification now: a day without a photo that ends soon, or one that can still be saved. */
    fun notice(s: StreakW, today: Long, hour: Int): Phase? = phase(s, today, hour).takeIf {
        it == Phase.OPEN && s.count > 0 && hour >= EVENING || it == Phase.RESCUE && hour >= MORNING
    }

    /** The next time after [now] when that begins, if nothing changes until then. */
    fun nextNotice(s: StreakW, now: Long): Long? {
        val day = Instant.ofEpochMilli(now).atZone(ZONE).toLocalDate()
        return (0L..2L).flatMap { d -> listOf(MORNING, EVENING).map { h -> day.plusDays(d) to h } }.firstNotNullOfOrNull { (d, h) ->
            d.atTime(h, 0).atZone(ZONE).toInstant().toEpochMilli().takeIf { it > now && notice(s, d.toEpochDay(), h) != null }
        }
    }

    /** Whether it can be true at all on the day [today] of whoever looks. */
    fun possible(s: StreakW, author: String, today: Long): Boolean {
        // Clocks differ a little, and before 1.4.2 everybody had the days of where they were.
        if (s.from < BIRTH - 1 || s.log.length > 40_000 || s.last > today + 1 || s.best < 0 || s.seen < 0) return false
        s.log.forEachIndexed { i, c ->
            when (c) {
                'p', 'w' -> Unit
                'r', 'b' -> if (i == 0 || s.log[i - 1] in "rb" || red(author, s, s.from + i) != (c == 'r')) return false
                'R', 'B' -> if (i == 0 || i != s.log.lastIndex || red(author, s, s.from + i) == (c == 'R')) return false
                else -> return false
            }
        }
        return true
    }

    /**
     * What to believe when somebody whose days we know as [known] now says [said]. Null when it contradicts what we saw:
     * a run can't get older, and a day that was missed stays missed.
     */
    fun believe(known: StreakW?, said: StreakW, author: String, today: Long): StreakW? {
        if (!possible(said, author, today)) return null
        if (known == null) return said.copy(best = said.best.coerceAtMost((today + 2 - BIRTH).toInt().coerceAtLeast(0)))
        if (said.from < known.from) return null
        known.log.forEachIndexed { i, was ->
            val now = said.log.getOrNull((known.from + i - said.from).toInt())
            // A photo may be taken down. Nothing else about a day changes, unless a new run has begun since.
            if (was != 'p' && now != was && known.from + i >= said.from) return null
        }
        val since = (said.last - known.last).coerceAtLeast(0).toInt()
        return said.copy(best = said.best.coerceAtMost(maxOf(known.best, known.count + since)))
    }
}
