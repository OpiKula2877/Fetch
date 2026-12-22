package com.fetch.core.protocol

import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * A bot as everybody sees it. [id] is the bot's own Ed25519 public key: what it writes is signed
 * like any member's message, so it passes the same checks and nobody else can write in its name.
 */
@Serializable
data class BotW(
    val id: String,
    @SerialName("n") val name: String,
    @SerialName("c") val color: Long = 0,
    /** Member who made it. */
    @SerialName("by") val by: String = "",
)

/** What makes a rule run. */
@Serializable
sealed class Trigger {
    /** At [minute] of the day on the chosen [days] (bit 0 = Monday), on the clock of [zone]. */
    @Serializable @SerialName("daily")
    data class Daily(@SerialName("m") val minute: Int, @SerialName("d") val days: Int = EVERY_DAY, @SerialName("z") val zone: String = "UTC") : Trigger()

    @Serializable @SerialName("once")
    data class Once(@SerialName("at") val at: Long) : Trigger()

    /** Again and again, counted from the moment the rule was switched on. */
    @Serializable @SerialName("every")
    data class Every(@SerialName("m") val minutes: Int) : Trigger()

    @Serializable @SerialName("joined")
    data object Joined : Trigger()

    /** Somebody writes one of [words]. No [rooms] means every room that all members can see. */
    @Serializable @SerialName("word")
    data class Keyword(@SerialName("w") val words: List<String>, @SerialName("r") val rooms: List<String> = emptyList(), @SerialName("f") val whole: Boolean = true) : Trigger()

    /** Somebody reacts with [emoji], to one [message] or to any message in the room. */
    @Serializable @SerialName("reacted")
    data class Reacted(@SerialName("r") val room: String, @SerialName("e") val emoji: String, @SerialName("g") val message: String? = null) : Trigger()

    val timed: Boolean get() = this is Daily || this is Once || this is Every

    companion object {
        const val EVERY_DAY = 0b1111111
        const val WEEKDAYS = 0b0011111
        const val WEEKEND = 0b1100000
    }
}

/** What a rule does. */
@Serializable
sealed class BotAction {
    /** Writes one of [texts], picked at random. No [room] means where it happened. */
    @Serializable @SerialName("say")
    data class Say(
        @SerialName("x") val texts: List<String>,
        @SerialName("r") val room: String? = null,
        /** Forum rooms only: the title of the new post. */
        @SerialName("ti") val title: String = "",
        @SerialName("q") val reply: Boolean = false,
    ) : BotAction()

    /** Gives the person a role, or takes it with [take]. Taking a reaction back undoes it. */
    @Serializable @SerialName("role")
    data class Role(@SerialName("id") val role: String, @SerialName("k") val take: Boolean = false) : BotAction()

    @Serializable @SerialName("del")
    data object Delete : BotAction()

    @Serializable @SerialName("pin")
    data object Pin : BotAction()
}

@Serializable
data class BotRuleW(
    val id: String,
    @SerialName("on") val on: Trigger,
    @SerialName("do") val actions: List<BotAction>,
    @SerialName("e") val enabled: Boolean = true,
    /** Seconds the bot stays quiet after this rule made it speak. Doesn't apply to times. */
    @SerialName("cd") val cooldown: Int = 0,
    /** Send even hours late if the host's phone was off at the time. */
    @SerialName("l") val late: Boolean = false,
    /** Set by the host: when the rule was switched on. Earlier times don't count. */
    @SerialName("s") val since: Long = 0,
)

/** A bot's private half, known to hosting phones. Managers get the rules without the [key]. */
@Serializable
data class BotKitW(val id: String, @SerialName("k") val key: Bytes? = null, @SerialName("r") val rules: List<BotRuleW> = emptyList())

/** When timed rules run. Pure, so daylight saving can be tested. */
object BotClock {
    /** A run this late still counts as on time. */
    const val GRACE = 15 * 60_000L
    const val LATE = 24 * 3_600_000L

    /** The latest time at or before [now] the rule should have run, or null if there was none since [since]. */
    fun last(t: Trigger, since: Long, now: Long): Long? = when (t) {
        is Trigger.Once -> t.at.takeIf { it in (since + 1)..now }
        is Trigger.Every -> {
            val step = t.minutes * 60_000L
            val n = if (step <= 0) 0 else (now - since) / step
            if (n >= 1) since + n * step else null
        }
        is Trigger.Daily -> days(t, now, 0 downTo -8).firstOrNull { it <= now }?.takeIf { it > since }
        else -> null
    }

    /** The next time after [now], or null if there won't be one. */
    fun next(t: Trigger, since: Long, now: Long): Long? = when (t) {
        is Trigger.Once -> t.at.takeIf { it > now && it > since }
        is Trigger.Every -> if (t.minutes <= 0) null else (t.minutes * 60_000L).let { step -> since + (maxOf(0, now - since) / step + 1) * step }
        is Trigger.Daily -> days(t, now, 0..8).firstOrNull { it > now && it > since }
        else -> null
    }

    private fun days(t: Trigger.Daily, now: Long, offsets: IntProgression): Sequence<Long> {
        val zone = zone(t.zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val time = LocalTime.of(t.minute.coerceIn(0, 1439) / 60, t.minute.coerceIn(0, 1439) % 60)
        return offsets.asSequence().map { today.plusDays(it.toLong()) }
            .filter { t.days and (1 shl (it.dayOfWeek.value - 1)) != 0 }
            // An hour skipped in spring moves on by an hour; one that repeats in autumn counts once.
            .map { ZonedDateTime.of(it, time, zone).toInstant().toEpochMilli() }
    }

    fun zone(id: String): ZoneId = try { ZoneId.of(id) } catch (_: DateTimeException) { ZoneId.of("UTC") }

    /** Same rule and time, same id: whoever hosts can tell that a message was already sent. */
    fun op(rule: String, slot: Long, index: Int): String = sha256("fetch-bot-v1|$rule|$slot|$index".toByteArray()).toHex().take(32)
}

/** Which rules an event sets off and what they lead to. The host's engine carries it out. */
object Bots {
    const val MAX_BOTS = 20
    const val MAX_RULES = 25
    const val MAX_ACTIONS = 4
    const val MAX_TEXTS = 10
    const val MAX_TEXT = 2_000
    const val MAX_WORDS = 50
    const val MIN_EVERY = 5

    /** Something a member did. */
    sealed class Event {
        abstract val member: MemberW
        data class Joined(override val member: MemberW) : Event()
        data class Wrote(override val member: MemberW, val room: String, val message: String, val thread: String?, val text: String, val edited: Boolean = false) : Event()
        data class Reacted(override val member: MemberW, val room: String, val message: String, val thread: String?, val emoji: String, val back: Boolean) : Event()
    }

    sealed class Step {
        data class Post(val room: String, val body: Body) : Step() { val speaks get() = body is Body.Text }
        data class Role(val member: String, val role: String, val give: Boolean) : Step()
    }

    /** Actions that make sense after this trigger. */
    fun fits(t: Trigger, a: BotAction): Boolean = when (a) {
        is BotAction.Say -> true
        is BotAction.Role -> !t.timed
        BotAction.Delete, BotAction.Pin -> t is Trigger.Keyword || t is Trigger.Reacted
    }

    fun textOf(b: Body): String? = when (b) {
        is Body.Text -> listOfNotNull(b.title, b.text).joinToString("\n")
        is Body.Media -> b.caption
        is Body.Poll -> (listOf(b.question) + b.options).joinToString("\n")
        is Body.Edit -> b.text
        else -> null
    }?.ifBlank { null }

    fun matches(s: ServerStateW, r: BotRuleW, e: Event): Boolean {
        if (!r.enabled) return false
        val t = r.on
        return when (e) {
            is Event.Joined -> t is Trigger.Joined
            is Event.Wrote -> t is Trigger.Keyword && heard(s, t, e.room) && t.words.any { says(e.text, it, t.whole) } &&
                // Editing a filtered word in later must not get around the filter, but needn't be answered twice.
                (!e.edited || BotAction.Delete in r.actions)
            is Event.Reacted -> t is Trigger.Reacted && t.room == e.room && plain(t.emoji) == plain(e.emoji) &&
                (t.message == null || t.message == e.message) && (!e.back || r.actions.any { it is BotAction.Role })
        }
    }

    private fun heard(s: ServerStateW, t: Trigger.Keyword, room: String) =
        if (t.rooms.isEmpty()) s.room(room)?.let { ServerRules.isPublic(s, it) } == true else room in t.rooms

    /** Some keyboards add an invisible "draw this in colour" mark. */
    private fun plain(emoji: String) = emoji.replace("\uFE0F", "")

    /** Case and accents don't matter. A [whole] word may not touch other letters. */
    fun says(text: String, word: String, whole: Boolean): Boolean {
        val t = fold(text)
        val w = fold(word.trim())
        if (w.isEmpty()) return false
        var i = t.indexOf(w)
        while (i >= 0) {
            val end = i + w.length
            val left = i == 0 || !w.first().isLetterOrDigit() || !t[i - 1].isLetterOrDigit()
            val right = end == t.length || !w.last().isLetterOrDigit() || !t[end].isLetterOrDigit()
            if (!whole || left && right) return true
            i = t.indexOf(w, i + 1)
        }
        return false
    }

    private val MARKS = Regex("\\p{Mn}+")
    private fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.ROOT)

    /** What the rule leads to. [e] is null for times and for trying a rule out. */
    fun steps(s: ServerStateW, r: BotRuleW, e: Event?, now: Long, zone: ZoneId, name: String? = e?.member?.name, pick: (Int) -> Int): List<Step> {
        val back = e is Event.Reacted && e.back
        val (where, message, thread) = when (e) {
            is Event.Wrote -> Triple(e.room, e.message, e.thread)
            is Event.Reacted -> Triple(e.room, e.message, e.thread)
            else -> Triple(null, null, null)
        }
        return r.actions.filter { fits(r.on, it) }.mapNotNull { a ->
            when (a) {
                is BotAction.Say -> {
                    val room = s.room(a.room ?: where ?: return@mapNotNull null)?.takeIf { it.kind != RoomKind.VOICE } ?: return@mapNotNull null
                    if (back || a.texts.isEmpty() || e is Event.Wrote && e.edited) return@mapNotNull null
                    val here = room.id == where
                    val forum = room.kind == RoomKind.FORUM
                    val root = if (!here) null else if (forum) thread ?: message else thread
                    val text = fill(a.texts[pick(a.texts.size)], s, room, name, now, zone).take(ServerRules.MAX_TEXT)
                    val title = if (forum && root == null) fill(a.title.ifBlank { r.id.take(4) }, s, room, name, now, zone).take(120) else null
                    Step.Post(room.id, Body.Text(text, replyTo = message.takeIf { a.reply && here && BotAction.Delete !in r.actions }, threadRoot = root, title = title))
                }
                is BotAction.Role -> e?.let { Step.Role(it.member.id, a.role, give = a.take == back) }
                BotAction.Delete -> if (message == null || where == null || back) null else Step.Post(where, Body.Delete(message))
                BotAction.Pin -> if (message == null || where == null || back) null else Step.Post(where, Body.Pin(message, true))
            }
        }
    }

    val BLANKS = listOf("name", "server", "room", "members", "date", "day", "time")
    private val BLANK = Regex("\\{(${BLANKS.joinToString("|")})\\}")
    private val EVERYONE = Regex("@everyone", RegexOption.IGNORE_CASE)

    /** Fills in {name} and friends, once: a member called "{server}" stays called that. */
    fun fill(text: String, s: ServerStateW, room: RoomW?, name: String?, now: Long, zone: ZoneId): String {
        val at = Instant.ofEpochMilli(now).atZone(zone)
        val out = BLANK.replace(text) { m ->
            when (m.groupValues[1]) {
                "name" -> name ?: "someone"
                "server" -> s.name
                "room" -> room?.name.orEmpty()
                "members" -> s.members.size.toString()
                "date" -> DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH).format(at)
                "day" -> at.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
                else -> DateTimeFormatter.ofPattern("HH:mm").format(at)
            }
        }
        // Calling yourself "everyone" must not turn a greeting into an alarm for the whole server.
        return if (EVERYONE.containsMatchIn(text)) out else EVERYONE.replace(out) { "@\u200B" + it.value.drop(1) }
    }

    fun mentionsAll(r: BotRuleW) = r.actions.any { a -> a is BotAction.Say && (a.texts + a.title).any(EVERYONE::containsMatchIn) }

    /**
     * Throws [Denied] unless [actor] may save this rule. A bot acts for whoever set it up, so it
     * can never be told to do what they couldn't do themselves.
     */
    fun check(s: ServerStateW, actor: String, r: BotRuleW) {
        val t = r.on
        fun room(id: String): RoomW = s.room(id)?.takeIf { ServerRules.canIn(s, actor, it, Perm.VIEW) } ?: throw Denied("A room in that rule is gone")
        if (r.id.length !in 8..64) throw Denied("Bad rule")
        when (t) {
            is Trigger.Daily -> {
                if (t.minute !in 0..1439 || t.days and Trigger.EVERY_DAY == 0) throw Denied("Pick at least one day")
                if (runCatching { ZoneId.of(t.zone) }.isFailure) throw Denied("Unknown time zone")
            }
            is Trigger.Once -> if (t.at <= 0) throw Denied("Pick a time")
            is Trigger.Every -> if (t.minutes !in MIN_EVERY..60 * 24 * 7) throw Denied("Between $MIN_EVERY minutes and a week")
            Trigger.Joined -> Unit
            is Trigger.Keyword -> {
                if (t.words.none { it.isNotBlank() }) throw Denied("Add a word to listen for")
                if (t.words.size > MAX_WORDS || t.words.any { it.length > 60 }) throw Denied("Up to $MAX_WORDS words of 60 letters")
                t.rooms.forEach(::room)
            }
            is Trigger.Reacted -> {
                room(t.room)
                if (t.emoji.isBlank() || t.emoji.length > 40) throw Denied("Pick an emoji")
            }
        }
        if (r.actions.isEmpty()) throw Denied("The rule doesn't do anything yet")
        if (r.actions.size > MAX_ACTIONS) throw Denied("Up to $MAX_ACTIONS things per rule")
        if (r.actions.any { !fits(t, it) }) throw Denied("That doesn't work with this trigger")
        val heard = when (t) {
            is Trigger.Keyword -> t.rooms.ifEmpty { null }?.map(::room)
            is Trigger.Reacted -> listOf(room(t.room))
            else -> emptyList()
        }
        fun may(rooms: List<RoomW>?, perm: Long, what: String) {
            val ok = if (rooms == null) ServerRules.can(s, actor, perm) && s.rooms.filter { ServerRules.isPublic(s, it) }.all { ServerRules.canIn(s, actor, it, perm) }
            else rooms.all { ServerRules.canIn(s, actor, it, perm) }
            if (!ok) throw Denied(what)
        }
        r.actions.forEach { a ->
            when (a) {
                is BotAction.Say -> {
                    if (a.texts.isEmpty() || a.texts.any { it.isBlank() }) throw Denied("Write what the bot should say")
                    if (a.texts.size > MAX_TEXTS || a.texts.any { it.length > MAX_TEXT } || a.title.length > 120) throw Denied("That text is too long")
                    if (a.room == null && (t.timed || t is Trigger.Joined)) throw Denied("Pick a room to write in")
                    val rooms = if (a.room != null) listOf(room(a.room)) else heard
                    if (rooms?.any { it.kind == RoomKind.VOICE } == true) throw Denied("Bots can't talk in voice rooms")
                    if (a.room != null && rooms!!.single().kind == RoomKind.FORUM && a.title.isBlank() && a.room !in heard.orEmpty().map { it.id }) throw Denied("Posts in a forum need a title")
                    may(rooms, Perm.SEND, "You can't write in that room")
                    if (mentionsAll(r)) may(rooms, Perm.MENTION_ALL, "You can't mention everyone")
                }
                is BotAction.Role -> {
                    val role = s.roles.firstOrNull { it.id == a.role && it.id != RoleW.EVERYONE } ?: throw Denied(if (a.role.isEmpty()) "Pick a role" else "That role is gone")
                    if (!ServerRules.can(s, actor, Perm.MANAGE_ROLES)) throw Denied("You can't manage roles")
                    if (role.position >= ServerRules.rank(s, actor)) throw Denied("That role is above yours")
                    if (actor != s.owner && role.permissions and ServerRules.permissions(s, actor).inv() != 0L) throw Denied("You can't grant what you don't have")
                }
                BotAction.Delete, BotAction.Pin -> may(heard, Perm.MANAGE_MESSAGES, "You can't delete or pin messages there")
            }
        }
    }

    /** The bot list and private kits after saving [bot]. */
    internal fun put(s: ServerStateW, p: HostPrivateW, actor: String, op: ServerOp.PutBot, name: String, now: Long): Pair<List<BotW>, List<BotKitW>> {
        val seen = s.bots.firstOrNull { it.id == op.bot.id }
        val old = p.bots.firstOrNull { it.id == op.bot.id }
        if (seen == null) {
            if (s.bots.size >= MAX_BOTS) throw Denied("A server holds up to $MAX_BOTS bots")
            val key = op.key ?: throw Denied("That bot is gone")
            if (key.size != 32 || Ed25519.publicFrom(key).toHex() != op.bot.id) throw Denied("Bad bot")
        }
        if (op.rules.size > MAX_RULES) throw Denied("A bot holds up to $MAX_RULES rules")
        if (op.rules.distinctBy { it.id }.size != op.rules.size) throw Denied("Bad rule")
        op.rules.forEach { check(s, actor, it) }
        val rules = op.rules.map { r ->
            val before = old?.rules?.firstOrNull { it.id == r.id }
            // Changing the text at noon must not send this morning's message again.
            val since = if (before != null && before.on == r.on && before.enabled == r.enabled) before.since else now
            r.copy(since = since, cooldown = r.cooldown.coerceIn(0, 86_400))
        }
        val bot = BotW(op.bot.id, name, op.bot.color, seen?.by ?: actor)
        val kit = BotKitW(bot.id, old?.key ?: op.key, rules)
        return (s.bots.filter { it.id != bot.id } + bot) to (p.bots.filter { it.id != bot.id } + kit)
    }
}
