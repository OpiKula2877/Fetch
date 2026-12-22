package com.fetch.core.protocol

import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.toHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class BotsTest {
    private class Person(val name: String) {
        val identity = ServerCrypto.identityOf(Ed25519.generate().public.toHex(), ServerCrypto.newInbox())
        val id = identity.sign
        fun member(vararg roles: String) = MemberW(identity, name, roles.toList())
    }

    private val secrets = ServerCrypto.newServer()
    private val serverId = Ed25519.publicFrom(secrets.sign!!).toHex()
    private val ada = Person("Ada")
    private val bruno = Person("Bruno")
    private var n = 0
    private val ids = { "id-%08d".format(n++) }
    private val prague = ZoneId.of("Europe/Prague")
    private val now = at(2026, 12, 22, 12, 0)

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, prague).toInstant().toEpochMilli()
    private fun den() = ServerRules.create(ServerCrypto.identityOf(serverId, secrets.current), "Den", 0, ada.member(), ids)
        .let { it.copy(members = it.members + bruno.member()) }
    private fun ServerStateW.text() = rooms.first { it.kind == RoomKind.TEXT }
    private fun ServerStateW.forum() = rooms.first { it.kind == RoomKind.FORUM }
    private fun ServerStateW.mod() = roles.first { it.name == "Moderator" }
    private fun rule(on: Trigger, vararg a: BotAction, cooldown: Int = 0) = BotRuleW(ids(), on, a.toList(), cooldown = cooldown)
    private fun say(text: String, room: String? = null) = BotAction.Say(listOf(text), room)
    private fun denied(block: () -> Unit): String = assertThrows(Denied::class.java) { block() }.message!!
    private fun steps(s: ServerStateW, r: BotRuleW, e: Bots.Event?) = Bots.steps(s, r, e, now, prague) { 0 }
    private fun wrote(s: ServerStateW, text: String, room: String = s.text().id, edited: Boolean = false) = Bots.Event.Wrote(bruno.member(), room, "msg", null, text, edited)

    private fun newBot(rules: List<BotRuleW>, name: String = "Clock"): ServerOp.PutBot {
        val k = Ed25519.generate()
        return ServerOp.PutBot(BotW(k.public.toHex(), name), rules, k.private)
    }

    // ── time ──

    @Test fun daily_findsTheLastAndNextRun_onChosenDaysOnly() {
        val t = Trigger.Daily(9 * 60, Trigger.WEEKDAYS, "Europe/Prague")
        val saturday = at(2026, 12, 26, 12, 0)
        assertEquals(at(2026, 12, 25, 9, 0), BotClock.last(t, 0, saturday))
        assertEquals(at(2026, 12, 28, 9, 0), BotClock.next(t, 0, saturday))
        assertEquals(at(2026, 12, 22, 9, 0), BotClock.last(t, 0, now))
        assertEquals("to the millisecond", at(2026, 12, 22, 9, 0), BotClock.last(t, 0, at(2026, 12, 22, 9, 0)))
        assertNull("switched on after today's time", BotClock.last(t, at(2026, 12, 22, 10, 0), now))
        val monday = Trigger.Daily(0, 1, "Europe/Prague")
        assertEquals(at(2026, 12, 21, 0, 0), BotClock.last(monday, 0, now))
        assertEquals(at(2026, 12, 28, 0, 0), BotClock.next(monday, 0, now))
    }

    @Test fun daily_keepsItsClockTime_whenDaylightSavingChanges() {
        val t = Trigger.Daily(9 * 60, zone = "Europe/Prague")
        val before = BotClock.next(t, 0, at(2026, 3, 28, 8, 0))!!
        val after = BotClock.next(t, 0, before)!!
        assertEquals(23 * 3_600_000L, after - before)
        // 02:30 doesn't exist that night, and exists twice in October. Either way it runs exactly once.
        val night = Trigger.Daily(2 * 60 + 30, zone = "Europe/Prague")
        assertEquals(at(2026, 3, 29, 3, 30), BotClock.next(night, 0, at(2026, 3, 29, 0, 0)))
        val october = BotClock.next(night, 0, at(2026, 10, 25, 0, 0))!!
        assertEquals(at(2026, 10, 26, 2, 30), BotClock.next(night, 0, october))
    }

    @Test fun everyAndOnce_countFromWhenTheyWereSwitchedOn() {
        val e = Trigger.Every(30)
        val m = 60_000L
        assertNull(BotClock.last(e, now, now + 29 * m))
        assertEquals(now + 30 * m, BotClock.last(e, now, now + 59 * m))
        assertEquals(now + 30 * m, BotClock.next(e, now, now))
        assertEquals("only the latest of many missed runs", now + 600 * m, BotClock.last(e, now, now + 601 * m))
        val o = Trigger.Once(now + 5 * m)
        assertNull(BotClock.last(o, now, now))
        assertEquals(now + 5 * m, BotClock.last(o, now, now + 9 * m))
        assertNull(BotClock.next(o, now, now + 5 * m))
        assertNull("set in the past", BotClock.last(Trigger.Once(now - m), now, now))
    }

    @Test fun runId_isTheSameOnEveryPhone_andDiffersPerTime() {
        assertEquals(BotClock.op("r", 5, 0), BotClock.op("r", 5, 0))
        assertEquals(3, setOf(BotClock.op("r", 5, 0), BotClock.op("r", 6, 0), BotClock.op("r", 5, 1)).size)
    }

    // ── triggers ──

    @Test fun keywords_ignoreCaseAndAccents_andKnowWholeWords() {
        assertTrue(Bots.says("Dobré RÁNO všem", "rano", true))
        assertFalse(Bots.says("Granola", "ano", true))
        assertTrue(Bots.says("Granola", "ano", false))
        assertTrue(Bots.says("grano ano", "ano", true))
        assertTrue(Bots.says("try !rules, please", "!rules", true))
        assertFalse(Bots.says("anything", "  ", false))
    }

    @Test fun keyword_hearsPublicRooms_andPrivateOnesOnlyWhenPicked() {
        val s0 = den()
        val secret = RoomW("secret-room", "staff", overrides = mapOf(RoleW.EVERYONE to OverrideW(deny = Perm.VIEW)))
        val s = s0.copy(rooms = s0.rooms + secret)
        val all = rule(Trigger.Keyword(listOf("hey")), say("yo"))
        assertTrue(Bots.matches(s, all, wrote(s, "hey")))
        assertFalse(Bots.matches(s, all, wrote(s, "hey", secret.id)))
        assertTrue(Bots.matches(s, rule(Trigger.Keyword(listOf("hey"), listOf(secret.id)), say("yo")), wrote(s, "hey", secret.id)))
        assertFalse(Bots.matches(s, all.copy(enabled = false), wrote(s, "hey")))
    }

    @Test fun wordFilter_alsoCatchesEdits_withoutAnsweringThem() {
        val s = den()
        val filter = rule(Trigger.Keyword(listOf("spam")), BotAction.Delete, say("No spam, {name}"))
        val edit = wrote(s, "spam", edited = true)
        assertTrue(Bots.matches(s, filter, edit))
        assertEquals(listOf(Bots.Step.Post(s.text().id, Body.Delete("msg"))), steps(s, filter, edit))
        assertFalse(Bots.matches(s, rule(Trigger.Keyword(listOf("spam")), say("hm")), edit))
    }

    @Test fun reactionRole_isTakenBackWithTheReaction() {
        val s = den()
        val r = rule(Trigger.Reacted(s.text().id, "❤", "msg"), BotAction.Role(s.mod().id), say("Welcome aboard"))
        val on = Bots.Event.Reacted(bruno.member(), s.text().id, "msg", null, "❤\uFE0F", back = false)
        assertTrue(Bots.matches(s, r, on))
        assertEquals(Bots.Step.Role(bruno.id, s.mod().id, true), steps(s, r, on).first())
        assertEquals(listOf(Bots.Step.Role(bruno.id, s.mod().id, false)), steps(s, r, on.copy(back = true)))
        assertFalse(Bots.matches(s, r, on.copy(message = "other")))
        assertFalse(Bots.matches(s, rule(Trigger.Reacted(s.text().id, "❤"), say("hi")), on.copy(back = true)))
    }

    // ── actions ──

    @Test fun blanks_areFilledOnce_andANameCannotCallEveryone() {
        val s = den()
        assertEquals("Hi Ada, Den has 2 people. Tuesday 22 December 2026, 12:00 in general",
            Bots.fill("Hi {name}, {server} has {members} people. {day} {date}, {time} in {room}", s, s.text(), "Ada", now, prague))
        assertEquals("{server}", Bots.fill("{name}", s, null, "{server}", now, prague))
        assertFalse(Bots.fill("Hi @{name}", s, null, "Everyone", now, prague).contains("@everyone", ignoreCase = true))
        assertTrue(Bots.fill("@everyone up!", s, null, null, now, prague).startsWith("@everyone"))
    }

    @Test fun say_answersInTheThread_andOpensForumPosts() {
        val s = den()
        val r = rule(Trigger.Keyword(listOf("x")), BotAction.Say(listOf("a"), reply = true))
        val inThread = (steps(s, r, wrote(s, "x").copy(thread = "root")).single() as Bots.Step.Post).body as Body.Text
        assertEquals("root", inThread.threadRoot)
        assertEquals("msg", inThread.replyTo)
        val onPost = (steps(s, r, wrote(s, "x", s.forum().id)).single() as Bots.Step.Post).body as Body.Text
        assertEquals("a forum post is answered under it", "msg", onPost.threadRoot)
        val daily = rule(Trigger.Every(60), BotAction.Say(listOf("Go"), s.forum().id, title = "Thread for {date}"))
        assertEquals("Thread for 22 December 2026", ((steps(s, daily, null).single() as Bots.Step.Post).body as Body.Text).title)
        assertTrue("its room is gone", steps(s.copy(rooms = listOf(s.text())), daily, null).isEmpty())
    }

    // ── who may ──

    @Test fun bot_needsThePermission_andItsOwnKey() {
        val s = den()
        val ok = newBot(listOf(rule(Trigger.Daily(540), say("Morning", s.text().id))))
        assertEquals("You can't manage bots", denied { ServerRules.reduce(s, HostPrivateW(), bruno.identity, ok, now) })
        val o = ServerRules.reduce(s, HostPrivateW(), ada.identity, ok, now)
        assertEquals("Clock", o.state.bots.single().name)
        assertEquals(ada.id, o.state.bots.single().by)
        assertEquals(now, o.private.bots.single().rules.single().since)
        assertEquals("Bad bot", denied { ServerRules.reduce(s, HostPrivateW(), ada.identity, ok.copy(key = Ed25519.generate().private), now) })
        assertEquals("That bot is gone", denied { ServerRules.reduce(s, HostPrivateW(), ada.identity, ok.copy(key = null), now) })
    }

    @Test fun savingAgain_keepsTheKeyAndTheClock_unlessTheTimeChanged() {
        val s = den()
        val op = newBot(listOf(rule(Trigger.Every(60), say("tick", s.text().id))))
        val first = ServerRules.reduce(s, HostPrivateW(), ada.identity, op, now)
        fun again(r: BotRuleW) = ServerRules.reduce(first.state, first.private, ada.identity, op.copy(rules = listOf(r), key = null), now + 1000)
        val text = again(op.rules[0].copy(actions = listOf(say("tock", s.text().id))))
        assertEquals(now, text.private.bots[0].rules[0].since)
        assertEquals(op.key!!.toList(), text.private.bots[0].key!!.toList())
        assertEquals("rules alone don't concern members", first.state.version, text.state.version)
        assertEquals(now + 1000, again(op.rules[0].copy(on = Trigger.Every(30))).private.bots[0].rules[0].since)
        assertEquals(now + 1000, again(op.rules[0].copy(enabled = false)).private.bots[0].rules[0].since)
    }

    @Test fun bot_cannotDoWhatItsMakerCannot() {
        val s0 = den()
        val helper = RoleW("role-helper", "Helper", position = 5, permissions = Perm.DEFAULT or Perm.MANAGE_BOTS)
        val s = s0.copy(roles = s0.roles + helper, members = listOf(ada.member(), bruno.member(helper.id)),
            rooms = s0.rooms + RoomW("secret-room", "staff", overrides = mapOf(RoleW.EVERYONE to OverrideW(deny = Perm.VIEW))))
        fun save(r: BotRuleW) = ServerRules.reduce(s, HostPrivateW(), bruno.identity, newBot(listOf(r)), now)
        save(rule(Trigger.Joined, say("Hi {name}", s.text().id)))
        assertEquals("You can't manage roles", denied { save(rule(Trigger.Joined, BotAction.Role(s.mod().id))) })
        assertEquals("You can't delete or pin messages there", denied { save(rule(Trigger.Keyword(listOf("x")), BotAction.Delete)) })
        assertEquals("A room in that rule is gone", denied { save(rule(Trigger.Joined, say("psst", "secret-room"))) })
        assertEquals("You can't mention everyone", denied { save(rule(Trigger.Joined, say("@everyone", s.text().id))) })
        val withRoles = s.copy(roles = s.roles.map { if (it.id == helper.id) it.copy(permissions = it.permissions or Perm.MANAGE_ROLES) else it })
        assertEquals("That role is above yours", denied { ServerRules.reduce(withRoles, HostPrivateW(), bruno.identity, newBot(listOf(rule(Trigger.Joined, BotAction.Role(s.mod().id)))), now) })
    }

    @Test fun nonsense_isRefused() {
        val s = den()
        val room = s.text().id
        fun save(r: BotRuleW) = ServerRules.reduce(s, HostPrivateW(), ada.identity, newBot(listOf(r)), now)
        assertEquals("The rule doesn't do anything yet", denied { save(rule(Trigger.Joined)) })
        assertEquals("That doesn't work with this trigger", denied { save(rule(Trigger.Every(60), BotAction.Delete)) })
        assertEquals("Pick a room to write in", denied { save(rule(Trigger.Joined, say("x"))) })
        assertEquals("Between 5 minutes and a week", denied { save(rule(Trigger.Every(1), say("x", room))) })
        assertEquals("Pick at least one day", denied { save(rule(Trigger.Daily(5, 0), say("x", room))) })
        assertEquals("Add a word to listen for", denied { save(rule(Trigger.Keyword(listOf(" ")), say("x"))) })
        assertEquals("Posts in a forum need a title", denied { save(rule(Trigger.Joined, say("x", s.forum().id))) })
        assertEquals("Bots can't talk in voice rooms", denied { save(rule(Trigger.Joined, say("x", s.rooms.first { it.kind == RoomKind.VOICE }.id))) })
    }

    @Test fun botAndMemberPictures_belongToTheirOwners() {
        val s0 = den()
        val op = newBot(emptyList())
        val s = ServerRules.reduce(s0, HostPrivateW(), ada.identity, op, now).state
        fun put(who: Person, key: String, size: Int = 10) = ServerRules.checkPost(s, who.id, ServerRules.ASSETS, Body.Asset(key, ByteArray(size)), null, null, now)
        put(ada, "avatar:${op.bot.id}")
        put(bruno, "look:${bruno.id}"); put(bruno, "motion:${bruno.id}", 24 * 1024)
        denied { put(bruno, "avatar:${op.bot.id}") }
        denied { put(ada, "look:${bruno.id}") }
        denied { put(bruno, "look:${bruno.id}", 1025) }
        denied { put(bruno, "backdrop") }
        put(ada, "backdrop", 64 * 1024)
    }

    @Test fun rules_surviveTheWire_andOldStatesStillOpen() {
        val s = den()
        val kit = BotKitW("b", null, listOf(
            rule(Trigger.Daily(1), say("a", "r")), rule(Trigger.Once(1), say("a", "r")), rule(Trigger.Every(5), say("a", "r")), rule(Trigger.Joined, BotAction.Role("x")),
            rule(Trigger.Keyword(listOf("w")), BotAction.Delete), rule(Trigger.Reacted("r", "e"), BotAction.Pin),
        ))
        val p = HostPrivateW(bots = listOf(kit))
        assertEquals(p, WireJson.decodeFromString(HostPrivateW.serializer(), WireJson.encodeToString(HostPrivateW.serializer(), p)))
        val old = WireJson.encodeToString(ServerStateW.serializer(), s)
        assertFalse("nothing new is sent until it's used", old.contains("\"bt\"") || old.contains("\"lk\""))
        assertEquals(s, WireJson.decodeFromString(ServerStateW.serializer(), old))
    }

    @Test fun withRole_changesOnlyWhatIsNeeded() {
        val s = den()
        val given = ServerRules.withRole(s, bruno.id, s.mod().id, true)!!
        assertEquals(listOf(s.mod().id), given.member(bruno.id)!!.roles)
        assertNotEquals(s.version, given.version)
        assertNull(ServerRules.withRole(given, bruno.id, s.mod().id, true))
        assertNull(ServerRules.withRole(s, bruno.id, RoleW.EVERYONE, true))
        assertNull(ServerRules.withRole(s, bruno.id, "gone", true))
    }
}
