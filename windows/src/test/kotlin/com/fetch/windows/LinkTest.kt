package com.fetch.windows

import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import com.fetch.core.data.LinkCopy
import com.fetch.core.database.LinkCopier
import com.fetch.core.database.LinkTables
import com.fetch.core.link.Joining
import com.fetch.core.link.Linking
import com.fetch.core.model.MessageKind
import com.fetch.core.model.PresenceStatus
import com.fetch.core.protocol.Act
import com.fetch.core.protocol.ChatLook
import com.fetch.core.protocol.LinkCode
import com.fetch.core.protocol.LinkMsg
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An account on a phone, and a computer that shows it. Another account on this computer plays the phone. */
class LinkTest {
    @Test fun `every table and column is either copied or stays on the phone`() = World().use { w ->
        val db = w.account("Ada").parts.database
        val here = runBlocking {
            db.useReaderConnection { c ->
                val tables = c.usePrepared("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('room_master_table', 'android_metadata')") { s -> buildList { while (s.step()) add(s.getText(0)) } }
                tables.associateWith { t -> c.usePrepared("SELECT name FROM pragma_table_info('$t')") { s -> buildSet { while (s.step()) add(s.getText(0)) } } }
            }
        }
        val copied = LinkTables.PARTS.groupBy { it.table }.mapValues { (_, p) -> p.flatMap { it.all }.toSet() }
        here.forEach { (table, columns) ->
            val never = LinkTables.NEVER[table].orEmpty()
            if ("*" in never) { assertNull("$table is both copied and kept", copied[table]); return@forEach }
            assertEquals("$table: say of each column whether a computer gets it", columns, copied[table].orEmpty() + never)
            assertTrue("$table: both copied and kept", (copied[table].orEmpty() intersect never).isEmpty())
        }
        assertEquals("a table that isn't there any more", emptySet<String>(), (copied.keys + LinkTables.NEVER.keys) - here.keys)
    }

    /** A phone with an older version doesn't send a column it doesn't know. It is written as null, and one that can't be null would stop the whole copy. */
    @Test fun `what came to a copied table later can be empty`() {
        val folder = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.map { java.io.File(it, "core/database/schemas/com.fetch.core.database.FetchDatabase") }.first { it.isDirectory }
        val versions = folder.listFiles()!!.associate { f ->
            f.nameWithoutExtension.toInt() to Json.parseToJsonElement(f.readText()).jsonObject["database"]!!.jsonObject["entities"]!!.jsonArray.associate { e ->
                e.jsonObject["tableName"]!!.jsonPrimitive.content to e.jsonObject["fields"]!!.jsonArray.associate { c -> c.jsonObject["columnName"]!!.jsonPrimitive.content to (c.jsonObject["notNull"]?.jsonPrimitive?.boolean == true) }
            }
        }.toSortedMap()
        val linking = versions.entries.first { "linked_computers" in it.value }.key
        val copied = LinkTables.PARTS.groupBy { it.table }.mapValues { (_, p) -> p.flatMap { it.all }.toSet() }
        var seen = 0
        versions.keys.filter { it > linking }.forEach { v ->
            copied.forEach { (table, columns) ->
                val before = versions[v - 1]!![table] ?: return@forEach
                versions[v]!![table].orEmpty().filterKeys { it !in before && it in columns }.forEach { (name, must) -> seen++; assertFalse("$table.$name, new in version $v, can't be empty", must) }
            }
        }
        assertTrue("found the columns", seen > 3)
    }

    @Test fun `a computer gets everything there is, and no secrets`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            val (a, b) = befriend(ada, bruno)
            repeat(120) { bruno.parts.engine.sendText(b, "old $it") }
            until("the old ones") { ada.texts(a).size == 120 }
            ada.parts.chats.setPinned(a, true)
            val server = ada.parts.servers.create("Crew", 0xFF8CC8FF)
            val secrets = ada.parts.database.useReaderConnection { c -> c.usePrepared("SELECT secretsJson, ownKeys FROM servers") { s -> buildList { while (s.step()) { add(s.getText(0)) } } } }
            val pc = w.link(ada)
            assertEquals("Ada", pc.parts.identity.identity.value!!.profile.displayName)
            assertEquals(ada.parts.identity.identity.value!!.contactCode, pc.parts.identity.identity.value!!.contactCode)
            until("everything to be copied") { pc.parts.guest.state.value.let { it.there && it.left == null } }
            assertEquals(ada.texts(a), pc.texts(a))
            assertTrue(pc.parts.chats.conversations().first().first { it.id == a }.pinned)
            assertEquals("Crew", pc.parts.servers.server(server).first()!!.name)
            // The databases say the same, row by row.
            LinkTables.PARTS.forEach { p ->
                val there = LinkCopier(ada.parts.database).older(p, Long.MAX_VALUE, 100_000, Int.MAX_VALUE).first.associateBy { it.key }
                val here = LinkCopier(pc.parts.database).older(p, Long.MAX_VALUE, 100_000, Int.MAX_VALUE).first.associateBy { it.key }
                assertEquals(p.name, there.keys, here.keys)
            }
            assertTrue(secrets.isNotEmpty())
            pc.parts.database.useReaderConnection { c ->
                listOf("sessions", "sender_chains", "server_keys", "outbox", "sequences").forEach { t -> assertEquals(t, 0L, c.usePrepared("SELECT COUNT(*) FROM $t") { s -> s.step(); s.getLong(0) }) }
                c.usePrepared("SELECT COUNT(*) FROM servers WHERE secretsJson IS NOT NULL AND secretsJson != ''") { s -> s.step(); assertEquals("server keys", 0L, s.getLong(0)) }
            }
            val mine = ada.parts.identity.keys()
            assertTrue(runCatching { pc.parts.identity.keys() }.isFailure)
            val kept = com.fetch.core.data.KeyVault(pc.context).exportAll().values
            listOf(mine.signPrivate, mine.dhPrivate, mine.inboxPrivate).forEach { k -> assertFalse("a private key", kept.any { it.contentEquals(k) || it.decodeToString().contains(java.util.Base64.getEncoder().encodeToString(k).trimEnd('=')) }) }
        }
    }

    @Test fun `what is done on the computer happens through the phone`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            val (a, b) = befriend(ada, bruno)
            val pc = w.link(ada)
            until("the chat") { pc.parts.chats.conversations().first().any { it.id == a } }
            val e = pc.parts.engine
            val id = e.sendText(a, "from the computer")
            until("Bruno has it") { "from the computer" in bruno.texts(b) }
            until("the phone has it") { "from the computer" in ada.texts(a) }
            until("it is marked delivered here") { pc.parts.chats.timeline(a).first().first { it.id == id }.state.name in setOf("DELIVERED", "READ") }
            bruno.parts.engine.sendText(b, "and back")
            until("the answer") { "and back" in pc.texts(a) }
            e.editMessage(id, "edited here")
            until("the edit") { "edited here" in bruno.texts(b) }
            val theirs = pc.parts.chats.timeline(a).first().first { it.body == "and back" }.id
            e.toggleReaction(theirs, "👍")
            until("the reaction") { bruno.parts.database.reactions().of(theirs).any { it.emoji == "👍" } }
            e.toggleReaction(theirs, "👍")
            until("it is gone again") { bruno.parts.database.reactions().of(theirs).isEmpty() }
            e.markRead(a)
            until("read on the phone too") { ada.parts.database.messages().unread(a).isEmpty() }
            pc.parts.chats.setMuted(a, true)
            until("muted on the phone") { ada.parts.chats.conversations().first().first { it.id == a }.muted }
            e.deleteForEveryone(id)
            until("deleted") { bruno.parts.database.messages().get(id)!!.deleted }
            val g = e.createGroup("Trio", listOf(bruno.me))
            until("the group here") { pc.parts.chats.conversations().first().any { it.id == g && it.title == "Trio" } }
            until("the group at Bruno's") { bruno.parts.database.conversations().get(g) != null }
            e.sendText(g, "hello group")
            until("a message in the group") { "hello group" in bruno.texts(g) }
            val s = pc.parts.servers.create("Crew", 0xFF8CC8FF)
            until("the server") { pc.parts.servers.server(s).first()?.rooms?.isNotEmpty() == true }
            assertTrue(pc.parts.servers.server(s).first()!!.isOwner)
            val room = pc.parts.servers.server(s).first()!!.rooms.first { it.room.kind.name == "TEXT" }.conversationId
            e.sendText(room, "in a room")
            until("the phone's room") { "in a room" in ada.texts(room) }
            assertTrue(pc.parts.servers.invite(s, 1, 3_600_000).isNotBlank())
            pc.parts.servers.pause(s, true)
            until("the phone stopped hosting") { ada.parts.servers.hosted.first() == 0 }
            until("off here too") { pc.parts.servers.server(s).first()!!.let { it.paused && !it.hostOnline } }
            pc.parts.servers.pause(s, false)
            until("the phone hosts again") { ada.parts.servers.hosted.first() == 1 }
            until("on here too") { pc.parts.servers.server(s).first()!!.let { !it.paused && it.hostOnline } }
        }
    }

    @Test fun `the look of a chat is set from the computer too`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            val (a, b) = befriend(ada, bruno)
            val pc = w.link(ada)
            until("the chat") { pc.parts.chats.conversations().first().any { it.id == a } }
            suspend fun Account.dress(id: String) = parts.chats.conversation(id).first()!!
            // A small photo travels inside the message, a large one is fetched from the media server.
            listOf(40, 900).forEachIndexed { i, side ->
                val photo = java.io.File(w.folder("things").apply { mkdirs() }, "$side.jpg")
                val noise = java.util.Random(1)
                val img = java.awt.image.BufferedImage(side, side, java.awt.image.BufferedImage.TYPE_INT_RGB).apply { repeat(side * side) { setRGB(it % side, it / side, noise.nextInt()) } }
                javax.imageio.ImageIO.write(img, "jpg", photo)
                val first = ChatLook(dim = 10 + i, mine = 0xFF204080)
                pc.parts.media.shareLook(a, pc.parts.media.draftBackground(android.net.Uri.fromFile(photo)), first)
                until("Bruno sees $side") { bruno.dress(b).let { it.look == first && it.usesShared } }
                until("the picture of $side at Bruno's") { bruno.parts.media.fetchBackground(b); bruno.dress(b).background?.startsWith("image:") == true }
                until("the phone has it") { ada.parts.media.fetchBackground(a); ada.dress(a).let { it.look == first && it.background?.startsWith("image:") == true } }
                until("the computer has it back") { pc.parts.media.fetchBackground(a); pc.dress(a).let { it.look == first && it.background?.startsWith("image:") == true } }
                val held = bruno.dress(b).background
                val then = ChatLook(dim = 50 + i, theirs = 0xFF802040)
                pc.parts.media.shareLook(a, pc.dress(a).ours!!.background, then)
                until("only the look is new") { bruno.dress(b).look == then }
                assertEquals("the same picture stays", held, bruno.dress(b).background)
            }
            pc.parts.chats.setBackground(a, "preset:space", ChatLook(dim = 30)); pc.parts.chats.useShared(a, false)
            until("the phone's own look") { ada.dress(a).let { it.own.look.dim == 30 && it.background == "preset:space" } }
            assertEquals(51, bruno.dress(b).look.dim)
        }
    }

    @Test fun `a database from before looks is brought up to date`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            val (a, b) = befriend(ada, bruno)
            bruno.parts.engine.sendText(b, "from before"); until("it") { ada.texts(a).isNotEmpty() }
            ada.parts.chats.setBackground(a, "preset:space")
            val den = ada.parts.servers.create("Den", 0)
            ada.parts.database.useWriterConnection { c ->
                // They name every column, and are written anew when they differ.
                val triggers = c.usePrepared("SELECT name FROM sqlite_master WHERE type = 'trigger' AND (name LIKE 'link_conversations%' OR name LIKE 'link_contacts%' OR name LIKE 'link_servers%' OR name LIKE 'link_stor%' OR name LIKE 'link_streaks%' OR name LIKE 'link_kept%')") { q -> buildList { while (q.step()) add(q.getText(0)) } }
                assertTrue(triggers.isNotEmpty()); triggers.forEach { t -> c.usePrepared("DROP TRIGGER `$t`") { it.step() } }
                listOf("look", "sharedLook", "sharedPicture").forEach { col -> c.usePrepared("ALTER TABLE conversations DROP COLUMN $col") { it.step() } }
                listOf("noStories", "speaks").forEach { col -> c.usePrepared("ALTER TABLE contacts DROP COLUMN $col") { it.step() } }
                listOf("turnedOff", "standIn", "standBeat").forEach { col -> c.usePrepared("ALTER TABLE servers DROP COLUMN $col") { it.step() } }
                listOf("server_waiting", "story_views", "story_notes", "streaks", "stories", "kept_photos").forEach { table -> c.usePrepared("DROP TABLE $table") { it.step() } }
                c.usePrepared("PRAGMA user_version = 6") { it.step() }
            }
            w.close("Ada")
            val again = w.reopen("Ada")
            assertEquals(listOf("from before"), again.texts(a))
            until("the server goes on") { again.parts.servers.server(den).first()!!.let { it.hosting && !it.paused } }
            val d = again.parts.chats.conversation(a).first()!!
            assertEquals("preset:space", d.background); assertEquals(ChatLook(), d.look)
            again.parts.chats.setBackground(a, null, ChatLook(dim = 5)); assertEquals(5, again.parts.chats.conversation(a).first()!!.look.dim)
            assertFalse("stories came later still", again.parts.stories.friends().single().hidden)
            again.parts.stories.post(storyPicture(), 540, 960, "Alps", "", 3_600_000, emptyList(), null, "")
            until("Bruno has it") { bruno.shows(again.me).size == 1 }
        }
    }

    @Test fun `without the phone messages wait, and everything else says so`() = World().use { w ->
        runBlocking {
            var ada = w.account("Ada"); val bruno = w.account("Bruno")
            val (a, b) = befriend(ada, bruno)
            val pc = w.link(ada)
            until("the chat") { pc.parts.chats.conversations().first().any { it.id == a } }
            // With the window in use it asks every half minute. In the background it takes longer, to let the phone rest.
            pc.parts.guest.active(true)
            w.close("Ada")
            until("the computer to notice", 60) { !pc.parts.guest.state.value.there }
            val id = pc.parts.engine.sendText(a, "for later")
            assertEquals("SENDING", pc.parts.chats.timeline(a).first().first { it.id == id }.state.name)
            assertEquals("Your phone is offline", runCatching { pc.parts.engine.createGroup("No", listOf(bruno.me)) }.exceptionOrNull()?.message)
            // The computer is switched off and on again meanwhile.
            w.close("pc")
            bruno.parts.engine.sendText(b, "said while both were away")
            val again = w.reopen("pc")
            assertTrue("for later" in again.texts(a))
            w.reopen("Ada").also { ada = it }
            until("it leaves once the phone is back", 60) { "for later" in bruno.texts(b) }
            until("and brings what was missed", 40) { "said while both were away" in again.texts(a) }
            assertEquals(1, bruno.texts(b).count { it == "for later" })
        }
    }

    @Test fun `something asked twice is done once`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno)
            val pc = w.link(ada)
            // An answer that got lost: the computer asks again, under the same number.
            val road = pc.parts.guest.javaClass.getDeclaredField("road").run { isAccessible = true; get(pc.parts.guest) as com.fetch.core.link.LinkRoad }
            repeat(3) { road.send(LinkMsg.Do("the same", Act.CreateGroup("Once", listOf(bruno.me)))); kotlinx.coroutines.delay(400) }
            until("the group") { pc.parts.chats.conversations().first().any { it.title == "Once" } }
            assertEquals(1, ada.parts.chats.conversations().first().count { it.title == "Once" })
        }
    }

    @Test fun `profile and settings of the account go both ways`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno)
            val pc = w.link(ada)
            val i = pc.parts.identity
            i.updateProfile("Ada L.", "on a computer", com.fetch.core.data.IdentityRepository.Pictures(null), com.fetch.core.model.ProfileLook())
            until("the phone's profile") { ada.parts.identity.identity.value!!.profile.let { it.displayName == "Ada L." && it.about == "on a computer" } }
            until("Bruno sees it") { bruno.parts.database.contacts().get(ada.me)!!.displayName == "Ada L." }
            pc.parts.settings.update { it.copy(sendTyping = false) }
            until("the phone's setting") { !ada.parts.settings.current().sendTyping }
            ada.parts.settings.update { it.copy(shareLastSeen = false) }
            until("the computer's setting") { !pc.parts.settings.current().shareLastSeen }
            ada.parts.identity.setStatus(PresenceStatus.entries.first { it.name != "ONLINE" && it.name != "OFFLINE" })
            until("the status") { pc.parts.identity.identity.value!!.profile.status == ada.parts.identity.identity.value!!.profile.status }
            assertFalse("and nothing goes round in circles", pc.parts.settings.current().sendTyping)
        }
    }

    @Test fun `a removed computer loses its copy`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            val (a, _) = befriend(ada, bruno)
            val pc = w.link(ada)
            until("the chat") { pc.parts.chats.conversations().first().any { it.id == a } }
            w.close("pc")
            ada.parts.host.remove(ada.parts.host.linked.first().single().id)
            assertEquals(0, ada.parts.host.linked.first().size)
            val again = w.reopen("pc")
            until("it hears of it") { again.parts.guest.gone.value }
            // And one that lets go by itself disappears from the phone's list.
            val second = w.link(ada, "pc2")
            until("the second") { ada.parts.host.linked.first().size == 1 }
            second.parts.backup.wipeEverything()
            assertFalse(second.parts.identity.hasIdentity)
            until("it is off the list") { ada.parts.host.linked.first().isEmpty() }
        }
    }

    @Test fun `a wrong code finds nothing and strangers are ignored`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val mallory = w.account("Mallory")
            ada.parts.host.look("nonsense")
            assertTrue(ada.parts.host.linking.value is Linking.Failed)
            val pc = w.link(ada)
            until("all") { pc.parts.guest.state.value.left == null }
            // Anybody can write to the phone; only a linked computer is listened to.
            val packed = com.fetch.core.protocol.LinkCodec.pack(LinkMsg.Do("x", Act.CreateGroup("Mine", listOf(ada.me))))
            com.fetch.core.protocol.LinkCodec.cut(packed, 20_000).forEach { mallory.parts.engine.sendPiece(ada.parts.identity.me, it) }
            kotlinx.coroutines.delay(1_500)
            assertTrue(ada.parts.chats.conversations().first().none { it.title == "Mine" })
            assertNull(ada.parts.database.link().done("x"))
        }
    }
}

/** Links a new computer to the account of [phone], the way its owner does. */
suspend fun World.link(phone: Account, name: String = "pc"): Account {
    val pc = empty(name)
    phone.parts.host.name = "Ada's phone"
    phone.parts.host.meeting = listOf(relay.url)
    pc.parts.guest.meeting = listOf(relay.url)
    pc.parts.guest.offer()
    until("a code") { pc.parts.guest.joining.value is Joining.Showing && pc.parts.engine.relayStatus.value.any { it.state.name == "CONNECTED" } }
    phone.parts.host.look(LinkCode.picture((pc.parts.guest.joining.value as Joining.Showing).code))
    until("the phone finds it") { phone.parts.host.linking.value is Linking.Found }
    assertEquals(Joining.Asked("Ada's phone"), pc.parts.guest.joining.value)
    phone.parts.host.confirm()
    until("the computer is in") { pc.parts.guest.joining.value is Joining.Linked }
    return pc
}
