package com.fetch.app

import com.fetch.core.database.StreakEntity
import com.fetch.core.database.StoryNoteEntity
import com.fetch.core.protocol.StreakW
import com.fetch.core.protocol.MomentW
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.fetch.core.call.CallKind
import com.fetch.core.call.CallPerson
import com.fetch.core.call.CallPhase
import com.fetch.core.call.CallState
import com.fetch.core.call.LinkState
import com.fetch.core.call.MediaFlags
import com.fetch.core.call.Ongoing
import com.fetch.core.call.PeerVideo
import com.fetch.core.call.RtcEngine
import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.Schnorr
import com.fetch.core.crypto.X25519
import com.fetch.core.crypto.toHex
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.engine.ServerEngine
import com.fetch.core.data.wire
import com.fetch.core.database.*
import com.fetch.core.designsystem.Motion
import com.fetch.core.model.PictureFrame
import com.fetch.core.model.ProfileEffect
import com.fetch.core.model.ProfileLook
import com.fetch.core.protocol.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.webrtc.JavaI420Buffer
import org.webrtc.PeerConnectionFactory
import org.webrtc.VideoFrame
import org.webrtc.VideoTrack
import java.io.File

/** Fills a throwaway phone with a made-up server for screenshots. Only runs when asked: -e demo seed | hold | backup. */
class DemoData {
    private val args = InstrumentationRegistry.getArguments()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = ctx.applicationContext as FetchApp
    private fun pic(n: String) = File("/data/local/tmp/demo/$n").readBytes()
    private fun <T> Any.hidden(name: String): T { val f = javaClass.getDeclaredField(name); f.isAccessible = true; @Suppress("UNCHECKED_CAST") return f.get(this) as T }
    private val db: FetchDatabase get() = app.engine.hidden("db")
    private val now = System.currentTimeMillis()
    private fun ago(min: Number) = now - (min.toDouble() * 60_000).toLong()

    private class Who(val name: String, val pic: String?, val look: ProfileLook = ProfileLook(), val about: String = "") {
        private val s = Ed25519.generate(); private val x = X25519.generate(); private val n = Schnorr.generatePrivateKey()
        var identity = IdentityW(s.public.toHex(), x.public.toHex(), Schnorr.publicKey(n).toHex())
        val id get() = identity.sign
    }

    private val pink = 0xFFFF6A9A; private val violet = 0xFFA98BFF; private val gold = 0xFFFFC15E; private val teal = 0xFF5EDCD0
    private val lars = Who("Lars", "a1.png", ProfileLook(0xFFB8C0CC, 0, PictureFrame.RING, banner = "signal"), "Speaks once a week.")
    private val tut = Who("TutanLagmun", "a2.png", ProfileLook(gold, 0, PictureFrame.DIAL, banner = "cat"), "3,300 years online. Still no reply.")
    private val kong = Who("Kong", "a3.png", ProfileLook(banner = "devil"), "Reviews your code. Honestly.")
    private val toast = Who("ToastMaster", "a4.png", ProfileLook(gold, pink, PictureFrame.GLITCH, banner = "dragon"), "Crunchy.")
    private val duck = Who("QuackOverflow", "a5.png", ProfileLook(teal, 0, PictureFrame.ORBIT, banner = "kraken"))
    private val cat = Who("Miso", "a6.png", ProfileLook(violet, pink, PictureFrame.RING, banner = "bat"))
    private val tv = Who("channel3", "a7.png")
    private val zuz = Who("Zuza", null)
    private val all = listOf(lars, tut, kong, toast, duck, cat, tv, zuz)

    private suspend fun say(conv: String, who: Who?, text: String, at: Long, mine: Boolean = false, kind: String = "TEXT", extra: Body? = null, reply: String? = null, thread: String? = null,
        attachment: String? = null, system: String? = null, unread: Boolean = false, pinned: Boolean = false, id: String = Rand.bytes(16).toHex(), sender: String? = null, name: String? = null, expires: Long = 0, reactions: Map<String, List<Who>> = emptyMap()): String {
        val me = app.identity.identity.value!!.id
        db.messages().insert(MessageEntity(
            id = id, conversationId = conv, senderId = sender ?: if (mine) me else who!!.id, mine = mine, kind = kind, body = text, createdAt = at, receivedAt = at,
            state = if (mine) "READ" else "RECEIVED", replyToId = reply, threadRootId = thread, attachmentJson = attachment, system = system, readAt = if (unread) null else at,
            senderName = name ?: if (mine) "Nox" else who?.name, extraJson = extra?.let { WireJson.encodeToString(Body.serializer(), it) }, pinnedAt = if (pinned) at else null, expiresIn = expires,
        ))
        reactions.forEach { (e, people) -> people.forEach { db.reactions().upsert(ReactionEntity(id, it.id, e, at + 5_000)) } }
        db.conversations().touch(conv, at)
        return id
    }

    private fun image(name: String): String {
        val f = File(File(ctx.filesDir, "media").apply { mkdirs() }, "demo_$name"); f.writeBytes(pic(name))
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(f.path, it) }
        return """{"mime":"image/jpeg","size":${f.length()},"width":${o.outWidth},"height":${o.outHeight},"localPath":"${f.path}"}"""
    }

    private fun voice(seconds: Int): String {
        val f = File(File(ctx.filesDir, "media").apply { mkdirs() }, "demo_v$seconds.m4a"); f.writeBytes(ByteArray(900))
        val r = java.util.Random(7); val w = List(48) { i -> (18 + 70 * Math.abs(Math.sin(i / 3.1)) * (0.45 + r.nextDouble() * 0.55)).toInt() }
        return """{"mime":"audio/mp4","size":900,"durationMs":${seconds * 1000},"waveform":$w,"localPath":"${f.path}"}"""
    }

    @Test fun seed() = runBlocking {
        assumeTrue(args.getString("demo") == "seed")
        app.settings.update { it.copy(introSound = false, introVibration = false, introLength = com.fetch.core.model.IntroLength.entries.last(), callQuality = it.callQuality, accent = 0xFFA98BFF, accent2 = 0) }
        app.identity.create("Nox")
        val myLook = ProfileLook(violet, pink, PictureFrame.ORBIT, ProfileEffect.DUST)
        app.identity.updateProfile("Nox", "I run this place from my pocket.", IdentityRepository.Pictures(ServerEngine.shrink(pic("a0.png"), 256, 20_000), ServerEngine.shrink(pic("banner.jpg"), 960, 18_000), Motion.fromGif(pic("orbit.gif"))), myLook)
        val meId = app.identity.identity.value!!
        val me = MemberW(app.identity.keys().identity, "Nox", emptyList(), ago(60 * 24 * 40))

        // ── the server ──
        val sid = app.servers.create("Meme Bunker", 0xFFFF6A9A)
        val roles = listOf(
            RoleW(RoleW.EVERYONE, "everyone", permissions = Perm.DEFAULT),
            RoleW("memelord", "Memelord", pink, 30, Perm.DEFAULT or Perm.MENTION_ALL or Perm.MANAGE_EMOJI or Perm.INVITE, violet),
            RoleW("inner", "Inner circle", teal, 20, Perm.DEFAULT or Perm.INVITE, 0),
            RoleW("toaster", "Certified toaster", gold, 10, Perm.DEFAULT, 0xFFFF8A5C),
        )
        val sealed = mapOf(RoleW.EVERYONE to OverrideW(deny = Perm.VIEW), "inner" to OverrideW(allow = Perm.VIEW))
        val rooms = listOf(
            RoomW("rules", "rules", RoomKind.TEXT, "There are three. Two are jokes.", "start here", 0),
            RoomW("memes", "dank-memes", RoomKind.TEXT, "Quality control is asleep", "memes", 1),
            RoomW("gta", "GTAVI Mandy HOT", RoomKind.TEXT, "Hot takes on GTA VI. Mandy moderates.", "memes", 2),
            RoomW("cursed", "cursed-images", RoomKind.TEXT, "", "memes", 3),
            RoomW("lab", "meme-lab", RoomKind.FORUM, "One post per idea", "memes", 4),
            RoomW("private", "PRIVATE talking", RoomKind.TEXT, "Only the inner circle has the key", "encrypted talking", 5, overrides = sealed),
            RoomW("lounge", "Lounge", RoomKind.VOICE, "", "voice", 6),
            RoomW("late", "3 AM thoughts", RoomKind.VOICE, "", "voice", 7),
        )
        fun m(w: Who, vararg r: String) = MemberW(w.identity, w.name, r.toList(), ago(60 * 24 * 20))
        class B(val name: String, val color: Long) { val k = Ed25519.generate(); val id = k.public.toHex(); val w = Who(name, null).also { it.identity = it.identity.copy(sign = id) } }
        val herald = B("Meme o'clock", gold); val bouncer = B("Bouncer", 0xFFFF8A8A); val door = B("Doorman", teal); val clerk = B("Role clerk", violet)
        val zone = java.time.ZoneId.systemDefault().id
        val noon = java.time.Instant.ofEpochMilli(ago(12)).atZone(java.time.ZoneId.systemDefault()); val clock = "%02d:%02d".format(noon.hour, noon.minute)
        val pickRole = Rand.bytes(16).toHex()
        fun kit(b: B, vararg r: BotRuleW) = BotKitW(b.id, b.k.private, r.map { it.copy(since = now) })
        val kits = listOf(
            kit(herald, BotRuleW("r1", Trigger.Daily(noon.hour * 60 + noon.minute, zone = zone), listOf(BotAction.Say(listOf("It's {time}. Drop your best meme, {server}."), "memes"))), BotRuleW("r2", Trigger.Daily(9 * 60, Trigger.WEEKDAYS, zone), listOf(BotAction.Say(listOf("Good morning. It's {day} and {members} of you are procrastinating."), "memes")))),
            kit(bouncer, BotRuleW("r3", Trigger.Keyword(listOf("spoiler", "leak")), listOf(BotAction.Delete, BotAction.Say(listOf("Not here, {name}."))))),
            kit(door, BotRuleW("r4", Trigger.Joined, listOf(BotAction.Say(listOf("Welcome to {server}, {name}. Shoes off."), "rules")))),
            kit(clerk, BotRuleW("r5", Trigger.Reacted("rules", "🔥", pickRole), listOf(BotAction.Role("toaster")))),
        )
        val row = db.servers().get(sid)!!
        val s0 = WireJson.decodeFromString(ServerStateW.serializer(), row.stateJson!!)
        val state = s0.copy(
            version = 9, about = "Hosted on a phone in a kitchen drawer. Est. last Tuesday.", accent = pink, look = LookW(violet, "links", "rings"), roles = roles, rooms = rooms,
            members = listOf(me.copy(roles = listOf("memelord"))) + listOf(m(kong, "memelord", "inner"), m(tut, "inner", "toaster"), m(lars, "inner"), m(toast, "toaster"), m(duck, "inner"), m(cat, "memelord"), m(tv), m(zuz)),
            bots = listOf(herald, bouncer, door, clerk).map { BotW(it.id, it.name, it.color, me.id) },
        )
        s0.rooms.forEach { db.conversations().delete("srv:$sid:${it.id}"); db.messages().clear("srv:$sid:${it.id}"); db.servers().dropRoomLog(sid, it.id) }
        db.servers().upsert(row.copy(stateJson = WireJson.encodeToString(ServerStateW.serializer(), state), privateJson = WireJson.encodeToString(HostPrivateW.serializer(), HostPrivateW(bots = kits))))
        db.servers().putKeys(listOf(ServerKeyEntity(sid, 1, "private", Rand.bytes(32), now)))
        rooms.forEach { db.conversations().upsert(ConversationEntity("srv:$sid:${it.id}", "ROOM", it.name, null, null, lastMessageAt = ago(9000), serverId = sid)) }
        suspend fun asset(k: String, d: ByteArray?) { if (d != null) db.servers().putAsset(ServerAssetEntity(sid, k, d, 1)) }
        asset("icon", ServerEngine.shrink(pic("icon.png"), 192, 14_000)); asset("banner", ServerEngine.shrink(pic("banner.jpg"), 960, 60_000))
        asset("emoji:toast", ServerEngine.shrink(pic("e_toast.png"), 96, 14_000)); asset("emoji:quack", ServerEngine.shrink(pic("e_duck.png"), 96, 14_000)); asset("emoji:miso", ServerEngine.shrink(pic("e_cat.png"), 96, 14_000))
        asset("sticker:toast", ServerEngine.shrink(pic("e_toast.png"), 320, 40_000)); asset("sticker:quack", ServerEngine.shrink(pic("e_duck.png"), 320, 40_000))
        all.forEach { w ->
            asset("avatar:${w.id}", w.pic?.let { ServerEngine.shrink(pic(it), 192, 14_000) })
            if (!w.look.plain) asset("look:${w.id}", WireJson.encodeToString(ProfileLookW.serializer(), w.look.wire()).toByteArray())
        }
        asset("avatar:${me.id}", meId.profile.avatar ?: ServerEngine.shrink(pic("a0.png"), 128, 7_500)); asset("motion:${me.id}", Motion.fromGif(pic("orbit.gif")))
        asset("look:${me.id}", WireJson.encodeToString(ProfileLookW.serializer(), myLook.wire()).toByteArray())
        fun room(r: String) = "srv:$sid:$r"

        val rules = room("rules")
        say(rules, null, "1. Be nice.\n2. Original memes only.\n3. Reposts pay the toast tax.", ago(3000), mine = true, id = pickRole, pinned = true, reactions = mapOf("🔥" to listOf(tut, toast)))
        say(rules, door.w, "Welcome to Meme Bunker, Zuza. Shoes off.", ago(900))

        val memes = room("memes")
        say(memes, tut, "spent 3,000 years on this one", ago(26))
        val joke = say(memes, tut, "", ago(25.8), kind = "IMAGE", attachment = image("m1.jpg"), reactions = mapOf("😂" to listOf(kong, duck, cat, toast), "💀" to listOf(lars), ":toast:" to listOf(toast, zuz)))
        say(memes, duck, "she's right though :quack:", ago(24), reply = joke)
        say(memes, null, "pinning this in the museum", ago(23), mine = true, reactions = mapOf("🔥" to listOf(tut, cat)))
        say(memes, herald.w, "It's $clock. Drop your best meme, Meme Bunker.", ago(12))
        val poll = Body.Poll("Meme of the week?", listOf("Pharaoh explains", "PC on fire", "Kong's review"))
        val pid = say(memes, cat, poll.question, ago(9), kind = "POLL", extra = poll)
        db.servers().putVotes(listOf(PollVoteEntity(pid, tut.id, 0), PollVoteEntity(pid, duck.id, 0), PollVoteEntity(pid, me.id, 0), PollVoteEntity(pid, toast.id, 1), PollVoteEntity(pid, kong.id, 2), PollVoteEntity(pid, zuz.id, 0)))
        say(memes, kong, "voted for myself. no regrets", ago(4))

        val gta = room("gta")
        say(gta, zuz, "why is this room called that", ago(58))
        say(gta, toast, "Mandy picked the name. It was 38 °C and the AC was broken", ago(57), reactions = mapOf("😂" to listOf(zuz, duck, cat)))
        say(gta, duck, "watched one trailer. update on my PC:", ago(40))
        val pc = say(gta, duck, "", ago(39.8), kind = "IMAGE", attachment = image("m3.jpg"), reactions = mapOf("🔥" to listOf(toast, kong, tut, cat), "💀" to listOf(lars)))
        say(gta, toast, "medium rare. nice :toast:", ago(38), reply = pc)
        say(gta, tv, "I have a leak, want to see?", ago(21)).let { db.messages().erase(it) }
        say(gta, bouncer.w, "Not here, channel3.", ago(20.9), reactions = mapOf("😂" to listOf(zuz, kong, cat)))
        say(gta, null, "best employee we have", ago(20), mine = true)
        say(gta, lars, "I will play it as a taxi driver. I will obey all traffic laws.", ago(6), unread = true)
        say(gta, zuz, "unhinged", ago(5), unread = true)

        val cursed = room("cursed")
        say(cursed, cat, "", ago(70), kind = "IMAGE", attachment = image("m4.jpg"), unread = true)
        val lab = room("lab")
        listOf(Triple(kong, "Meme with zero words", "Is it still a meme? Discuss."), Triple(toast, "Bread-based humour: a roadmap", "Q1: toast. Q2: also toast."), Triple(tut, "Hieroglyphs were just emoji", "I was there. I can confirm.")).forEachIndexed { i, (w, t, b) ->
            val id = say(lab, w, b, ago(300 + i * 90), extra = Body.Text(b, title = t)); repeat(3 - i) { n -> say(lab, all[(i + n + 3) % 8], "agreed", ago(200 + i * 60 - n), thread = id) }
        }

        val pr = room("private")
        say(pr, lars, "ok, only the inner circle reads this?", ago(33))
        say(pr, null, "Yes. This room has its own key and nobody else on the server gets it.", ago(32), mine = true, reactions = mapOf("👀" to listOf(lars, duck)))
        say(pr, tut, "finally somewhere safe to say it", ago(31))
        say(pr, tut, "I never understood the cat memes. We worshipped them and I STILL don't get it", ago(30.5), reactions = mapOf("💀" to listOf(duck, kong, lars), ":miso:" to listOf(kong)))
        val v = say(pr, kong, "", ago(18), kind = "VOICE", attachment = voice(14))
        say(pr, duck, "that is just breathing", ago(17), reply = v, reactions = mapOf("😂" to listOf(lars, tut)))
        say(pr, null, "surprise party for Miso, Friday 19:00. Not a word upstairs", ago(8), mine = true, reactions = mapOf("🔥" to listOf(kong, duck), "❤️" to listOf(lars)))
        say(pr, lars, "I haven't said a word since March", ago(7))

        // ── people ──
        suspend fun contact(w: Who, presence: String, verified: Boolean, seen: Double = 0.0) {
            db.contacts().upsert(ContactEntity(w.id, w.identity.dh, w.identity.inbox, w.name, w.about, w.pic?.let { ServerEngine.shrink(pic(it), 256, 20_000) }, "ACCEPTED", verified, "K7QPM4XWT9BZR2HVN6DC", presence, ago(seen), ago(60 * 24 * 30), null, null, null, null,
                lookJson = if (w.look.plain) null else WireJson.encodeToString(ProfileLookW.serializer(), w.look.wire())))
            db.conversations().upsert(ConversationEntity("dm:${w.id}", "DIRECT", w.name, null, w.id, lastMessageAt = ago(9000)))
        }
        contact(kong, "ONLINE", true); contact(tut, "ONLINE", true); contact(lars, "DND", false); contact(toast, "ONLINE", true); contact(duck, "IDLE", false); contact(cat, "OFFLINE", true, 95.0)
        val dk = "dm:${kong.id}"
        db.conversations().setDisappearing(dk, 86_400); db.conversations().setPinned(dk, true)
        say(dk, kong, "I read your pull request", ago(16))
        say(dk, null, "and?", ago(15), mine = true)
        say(dk, kong, "", ago(14.8), kind = "IMAGE", attachment = image("m2.jpg"), reactions = mapOf("💀" to listOf(kong)))
        say(dk, null, "fair. fixing it", ago(13), mine = true)
        say(dk, kong, "Kong took a screenshot of this conversation", ago(12), kind = "SYSTEM", system = "SCREENSHOT")
        val vm = say(dk, null, "", ago(4), mine = true, kind = "VOICE", attachment = voice(9))
        say(dk, kong, "calling you, this needs hands", ago(2), reply = vm, unread = true)
        val dt = "dm:${tut.id}"; say(dt, tut, "call me when the pyramid wifi is back", ago(47))
        val dl = "dm:${lars.id}"; say(dl, null, "you there?", ago(190), mine = true); say(dl, lars, "Yes.", ago(180))
        val dq = "dm:${duck.id}"; say(dq, duck, "", ago(230), kind = "VOICE", attachment = voice(5))
        val dc = "dm:${cat.id}"; say(dc, null, "who told you about Friday??", ago(420), mine = true)
        val g = "g-toast"
        db.conversations().upsert(ConversationEntity(g, "GROUP", "Breakfast council", ServerEngine.shrink(pic("e_toast.png"), 192, 14_000), null, lastMessageAt = ago(9000), myRole = "OWNER"))
        db.groups().insertMembers(listOf(GroupMemberEntity(g, me.id, "Nox", "OWNER", null)) + listOf(toast, duck, tut).map { GroupMemberEntity(g, it.id, it.name, "MEMBER", null) })
        say(g, duck, "motion to ban raisins", ago(31)); say(g, toast, "seconded", ago(30), unread = true); say(g, toast, "thirded", ago(29), unread = true)
        listOf(listOf(dk, kong.id, true, true, "ANSWERED", 60 * 5, 1_934_000L), listOf(dt, tut.id, false, true, "NO_ANSWER", 60 * 9, 0L), listOf(dl, lars.id, true, false, "ANSWERED", 60 * 26, 7_000L)).forEachIndexed { i, c ->
            db.calls().insert(CallEntity("demo$i", c[0] as String, c[1] as String, c[2] as Boolean, c[3] as Boolean, c[4] as String, ago(c[5] as Int), c[6] as Long, true))
        }
        // ── stories ──
        suspend fun story(w: Who, picture: String, title: String, about: String, min: Int, hours: Int, seen: Boolean = false, moment: MomentW? = null): String {
            val id = Rand.bytes(16).toHex(); val f = File(File(ctx.filesDir, "stories").apply { mkdirs() }, "$id.jpg"); f.writeBytes(pic(picture))
            val b = Body.Story(id, ago(min), ago(min) + hours * 3_600_000L, title, about, Body.Media(mime = "image/jpeg", size = f.length(), width = 1080, height = 1920), notes = true, moment = moment)
            db.stories().put(StoryEntity(id, w.id, false, b.at, b.until, seen, body = WireJson.encodeToString(Body.serializer(), b)))
            return id
        }
        val lake = story(duck, "s_duck.jpg", "Out of office", "Back when the bread runs out.", 24, 72)
        story(tut, "s_nile.jpg", "Home", "The neighbours are quiet.", 50, 24); story(tut, "s_nile.jpg", "Still home", "", 41, 24)
        story(cat, "s_nile.jpg", "Friday", "", 130, 24)
        story(kong, "s_nile.jpg", "Reviewed", "", 300, 24, seen = true)
        listOf(Triple(toast, "is the bread okay", 19), Triple(tut, "finally some peace", 12), Triple(kong, "approved", 6)).forEachIndexed { i, (w, text, min) ->
            db.stories().put(StoryNoteEntity("note$i", lake, duck.id, w.id, w.name, ago(min), text))
        }
        // ── photos of the day ──
        val day = java.time.LocalDate.now().toEpochDay()
        suspend fun days(id: String, log: String, last: Long, best: Int, seen: Int) = StreakW(last - log.length + 1, log, best, seen).also { db.stories().put(StreakEntity(id, it.from, it.log, it.best, it.seen)) }
        days(me.id, "p".repeat(12), day - 1, 31, 86)
        story(duck, "d_duck.jpg", "Still here", "", 12, 24, moment = MomentW(day, days(duck.id, "p".repeat(41), day, 0, 120)))
        story(tut, "d_nile.jpg", "Day 4 without wifi", "", 95, 24, moment = MomentW(day, days(tut.id, "pppp", day, 19, 64)))
        days(kong.id, "p".repeat(23), day - 1, 58, 204); days(toast.id, "p".repeat(7), day - 1, 7, 15)
        File(ctx.filesDir, "demo.txt").writeText((listOf(sid) + all.map { it.id }).joinToString("\n"))
        println("SERVER $sid"); InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("server", sid); putString("kong", kong.id) })
    }

    /** The same account as a file for a computer: `-e password` opens it there. */
    @Test fun backup() = runBlocking {
        assumeTrue(args.getString("demo") == "backup")
        val e = app.engine
        val manager = com.fetch.core.data.BackupManager(ctx, app.identity.hidden("vault"), db, e, app.identity, app.settings, app.lock, app.files.hidden("media"), e.hidden("line"))
        File(ctx.filesDir, "demo.fetchbackup").outputStream().use { manager.export(args.getString("password")!!, it) }
    }

    // ───────────────────────── what only lives in memory ─────────────────────────

    private fun scene() = Runtime.getRuntime().exec(arrayOf("getprop", "debug.fetch.scene")).inputStream.bufferedReader().readText().trim()

    private fun frame(name: String, w: Int, h: Int, crop: FloatArray? = null): JavaI420Buffer {
        val src = BitmapFactory.decodeByteArray(pic(name), 0, pic(name).size)
        val cw = crop?.let { ((it[2] - it[0]) * src.width).toInt() } ?: src.width; val ch = crop?.let { ((it[3] - it[1]) * src.height).toInt() } ?: src.height
        val cx = ((crop?.get(0) ?: 0f) * src.width).toInt(); val cy = ((crop?.get(1) ?: 0f) * src.height).toInt()
        val b = Bitmap.createScaledBitmap(Bitmap.createBitmap(src, cx, cy, cw, ch), w, h, true)
        val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        val i = JavaI420Buffer.allocate(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val p = px[y * w + x]; val r = p shr 16 and 255; val g = p shr 8 and 255; val bl = p and 255
            i.dataY.put(y * i.strideY + x, ((66 * r + 129 * g + 25 * bl + 128 shr 8) + 16).toByte())
            if (y % 2 == 0 && x % 2 == 0 && y / 2 < i.chromaHeight() && x / 2 < i.chromaWidth()) {
                i.dataU.put(y / 2 * i.strideU + x / 2, ((-38 * r - 74 * g + 112 * bl + 128 shr 8) + 128).toByte())
                i.dataV.put(y / 2 * i.strideV + x / 2, ((112 * r - 94 * g - 18 * bl + 128 shr 8) + 128).toByte())
            }
        }
        return i
    }
    private fun JavaI420Buffer.chromaWidth() = (width + 1) / 2
    private fun JavaI420Buffer.chromaHeight() = (height + 1) / 2

    @Test fun hold() = runBlocking {
        assumeTrue(args.getString("demo") == "hold")
        val ids = File(ctx.filesDir, "demo.txt").readLines()
        val sid = ids[0]
        val (lars, tut, kong, toast, duck) = ids.drop(1)
        val (cat, tv) = ids.drop(6)
        val pics = db.contacts().observeAll().first().associate { it.id to it.avatar }
        val assets = db.servers().observeAssets(sid).first().associate { it.assetKey to it.data }
        fun person(id: String, name: String, speaking: Boolean = false, mic: Boolean = true, camera: Boolean = false, screen: Boolean = false) =
            CallPerson(id, name, assets["avatar:$id"] ?: pics[id], LinkState.CONNECTED, MediaFlags(mic, camera, screen), true, speaking, true)
        val core = app.servers.hidden<Any>("engine").hidden<Any>("core")
        val online = core.hidden<MutableStateFlow<Map<String, Map<String, Long>>>>("_online")
        val calls = app.calls.hidden<Any>("core")
        val state = calls.hidden<MutableStateFlow<CallState?>>("_state")
        val ongoing = calls.hidden<MutableStateFlow<Map<String, Ongoing>>>("_ongoing")
        val me = app.identity.identity.value!!.id
        var rtc: RtcEngine? = null
        val feeds = mutableListOf<Pair<org.webrtc.VideoSource, JavaI420Buffer>>()
        fun track(b: JavaI420Buffer): VideoTrack {
            val f = rtc!!.hidden<PeerConnectionFactory>("factory"); val s = f.createVideoSource(false); feeds += s to b
            return f.createVideoTrack("demo${feeds.size}", s)
        }
        fun engine() { if (rtc == null) rtc = app.calls.javaClass.getDeclaredMethod("rtc").also { it.isAccessible = true }.invoke(app.calls) as RtcEngine }
        val relays = app.engine.hidden<Any>("pool").hidden<MutableStateFlow<List<com.fetch.core.model.RelayStatus>>>("_status")
        var last = ""
        val end = System.currentTimeMillis() + 15 * 60_000
        while (System.currentTimeMillis() < end) {
            val t = System.currentTimeMillis(); val far = t + 3_600_000
            // The phone is in airplane mode, so nothing made up ever reaches a real relay.
            app.engine.hidden<Any>("pool").hidden<MutableStateFlow<List<com.fetch.core.model.RelayStatus>>>("_status").let { r -> r.value = r.value.map { it.copy(state = com.fetch.core.model.RelayState.CONNECTED) } }
            online.value = mapOf(sid to listOf(lars, tut, kong, toast, duck, cat).associateWith { far })
            listOf(kong, tut, toast).forEach { db.contacts().setPresence(it, "ONLINE", t) }
            val lounge = "srv:$sid:lounge"
            ongoing.value = mapOf(lounge to Ongoing("lounge", false, listOf(kong, toast, duck, cat).associateWith { Ongoing.Seat("x", far) }))
            // The phone is in airplane mode, so that nothing of this leaves it.
            relays.update { all -> all.map { it.copy(state = com.fetch.core.model.RelayState.CONNECTED, latencyMs = 84, lastError = null) } }
            val s = scene()
            if (s == "stop") break
            if (s != last) {
                last = s
                when (s) {
                    "incoming" -> state.value = CallState("c1", CallKind.DIRECT, "dm:$kong", "Kong", pics[kong], CallPhase.INCOMING, true, true, kong, t, null, listOf(person(kong, "Kong").copy(link = LinkState.RINGING)), true, MediaFlags(), true, false, null)
                    "voice" -> {
                        engine()
                        val v = track(frame("tier.png", 1280, 720))
                        rtc!!.hidden<MutableStateFlow<Map<String, PeerVideo>>>("_videos").value = mapOf(toast to PeerVideo(v, v))
                        state.value = CallState("c2", CallKind.ROOM, lounge, "Lounge", null, CallPhase.ACTIVE, false, false, me, t - 2_467_000, t - 2_467_000,
                            listOf(person(kong, "Kong", speaking = true), person(toast, "ToastMaster", screen = true), person(duck, "QuackOverflow", mic = false), person(cat, "Miso")), true, MediaFlags(), true, false, null)
                    }
                    "grid" -> {
                        engine()
                        rtc!!.hidden<MutableStateFlow<Map<String, PeerVideo>>>("_videos").value = emptyMap()
                        state.value = CallState("c4", CallKind.ROOM, lounge, "Lounge", null, CallPhase.ACTIVE, false, false, me, t - 2_467_000, t - 2_467_000,
                            listOf(person(kong, "Kong", speaking = true), person(toast, "ToastMaster"), person(duck, "QuackOverflow", mic = false), person(cat, "Miso"), person(tut, "TutanLagmun")), true, MediaFlags(), true, false, null)
                    }
                    "video" -> {
                        engine()
                        val v = track(frame("tomb.jpg", 720, 1600)); val mine = track(frame("self.jpg", 480, 684))
                        rtc!!.hidden<MutableStateFlow<Map<String, PeerVideo>>>("_videos").value = mapOf(tut to PeerVideo(v, v))
                        state.value = CallState("c3", CallKind.DIRECT, "dm:$tut", "TutanLagmun", pics[tut], CallPhase.ACTIVE, false, true, me, t - 754_000, t - 754_000,
                            listOf(person(tut, "TutanLagmun", speaking = true, camera = true)), true, MediaFlags(camera = true), true, false, null)
                        delay(2_500)
                        rtc!!.hidden<MutableStateFlow<VideoTrack?>>("_localCamera").value = mine
                    }
                    else -> state.value = null
                }
                if (state.value != null) ctx.startActivity(CallActivity.intent(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            repeat(5) { feeds.forEach { (src, buf) -> buf.retain(); val f = VideoFrame(buf, 0, System.nanoTime()); src.capturerObserver.onFrameCaptured(f); f.release() }; delay(100) }
        }
    }
}
