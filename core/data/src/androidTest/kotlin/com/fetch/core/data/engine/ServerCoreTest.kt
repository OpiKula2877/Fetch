package com.fetch.core.data.engine

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fetch.core.common.SystemClock
import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.Schnorr
import com.fetch.core.crypto.X25519
import com.fetch.core.crypto.toHex
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.MessageEntity
import com.fetch.core.database.ServerEntity
import com.fetch.core.nostr.Filter
import com.fetch.core.nostr.NostrEvent
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.BotAction
import com.fetch.core.protocol.BotRuleW
import com.fetch.core.protocol.BotW
import com.fetch.core.protocol.Envelope
import com.fetch.core.protocol.Frame
import com.fetch.core.protocol.wire
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.FxW
import com.fetch.core.protocol.HostPrivateW
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.LocalKeys
import com.fetch.core.protocol.OverrideW
import com.fetch.core.protocol.Perm
import com.fetch.core.protocol.RoleW
import com.fetch.core.protocol.RoomW
import com.fetch.core.protocol.ServerOp
import com.fetch.core.protocol.ServerStateW
import com.fetch.core.protocol.Trigger
import com.fetch.core.protocol.WireJson
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/** Several phones with real databases talking over one in-memory relay. */
@RunWith(AndroidJUnit4::class)
class ServerCoreTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> })
    private val relay = FakeRelay()
    private val phones = mutableListOf<Phone>()

    @After fun tearDown() {
        phones.forEach { it.core.stop() }
        scope.cancel() // the in-memory databases go with the process; closing them would race with cancelled work
    }

    /** Keeps what a real relay keeps, forwards the rest, and can lose events on purpose. */
    private class FakeRelay {
        val stored = CopyOnWriteArrayList<NostrEvent>()
        val phones = CopyOnWriteArrayList<Phone>()
        @Volatile var drop: (NostrEvent) -> Boolean = { false }
        var biggest = 0

        fun publish(ev: NostrEvent) {
            biggest = maxOf(biggest, ev.content.length)
            if (drop(ev)) return
            if (ev.kind < 20_000 && stored.none { it.id == ev.id }) stored += ev
            phones.forEach { it.offer(ev) }
        }
    }

    private inner class Phone(override val name: String) : ServerNet, ServerSelf, ServerHooks {
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, FetchDatabase::class.java).build()
        private val signPair = Ed25519.generate()
        private val dhPair = X25519.generate()
        private val inboxKey = Schnorr.generatePrivateKey()
        override val keys = LocalKeys(
            signPair.private, dhPair.private, inboxKey,
            IdentityW(signPair.public.toHex(), dhPair.public.toHex(), Schnorr.publicKey(inboxKey).toHex()),
        )
        val id = keys.identity.sign
        override val ready = true
        override val avatar: ByteArray? = Rand.bytes(3_000)
        override var look: ByteArray? = null
        override var motion: ByteArray? = null
        override val events = MutableSharedFlow<NostrEvent>(extraBufferCapacity = 5_000)
        override val connected = MutableStateFlow(false)
        private val subs = java.util.concurrent.ConcurrentHashMap<String, List<Filter>>()
        private val pending = CopyOnWriteArrayList<Triple<NostrEvent, String?, String>>()
        val errors = CopyOnWriteArrayList<String>()
        val news = CopyOnWriteArrayList<String>()
        val requests = CopyOnWriteArrayList<String>()
        val typed = CopyOnWriteArrayList<String>()
        val notified = CopyOnWriteArrayList<String>()
        val seated = java.util.concurrent.ConcurrentHashMap<String, String>()
        var probed = 0
        override suspend fun voice(conversationId: String, who: IdentityW, tag: String, inside: Boolean) {
            if (inside) seated[who.sign] = conversationId else seated.remove(who.sign)
        }
        override suspend fun voiceProbe(serverId: String) { probed++ }
        val direct = CopyOnWriteArrayList<Pair<String, Frame>>()
        override suspend fun direct(from: IdentityW, frame: Frame) { direct += from.sign to frame }
        override var openConversation: String? = null

        val core = ServerCore(
            db, this, this, this, SystemClock, scope,
            ServerTiming(beat = 400, takeover = 2_000, alive = 1_500, check = 500, gap = 200, settle = 200, bulkGap = 1, resync = 60_000, tick = 80, backlogWindow = 600, backlogSettle = 150),
        )

        init { phones += this; relay.phones += this }

        fun online() {
            connected.value = true
            core.start()
            subs[INBOX] = listOf(Filter(kinds = listOf(NostrEvent.KIND_WRAP), pTags = listOf(keys.identity.inbox)))
            relay.stored.filter { matches(it, subs[INBOX]!!) }.forEach(::take)
            scope.launch { pending.forEach { relay.publish(it.first) } }
        }

        fun offline() {
            connected.value = false
            core.stop()
            subs.clear()
        }

        private fun matches(ev: NostrEvent, f: List<Filter>) = f.any { (it.kinds == null || ev.kind in it.kinds!!) && it.pTags!!.contains(ev.tag("p")) }

        fun offer(ev: NostrEvent) { if (connected.value && subs.values.any { matches(ev, it) }) take(ev) }

        /** The messaging engine's part: our own inbox is opened there. */
        private fun take(ev: NostrEvent) {
            if (ev.tag("p") == keys.identity.inbox) scope.launch {
                if (db.events().markProcessed(com.fetch.core.database.ProcessedEventEntity(ev.id, 1)) == -1L) return@launch
                val o = Envelope.open(keys, ev.content)
                (o.frame as? Frame.ServerChunk)?.let { core.onFrame(o.from, it) }
            } else events.tryEmit(ev)
        }

        override fun subscribe(id: String, filters: List<Filter>) {
            subs[id] = filters
            relay.stored.filter { matches(it, filters) }.shuffled().forEach(::take)
        }
        override fun unsubscribe(id: String) { subs.remove(id) }
        override suspend fun wrap(keys: LocalKeys, to: Transport.Target, frame: Frame, messageId: String?, track: Boolean): NostrEvent {
            val ev = NostrEvent.sign(Schnorr.generatePrivateKey(), SystemClock.now() / 1000, NostrEvent.KIND_WRAP, listOf(listOf("p", to.inbox)), Envelope.seal(keys, to.dh, frame, SystemClock.now()))
            if (track) pending += Triple(ev, messageId, to.id)
            return ev
        }
        override suspend fun publish(event: NostrEvent, messageId: String?, tracked: Boolean): Boolean {
            if (!connected.value) return false
            relay.publish(event)
            return true
        }
        override suspend fun ack(messageIds: List<String>, recipientId: String) { pending.removeAll { it.second in messageIds && it.third == recipientId } }
        override suspend fun forget(messageIds: List<String>) { pending.removeAll { it.second in messageIds } }

        override suspend fun message(server: ServerEntity, conversationId: String, room: String, author: String, text: String, thread: String?) { notified += text }
        override fun joinRequest(server: ServerEntity, name: String) { requests += name }
        override fun news(server: ServerEntity, text: String) { news += text }
        override fun typing(conversationId: String, name: String, active: Boolean) { if (active) typed += name }
        override fun error(text: String) { errors += text }
        override fun saveMedia(id: String, mime: String, bytes: ByteArray): String? = null
        override suspend fun markRead(conversationId: String) = Unit

        // Shortcuts
        suspend fun row(server: String) = db.servers().get(server)
        suspend fun state(server: String): ServerStateW? = row(server)?.stateJson?.let { WireJson.decodeFromString(ServerStateW.serializer(), it) }
        suspend fun private(server: String): HostPrivateW? = row(server)?.privateJson?.let { WireJson.decodeFromString(HostPrivateW.serializer(), it) }
        suspend fun log(conv: String): List<MessageEntity> = db.messages().observeTimeline(conv, 10_000).first().filter { it.kind != "SYSTEM" }.reversed()
        suspend fun texts(conv: String) = log(conv).filter { !it.deleted }.map { it.body }
        suspend fun say(conv: String, text: String) = core.post(conv, Body.Text(text))
    }

    private companion object { const val INBOX = "own" }

    private suspend fun until(what: String, ms: Long = 15_000, check: suspend () -> Boolean) {
        val end = SystemClock.now() + ms
        while (SystemClock.now() < end) { if (check()) return; delay(40) }
        fail("Timed out: $what")
    }

    private suspend fun Phone.general(server: String) = ServerCore.roomConversation(server, state(server)!!.rooms.first { it.name == "general" }.id)

    init { EngineTrace.enabled = true }

    private suspend fun joinAll(host: Phone, server: String, vararg guests: Phone, ms: Long = 15_000) = guests.forEach { g ->
        val code = host.core.invite(server, 1, 0)
        g.core.join(code)
        until("${g.name} asks to join") { host.private(server)?.requests?.any { it.id == g.id } == true }
        assertEquals("PENDING", g.row(server)!!.status)
        host.core.admin(server, ServerOp.Decide(g.id, true))
        until("${g.name} is in", ms) { g.row(server)?.status == "ACTIVE" && (g.row(server)?.syncedAt ?: 0) > 0 }
    }

    @Test fun invite_approve_chat_andPictures() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val server = ada.core.create("Den", 0)
        val room = ada.general(server)
        ada.say(room, "before you came")
        joinAll(ada, server, bruno)
        assertTrue(ada.requests.contains("Bruno"))
        until("history") { bruno.texts(room) == listOf("before you came") }
        bruno.say(room, "hello")
        until("delivered") { ada.texts(room).last() == "hello" && bruno.log(room).last().state == "DELIVERED" }
        ada.say(room, "hi Bruno")
        until("live") { bruno.texts(room).last() == "hi Bruno" }
        assertTrue("host tells about new messages", ada.notified.contains("hello"))
        assertFalse("old history isn't news", bruno.notified.contains("before you came"))
        bruno.core.typing(room, true)
        until("typing") { ada.typed.contains("Bruno") }
        until("pictures of both") { listOf(ada, bruno).all { p -> p.db.servers().observeAssets(server).first().count { it.assetKey.startsWith("avatar:") } == 2 } }
        assertTrue("events stay under 64 KB, biggest was ${relay.biggest}", relay.biggest < 63_000)
    }

    @Test fun edits_reactions_votes_pins_deletes_reachEveryone() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val cleo = Phone("Cleo").apply { online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno, cleo)
        val room = ada.general(server)
        val m = bruno.say(room, "frist")
        val poll = ada.core.post(room, Body.Poll("Pizza?", listOf("Yes", "No")))
        until("both there") { cleo.log(room).size == 2 }
        bruno.core.post(room, Body.Edit(m, "first"))
        cleo.core.post(room, Body.React(m, "🔥"))
        cleo.core.post(room, Body.Vote(poll, listOf(0)))
        cleo.core.post(room, Body.Vote(poll, listOf(1)))
        bruno.core.post(room, Body.Vote(poll, listOf(1)))
        ada.core.post(room, Body.Pin(m, true))
        listOf(ada, bruno, cleo).forEach { p ->
            until("${p.name} sees it all") {
                val e = p.db.messages().get(m)!!
                val votes = p.db.servers().observeVotes(room).first()
                e.body == "first" && e.pinnedAt != null && p.db.reactions().observeForConversation(room).first().size == 1 &&
                    votes.size == 2 && votes.all { it.choice == 1 }
            }
        }
        // Not allowed: a member editing or deleting somebody else's message.
        cleo.core.post(room, Body.Delete(m))
        until("refused") { cleo.errors.isNotEmpty() }
        assertFalse(ada.db.messages().get(m)!!.deleted)
        ada.core.post(room, Body.Delete(m))
        listOf(ada, bruno, cleo).forEach { p ->
            until("${p.name} forgets it") { p.db.messages().get(m)!!.let { it.deleted && it.body.isEmpty() } }
            val left = p.db.servers().logTargeting(server, room.substringAfterLast(':'), m) + p.db.servers().logByOp(server, m)!!
            assertTrue("text is gone from the log too", left.none { it.body.contains("first") || it.body.contains("frist") })
        }
    }

    @Test fun offline_membersCatchUp_andHostAnswersWhatWaited() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno)
        val room = ada.general(server)
        bruno.offline()
        repeat(25) { ada.say(room, "m$it") }
        bruno.online()
        until("catches up") { bruno.texts(room) == (0 until 25).map { "m$it" } }
        // The host is away: messages wait on relays, in order.
        ada.offline()
        repeat(5) { bruno.say(room, "w$it"); delay(5) }
        delay(300)
        assertEquals("SENDING", bruno.log(room).last().state)
        ada.online()
        until("host collects them") { ada.texts(room).takeLast(5) == (0 until 5).map { "w$it" } }
        until("and confirms") { bruno.log(room).filter { it.mine }.all { it.state == "DELIVERED" } }
    }

    @Test fun aServerCanBeTurnedOff_andOnAgain() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno)
        val room = ada.general(server)
        ada.say(room, "one")
        until("there") { bruno.texts(room) == listOf("one") }
        try { bruno.core.pause(server, true); fail("only the owner may") } catch (_: FetchException) { }

        ada.core.pause(server, true)
        until("he hears it at once") { bruno.row(server)!!.let { it.paused && it.lastBeat == 0L } }
        assertFalse("nothing runs here", ada.row(server)!!.hosting)
        bruno.say(room, "two"); ada.say(room, "three")
        delay(1_500)
        assertEquals("nobody answers", "SENDING", bruno.log(room).last().state)
        // It stays off, whatever happens to the phone.
        ada.offline(); ada.online()
        delay(2_000)
        assertTrue(ada.row(server)!!.let { it.paused && !it.hosting })
        assertEquals("SENDING", bruno.log(room).last().state)

        ada.core.pause(server, false)
        until("everything that waited", 25_000) { listOf(ada, bruno).all { p -> p.texts(room).let { it.size == 3 && it.toSet() == setOf("one", "two", "three") } } }
        until("and it is confirmed") { listOf(ada, bruno).all { p -> p.log(room).filter { it.mine }.all { it.state == "DELIVERED" } } }
        until("it is on for him too") { bruno.row(server)!!.let { !it.paused && it.lastBeat > 0 } }

        // Deleting one that is off still reaches everybody.
        ada.core.pause(server, true)
        until("off again") { bruno.row(server)!!.paused }
        ada.core.admin(server, ServerOp.Close)
        assertNull(ada.row(server))
        until("he is told") { bruno.row(server)!!.status == "REMOVED" }
    }

    @Test fun aServerTurnedOff_goesOnAtTheBackup() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val cleo = Phone("Cleo").apply { online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno, cleo)
        val room = ada.general(server)
        ada.core.admin(server, ServerOp.SetBackup(bruno.id))
        until("asked") { bruno.state(server)!!.backupInvited == bruno.id }
        bruno.core.admin(server, ServerOp.AnswerBackup(true))
        until("has the kit") { bruno.row(server)!!.secretsJson != null && cleo.state(server)!!.backup == bruno.id }
        ada.core.pause(server, true)
        until("Bruno hosts") { bruno.row(server)!!.hosting }
        cleo.say(room, "still up?")
        until("it is") { bruno.texts(room) == listOf("still up?") && cleo.log(room).last().state == "DELIVERED" && !cleo.row(server)!!.paused }
        until("Ada reads along") { ada.texts(room) == listOf("still up?") }
        delay(2_500)
        assertTrue("she doesn't take it back by herself", bruno.row(server)!!.hosting && ada.row(server)!!.let { it.paused && !it.hosting })
        ada.core.pause(server, false)
        until("Ada hosts again", 25_000) { ada.row(server)!!.hosting && !bruno.row(server)!!.hosting }
        cleo.say(room, "good")
        until("nothing lost") { listOf(ada, bruno, cleo).all { it.texts(room) == listOf("still up?", "good") } }
    }

    @Test fun anyMemberKeepsAServerGoing_andTheHostFilesItAll() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val cleo = Phone("Cleo").apply { online() }
        val dora = Phone("Dora").apply { online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno, cleo, dora)
        val room = ada.general(server)
        ada.core.admin(server, ServerOp.PutRole(RoleW("role-inner", "inner", position = 1)))
        ada.core.admin(server, ServerOp.PutRoom(RoomW("room-quiet", "quiet", overrides = mapOf(RoleW.EVERYONE to OverrideW(deny = Perm.VIEW), "role-inner" to OverrideW(allow = Perm.VIEW or Perm.SEND)))))
        ada.core.admin(server, ServerOp.SetRoles(cleo.id, listOf("role-inner"))); ada.core.admin(server, ServerOp.SetRoles(dora.id, listOf("role-inner")))
        val quiet = ServerCore.roomConversation(server, "room-quiet")
        until("the two see it") { listOf(cleo, dora).all { it.db.conversations().get(quiet) != null } }
        // Dora misses a part of the history, and the relays don't have it any more.
        dora.offline()
        repeat(12) { ada.say(room, "old $it") }
        until("there") { listOf(bruno, cleo).all { it.texts(room).size == 12 } }
        relay.stored.clear()
        try { bruno.core.stand(server, true); fail("its host is there") } catch (_: FetchException) { }
        try { ada.core.stand(server, true); fail("it's hers") } catch (_: FetchException) { }

        ada.core.pause(server, true)
        until("off") { listOf(bruno, cleo).all { it.row(server)!!.paused } }
        val first = cleo.say(room, "anybody?")
        delay(600); assertEquals("nobody shows it yet", 12, bruno.texts(room).size)
        bruno.core.stand(server, true)
        until("what waited shows") { bruno.texts(room).lastOrNull() == "anybody?" && cleo.log(room).last().state == "DELIVERED" }
        assertTrue("he got nothing a host has", bruno.row(server)!!.let { it.secretsJson == null && !it.hosting })
        assertTrue(cleo.news.toString(), cleo.news.any { it == "Bruno is hosting now" })
        dora.online()
        until("Dora has it all from Bruno", 20_000) { dora.texts(room) == (0..11).map { "old $it" } + "anybody?" }

        // Reactions, edits and deletes work, by everybody's own copy of the rules.
        val mine = bruno.say(room, "typo")
        until("there") { cleo.texts(room).last() == "typo" && ada.texts(room).last() == "typo" }
        bruno.core.submit(room, Rand.bytes(16).toHex(), Body.Edit(mine, "fixed")); cleo.core.submit(room, Rand.bytes(16).toHex(), Body.React(mine, "x"))
        dora.core.submit(room, Rand.bytes(16).toHex(), Body.Delete(first)) // not hers
        until("edited") { listOf(ada, cleo, dora).all { it.texts(room).last() == "fixed" } }
        until("reacted") { listOf(ada, bruno, dora).all { it.db.reactions().of(mine).isNotEmpty() } }
        delay(500); assertTrue("and Dora can't delete hers", listOf(ada, bruno, cleo).all { "anybody?" in it.texts(room) })
        // A private room goes on for those who may read it, and stays hidden from the one who hosts.
        cleo.say(quiet, "psst")
        until("Dora reads it") { dora.texts(quiet) == listOf("psst") }
        assertTrue(bruno.db.servers().waiting(server).none { it.roomId == "room-quiet" })

        // Two at once settle on one.
        cleo.core.stand(server, true); assertEquals("he is there already", bruno.id, cleo.row(server)!!.standIn)
        // Cleo is gone for good when the owner is back, and the relays lost what she sent. The others still have it.
        cleo.offline(); relay.stored.clear()
        val want = (0..11).map { "old $it" } + listOf("anybody?", "fixed")
        ada.core.pause(server, false)
        until("Bruno steps aside", 25_000) { bruno.row(server)!!.let { it.standIn == null && !it.paused } && ada.row(server)!!.serves() }
        until("all filed") { listOf(ada, bruno, dora).all { p -> p.texts(room) == want && p.log(room).all { it.seq > 0 } && p.db.servers().waiting(server).none { it.roomId != "room-quiet" && it.about != first } } } // her refused delete went with the relays
        assertEquals("in the same places", ada.db.servers().hashes(server, ServerCore.parseRoom(room)!!.second, 10_000), dora.db.servers().hashes(server, ServerCore.parseRoom(room)!!.second, 10_000))
        until("the reaction too") { ada.db.reactions().of(mine).isNotEmpty() }
        until("and the private room") { ada.texts(quiet) == listOf("psst") }
        dora.say(room, "back to normal")
        until("it goes on") { listOf(ada, bruno).all { it.texts(room).last() == "back to normal" } && dora.log(room).last().state == "DELIVERED" }
    }

    private fun ServerEntity.serves() = hosting && !paused

    @Test fun aServerWhoseHostIsOff_canBeLeft_andTheHostHearsLater() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno)
        val room = ada.general(server)
        ada.say(room, "hello")
        until("history") { bruno.texts(room) == listOf("hello") }
        ada.offline()
        bruno.core.drop(server)
        assertNull("gone right away", bruno.row(server))
        assertTrue("with its history", bruno.log(room).isEmpty())
        ada.say(room, "anybody?")
        assertNotNull("the host doesn't know yet", ada.state(server)!!.member(bruno.id))
        ada.online()
        until("the host hears") { ada.state(server)!!.member(bruno.id) == null }
        delay(600)
        assertNull("and it stays away", bruno.row(server))
        // A server we were never let into has nobody to tell.
        val other = ada.core.create("Attic", 0)
        bruno.core.join(ada.core.invite(other, 1, 0))
        bruno.core.drop(other)
        assertNull(bruno.row(other))
        // One's own is deleted, not dropped.
        assertTrue(runCatching { ada.core.drop(server) }.isFailure)
        assertNotNull(ada.row(server))
    }

    private fun bot(vararg rules: BotRuleW): ServerOp.PutBot {
        val k = Ed25519.generate()
        return ServerOp.PutBot(BotW(k.public.toHex(), "Clock"), rules.toList(), k.private)
    }

    private fun rule(on: Trigger, vararg a: BotAction, late: Boolean = false) = BotRuleW(Rand.bytes(8).toHex(), on, a.toList(), late = late)

    @Test fun bots_speakOnTime_greet_filterWords_andGiveRoles() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val server = ada.core.create("Den", 0)
        val room = ada.general(server)
        val roomId = room.substringAfterLast(':')
        val mod = ada.state(server)!!.roles.first { it.name == "Moderator" }.id
        val poll = ada.say(room, "React for the role")
        val at = SystemClock.now() + 4_000
        val op = bot(
            rule(Trigger.Once(at), BotAction.Say(listOf("It is time in {server}"), roomId)),
            rule(Trigger.Joined, BotAction.Say(listOf("Hi {name}"), roomId)),
            rule(Trigger.Keyword(listOf("spam")), BotAction.Delete, BotAction.Say(listOf("Not here, {name}"))),
            rule(Trigger.Reacted(roomId, "🔑", poll), BotAction.Role(mod)),
        )
        ada.core.admin(server, op)
        assertEquals(at, ada.core.nextBotRun.value)
        joinAll(ada, server, bruno)
        until("greeted") { bruno.texts(room).contains("Hi Bruno") }
        val greeting = bruno.log(room).first { it.body == "Hi Bruno" }
        assertEquals(op.bot.id, greeting.senderId)
        assertEquals("Clock", greeting.senderName)
        assertEquals("members see the bot, not its rules", listOf("Clock"), bruno.state(server)!!.bots.map { it.name })
        assertTrue(bruno.private(server)?.bots.orEmpty().isEmpty())

        until("on time") { bruno.texts(room).contains("It is time in Den") }
        val said = ada.log(room).first { it.body.startsWith("It is time") }.createdAt
        assertTrue("${said - at} ms late", said - at in 0..2_000)
        assertNull(ada.core.nextBotRun.value)

        val bad = bruno.say(room, "buy SPAM now")
        until("filtered") { bruno.db.messages().get(bad)!!.deleted && bruno.texts(room).contains("Not here, Bruno") }
        assertEquals("even a message that's gone takes the host's time, or the answer would stand above it",
            bruno.db.servers().logByOp(server, bad)!!.at, bruno.db.messages().get(bad)!!.createdAt)
        bruno.core.post(room, Body.React(poll, "🔑"))
        until("role given") { bruno.state(server)!!.member(bruno.id)!!.roles == listOf(mod) }
        // Moderators may invite; the rules of bots still aren't theirs to see.
        assertTrue(ada.private(server)!!.bots.single().key != null)
        bruno.core.post(room, Body.React(poll, "🔑", remove = true))
        until("role taken back") { bruno.state(server)!!.member(bruno.id)!!.roles.isEmpty() }
        assertEquals("said once each", 1, ada.texts(room).count { it.startsWith("It is time") })
        // A member can't make bots.
        try { bruno.core.admin(server, bot()); fail("allowed") } catch (e: FetchException) { assertEquals("You can't manage bots", e.message) }
        ada.core.admin(server, ServerOp.DeleteBot(op.bot.id))
        until("gone") { bruno.state(server)!!.bots.isEmpty() }
        ada.say(room, "spam is fine now")
        until("rules went with it") { bruno.texts(room).last() == "spam is fine now" }
    }

    @Test fun botManager_worksFromAMembersPhone_andTheBackupCarriesOn() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val cleo = Phone("Cleo").apply { online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno, cleo)
        val room = ada.general(server)
        val roomId = room.substringAfterLast(':')
        val keeper = RoleW("role-keeper", "Keeper", position = 5, permissions = Perm.DEFAULT or Perm.MANAGE_BOTS)
        ada.core.admin(server, ServerOp.PutRole(keeper))
        ada.core.admin(server, ServerOp.SetRoles(cleo.id, listOf(keeper.id)))
        until("Cleo may") { cleo.state(server)!!.member(cleo.id)!!.roles == listOf(keeper.id) }
        val echo = rule(Trigger.Keyword(listOf("!ping")), BotAction.Say(listOf("pong")))
        val op = bot(echo)
        cleo.core.admin(server, op)
        until("rules reach the manager, without the key") { cleo.private(server)?.bots?.singleOrNull()?.let { it.rules.size == 1 && it.key == null } == true }
        cleo.core.admin(server, ServerOp.TryRule(op.bot.id, echo.id))
        until("told why nothing happened") { cleo.errors.any { it.contains("nothing to try") } }
        ada.core.admin(server, ServerOp.SetBackup(bruno.id))
        until("asked") { bruno.state(server)!!.backupInvited == bruno.id }
        bruno.core.admin(server, ServerOp.AnswerBackup(true))
        until("backup holds the bot") { bruno.private(server)?.bots?.singleOrNull()?.key != null }

        // Due while nobody hosts: the backup sends it when it takes over, exactly once.
        val due = SystemClock.now() + 900
        ada.core.admin(server, op.copy(rules = listOf(echo, rule(Trigger.Once(due), BotAction.Say(listOf("still here"), roomId))), key = null))
        until("backup has it") { bruno.private(server)!!.bots.single().rules.size == 2 }
        ada.offline()
        until("the backup speaks for the bot") { cleo.texts(room).contains("still here") }
        cleo.say(room, "!ping")
        until("and answers") { cleo.texts(room).contains("pong") }
        ada.online()
        until("Ada hosts again") { ada.row(server)!!.hosting && !bruno.row(server)!!.hosting }
        cleo.say(room, "!ping please")
        until("answers from home") { cleo.texts(room).count { it == "pong" } == 2 }
        assertEquals(1, ada.texts(room).count { it == "still here" })
    }

    @Test fun profileLooks_travelAsAssets_onlyWhenTheyChange() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { look = "{}".toByteArray(); online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno)
        suspend fun keys() = ada.db.servers().observeAssets(server).first().map { it.assetKey }.toSet()
        until("look arrives") { "look:${bruno.id}" in keys() }
        val head = ada.db.servers().head(server, "assets")
        bruno.core.profileChanged()
        delay(600)
        assertEquals("nothing changed, nothing sent", head, ada.db.servers().head(server, "assets"))
        bruno.look = null
        bruno.motion = Rand.bytes(500)
        bruno.core.profileChanged()
        until("replaced") { keys().let { "look:${bruno.id}" !in it && "motion:${bruno.id}" in it } }
    }

    @Test fun lostEvents_areNoticedAndFetched_corruptionIsRepaired() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno)
        val room = ada.general(server)
        val roomId = room.substringAfterLast(':')
        var n = 0
        // The relay loses a third of everything stored.
        relay.drop = { it.kind == NostrEvent.KIND_WRAP && n++ % 3 == 0 }
        repeat(20) { ada.say(room, "m$it") }
        delay(300)
        relay.drop = { false }
        until("gaps filled") { bruno.texts(room) == (0 until 20).map { "m$it" } }
        // A row silently differs from everyone else's: only hashes can tell.
        val e = bruno.db.servers().logAt(server, roomId, 7)!!
        bruno.db.servers().putLog(e.copy(opId = "bogus", body = "{}", hash = "00"))
        assertNotEquals(ada.db.servers().hashes(server, roomId, 100), bruno.db.servers().hashes(server, roomId, 100))
        bruno.core.requestSync(server)
        until("repaired") { ada.db.servers().hashes(server, roomId, 100) == bruno.db.servers().hashes(server, roomId, 100) }
    }

    @Test fun kicked_losesAccess_andNeedsANewApproval() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val cleo = Phone("Cleo").apply { online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno, cleo)
        val room = ada.general(server)
        ada.say(room, "all three")
        until("both read") { bruno.texts(room).size == 1 && cleo.texts(room).size == 1 }
        val oldKeys = bruno.db.servers().keys(server)
        ada.core.admin(server, ServerOp.Kick(bruno.id))
        until("Bruno is told") { bruno.row(server)?.status == "REMOVED" }
        assertTrue("keys are gone from his phone", bruno.db.servers().keys(server).isEmpty())
        until("Cleo has new keys") { cleo.row(server)!!.epoch == 2L }
        ada.say(room, "without Bruno")
        until("Cleo reads on") { cleo.texts(room).last() == "without Bruno" }
        // Even a modified app that kept the old keys can't open anything new.
        val newKey = ada.db.servers().keys(server).first { it.epoch == 2L }
        assertTrue(oldKeys.none { it.keyBytes.contentEquals(newKey.keyBytes) })
        // The old code was used up; a new one needs a new approval.
        joinAll(ada, server, bruno)
        until("back with history") { bruno.texts(room).last() == "without Bruno" }
    }

    @Test fun privateRoom_staysInvisible_untilARoleOpensIt() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno)
        val mod = ada.state(server)!!.roles.first { it.name == "Moderator" }.id
        val secret = RoomW("room-secret", "staff", overrides = mapOf(RoleW.EVERYONE to OverrideW(deny = Perm.VIEW), mod to OverrideW(allow = Perm.VIEW or Perm.SEND)))
        ada.core.admin(server, ServerOp.PutRoom(secret))
        val room = ServerCore.roomConversation(server, "room-secret")
        ada.say(room, "secret")
        until("state arrives") { bruno.state(server)!!.version == ada.state(server)!!.version }
        assertNull(bruno.state(server)!!.room("room-secret"))
        assertNull(bruno.db.conversations().get(room))
        assertFalse("not even the name leaks", bruno.row(server)!!.stateJson!!.contains("staff"))
        ada.core.admin(server, ServerOp.SetRoles(bruno.id, listOf(mod)))
        until("opened with history") { bruno.texts(room) == listOf("secret") }
        bruno.say(room, "I'm in")
        until("writes") { ada.texts(room).last() == "I'm in" }
        ada.core.admin(server, ServerOp.SetRoles(bruno.id, emptyList()))
        until("closed again, history gone") { bruno.db.conversations().get(room) == null && bruno.db.messages().observeTimeline(room, 10).first().isEmpty() }
    }

    @Test fun delegatedInvites_letAModeratorBringGuests() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val cleo = Phone("Cleo").apply { online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno)
        try { bruno.core.invite(server, 1, 0); fail("may not invite") } catch (_: FetchException) {}
        val role = RoleW("greeter-1", "Greeter", position = 5, permissions = Perm.INVITE or Perm.APPROVE)
        ada.core.admin(server, ServerOp.PutRole(role))
        ada.core.admin(server, ServerOp.SetRoles(bruno.id, listOf(role.id)))
        until("role arrives") { bruno.state(server)!!.member(bruno.id)!!.roles == listOf(role.id) }
        val code = bruno.core.invite(server, 1, 0)
        cleo.core.join(code)
        until("Bruno is asked") { bruno.requests.contains("Cleo") }
        bruno.core.admin(server, ServerOp.Decide(cleo.id, true))
        until("Cleo is in") { cleo.row(server)?.status == "ACTIVE" }
        assertNotNull(ada.state(server)!!.member(cleo.id))
        Unit
    }

    @Test fun backupHost_takesOver_andHandsBack() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val cleo = Phone("Cleo").apply { online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno, cleo)
        val room = ada.general(server)
        ada.core.admin(server, ServerOp.SetRoles(bruno.id, listOf(ada.state(server)!!.roles.first { it.name == "Moderator" }.id)))
        ada.core.admin(server, ServerOp.SetBackup(bruno.id))
        until("asked") { bruno.state(server)!!.backupInvited == bruno.id }
        bruno.core.admin(server, ServerOp.AnswerBackup(true))
        until("has the kit") { bruno.row(server)!!.secretsJson != null && cleo.state(server)!!.backup == bruno.id }
        assertNull("the root key stays with the owner", WireJson.decodeFromString(com.fetch.core.protocol.ServerSecretsW.serializer(), bruno.row(server)!!.secretsJson!!).sign)
        // A moderator kicks Cleo, who is then let in again. Whoever hosts next must not repeat that old kick.
        until("Bruno moderates") { bruno.state(server)!!.member(bruno.id)!!.roles.isNotEmpty() }
        bruno.core.admin(server, ServerOp.Kick(cleo.id))
        until("kicked") { cleo.row(server)!!.status == "REMOVED" }
        joinAll(ada, server, cleo)
        ada.say(room, "one")
        until("seen") { bruno.texts(room).size == 1 && cleo.texts(room).size == 1 }

        ada.offline()
        until("Bruno hosts") { bruno.row(server)!!.hosting }
        cleo.say(room, "anyone?")
        delay(1_000)
        assertNotNull("the old kick isn't repeated", bruno.state(server)!!.member(cleo.id))
        until("still works") { bruno.texts(room).last() == "anyone?" && cleo.log(room).last().state == "DELIVERED" }
        // The backup can even remove people and change keys while the owner is away.
        val dora = Phone("Dora").apply { online() }
        joinAll(bruno, server, dora)
        bruno.core.admin(server, ServerOp.Kick(cleo.id))
        until("kicked by backup") { cleo.row(server)!!.status == "REMOVED" }
        bruno.say(room, "two")

        ada.online()
        until("Ada hosts again", 25_000) { ada.row(server)!!.hosting && !bruno.row(server)!!.hosting }
        until("nothing lost") { ada.texts(room) == listOf("one", "anyone?", "two") }
        assertNotNull(ada.state(server)!!.member(dora.id))
        assertNull(ada.state(server)!!.member(cleo.id))
        dora.say(room, "three")
        listOf(ada, bruno, dora).forEach { p -> until("${p.name} agrees") { p.texts(room).last() == "three" } }
        until("logs are identical") {
            val r = room.substringAfterLast(':')
            val a = ada.db.servers().hashes(server, r, 1_000)
            a == bruno.db.servers().hashes(server, r, 1_000) && a == dora.db.servers().hashes(server, r, 1_000)
        }
    }

    @Test fun ownKeys_hideWhoSomebodyIs_andEverythingStillWorks() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val server = ada.core.create("Den", 0)
        val code = ada.core.invite(server, 1, 0)
        bruno.core.join(code, Mask("Shade", null, ownKeys = true))
        until("asks under the other name") { ada.private(server)?.requests?.any { it.name == "Shade" } == true }
        val shade = ada.private(server)!!.requests.first().id
        assertNotEquals("not his real key", bruno.id, shade)
        ada.core.admin(server, ServerOp.Decide(shade, true))
        until("is in") { bruno.row(server)?.status == "ACTIVE" && (bruno.row(server)?.syncedAt ?: 0) > 0 }
        val room = ada.general(server)
        bruno.say(room, "boo")
        until("delivered") { ada.texts(room).lastOrNull() == "boo" && bruno.log(room).last().let { it.state == "DELIVERED" && it.mine } }
        ada.say(room, "who's there?")
        until("reaches him") { bruno.texts(room).last() == "who's there?" }
        assertTrue(ada.log(room).none { it.senderId == bruno.id || it.senderName == "Bruno" })
        assertTrue("nothing about the real key", WireJson.encodeToString(ServerStateW.serializer(), ada.state(server)!!).let { bruno.id !in it && "Bruno" !in it })
        assertTrue("no picture of his either", ada.db.servers().observeAssets(server).first().none { it.assetKey.endsWith(shade) || it.assetKey.endsWith(bruno.id) })
        // The app starts again: the same keys come back.
        bruno.offline()
        ada.say(room, "still here?")
        bruno.online()
        until("catches up", 20_000) { bruno.texts(room).last() == "still here?" }
    }

    @Test fun whatHasRunOut_leavesTheLog_andLevelsCount() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val server = ada.core.create("Den", 0)
        joinAll(ada, server, bruno)
        val room = ada.general(server)
        val at = SystemClock.now() + 6_000
        val bomb = bruno.core.post(room, Body.Text("Message with a timer", fxw = FxW("bomb", """{"text":"tick tock","at":$at}""")))
        until("both see it") { ada.log(room).any { it.id == bomb && it.fx == null && it.body == "tick tock" } && bruno.log(room).any { it.id == bomb } }
        until("gone everywhere") { listOf(ada, bruno).all { p -> p.db.messages().get(bomb)!!.let { it.deleted && it.extraJson == null } } }
        until("and from the log") { listOf(ada, bruno).all { p -> p.db.servers().logByOp(server, bomb)!!.body.isEmpty() } }
        until("points are out") { bruno.db.servers().asset(server, com.fetch.core.protocol.ServerRules.SCORES) != null }
    }

    @Test fun onlyMembers_andPersonalRights_outliveTheHost() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val bruno = Phone("Bruno").apply { online() }
        val cleo = Phone("Cleo").apply { online() }
        val server = ada.core.create("Den", 0)
        val old = ada.core.invite(server, 5, 0)
        joinAll(ada, server, bruno)
        ada.core.admin(server, ServerOp.SetPerms(bruno.id, allow = com.fetch.core.protocol.Perm.MANAGE_BOTS, deny = com.fetch.core.protocol.Perm.SEND))
        ada.core.admin(server, ServerOp.SetBackup(bruno.id))
        until("asked") { bruno.state(server)!!.backupInvited == bruno.id }
        bruno.core.admin(server, ServerOp.AnswerBackup(true))
        ada.core.admin(server, ServerOp.OnlyMembers(true))
        until("known") { bruno.state(server)!!.onlyMembers && bruno.row(server)!!.secretsJson != null }
        ada.offline()
        until("Bruno hosts") { bruno.row(server)!!.hosting }
        cleo.core.join(old)
        until("turned away") { cleo.row(server)?.status !in setOf("PENDING", "ACTIVE") }
        val me = bruno.state(server)!!.member(bruno.id)!!
        assertEquals(com.fetch.core.protocol.Perm.SEND, me.deny)
        assertFalse(com.fetch.core.protocol.ServerRules.can(bruno.state(server)!!, bruno.id, com.fetch.core.protocol.Perm.SEND))
    }

    @Test fun longHistory_downloadsQuickly() = runBlocking {
        val ada = Phone("Ada").apply { online() }
        val server = ada.core.create("Den", 0)
        val room = ada.general(server)
        repeat(600) { ada.say(room, "message number $it with some words in it") }
        val before = relay.stored.size
        val bruno = Phone("Bruno").apply { online() }
        // The history comes along, and an emulator on a busy computer needs a while to write it down.
        joinAll(ada, server, bruno, ms = 60_000)
        until("all there", 30_000) { bruno.log(room).size == 600 }
        val events = relay.stored.size - before
        assertTrue("600 messages came in $events events", events < 40)
    }
}
