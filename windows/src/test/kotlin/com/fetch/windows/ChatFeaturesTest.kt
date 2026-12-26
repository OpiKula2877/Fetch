package com.fetch.windows

import org.junit.Assert.assertFalse
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.ExperimentalTestApi
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import com.fetch.core.protocol.ChatLook
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toAwtImage
import com.fetch.core.model.Message
import com.fetch.core.model.MessageKind
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.FxW
import com.fetch.core.protocol.WireJson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.awt.Color
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import kotlin.math.sin

/** What people do in a chat, done with the mouse and keyboard on a computer and checked at the other end. */
@OptIn(ExperimentalTestApi::class)
class ChatFeaturesTest {
    /** Without it the tests would record with the real microphone and camera. */
    @Before fun pretend() = assumeTrue("needs -Dfetch.fakeMedia=true", com.fetch.core.call.Media.fake)

    private class Two(val w: World) {
        val desk = w.desk("Ada")
        val ada = desk.current.value!!
        val bruno = w.account("Bruno")
        val a: String
        val b: String
        init { val c = runBlocking { befriend(ada, bruno) }; a = c.first; b = c.second }
        fun got(): List<Message> = runBlocking { bruno.parts.chats.timeline(b).first().filter { it.kind != MessageKind.SYSTEM } }
        fun mine(): List<Message> = runBlocking { ada.parts.chats.timeline(a).first().filter { it.kind != MessageKind.SYSTEM } }
    }

    private fun chat(act: Stage.(Two) -> Unit) = World().use { w ->
        val t = Two(w)
        try { stage(t.desk, 1180, 860) { click("Bruno"); rest(300); act(t) } } finally { Files.picked = null }
    }

    private fun picture(f: File) = f.apply {
        val i = BufferedImage(900, 600, BufferedImage.TYPE_INT_RGB)
        i.createGraphics().apply { paint = GradientPaint(0f, 0f, Color(20, 30, 60), 900f, 600f, Color(240, 150, 90)); fillRect(0, 0, 900, 600); color = Color.WHITE; fillOval(320, 170, 260, 260); dispose() }
        ImageIO.write(i, "jpg", this)
    }

    private fun tune(f: File) = f.apply {
        val pcm = ByteArray(44_100 * 2 * 2) { i -> val v = (sin(i / 2 * 0.06) * 12_000).toInt(); if (i % 2 == 0) v.toByte() else (v shr 8).toByte() }
        AudioSystem.write(AudioInputStream(pcm.inputStream(), AudioFormat(44_100f, 16, 1, true, false), 88_200), AudioFileFormat.Type.WAVE, this)
    }

    @Test fun `every reaction does something of its own and leaves the chat`() = chat { t ->
        runBlocking { listOf("tak kdy dorazíš?", "za deset minut", "ok, čekáme u vchodu").forEach { t.bruno.parts.engine.sendText(t.b, it) } }
        waitText("ok, čekáme u vchodu"); say("už jdu")
        fun busy() = ui.onAllNodesWithTag("reactions").fetchSemanticsNodes(false).isNotEmpty()
        // Off until somebody wants it.
        menu("za deset minut"); click("👀"); wait("it is there") { t.got().any { m -> m.reactions.any { it.emoji == "👀" } } }; rest(400); assertFalse(busy())
        runBlocking { t.ada.parts.settings.update { it.copy(reactionScenes = true) } }; rest(200)
        listOf("😂" to 1_100L, "🔥" to 1_500L, "👍" to 450L, "😢" to 2_300L).forEachIndexed { i, (glyph, at) ->
            val on = if (i % 2 == 0) "za deset minut" else "ok, čekáme u vchodu"
            menu(on); click(glyph); wait("it begins") { busy() }; rest(at); shot("chat/react_$i")
            wait("it is over", 12) { !busy() }
        }
        // Taking it back does nothing, and what somebody else gives does it here too.
        menu("za deset minut"); click("😂"); rest(300); assertFalse(busy())
        runBlocking { val m = t.got().first { it.body == "už jdu" }; t.bruno.parts.engine.toggleReaction(m.id, "💀") }
        wait("Bruno's reaction") { busy() }; rest(900); shot("chat/react_theirs"); wait("it is over", 12) { !busy() }
    }

    @Test fun `words, edits, reactions and threads`() = chat { t ->
        say("first line"); wait("it arrived") { t.got().any { it.body == "first line" } }
        menu("first line"); click("Edit"); write(" and more"); press("Send")
        wait("the edit") { t.got().any { "more" in it.body && it.body != "first line" } }
        runBlocking { t.bruno.parts.engine.sendText(t.b, "look at that") }
        waitText("look at that")
        menu("look at that"); click("👍")
        wait("the reaction") { t.got().any { it.body == "look at that" && it.reactions.isNotEmpty() } }
        menu("look at that"); click("Reply"); say("I am"); wait("the reply") { t.got().any { it.body == "I am" && it.replyToId != null } }
        menu("look at that"); click("Reply in thread"); say("in the thread")
        wait("the thread") { t.got().any { it.threadCount > 0 } }
        shot("chat/thread")
        press("Back"); menu("I am"); click("Delete"); shot("chat/delete"); click("Delete for everyone")
        wait("it is gone") { t.got().none { it.body == "I am" } }
        press("Conversation options"); shot("chat/options"); click("Search"); shot("chat/search")
    }

    @Test fun `a look for both, and one just for me`() = chat { t ->
        val dir = t.w.folder("things").apply { mkdirs() }
        val photo = picture(File(dir, "sunset.jpg"))
        runBlocking { t.bruno.parts.engine.sendText(t.b, "hello from Bruno") }
        say("hello from Ada"); waitText("hello from Bruno")
        fun bruno() = runBlocking { t.bruno.parts.chats.conversation(t.b).first()!! }
        fun ada() = runBlocking { t.ada.parts.chats.conversation(t.a).first()!! }
        press("Conversation options"); click("Appearance"); rest(400); shot("look/empty")
        Files.picked = { photo }
        click("Photo"); wait("the photo in the sample") { sees("Darker") }; rest(700); shot("look/photo")
        assertTrue("nothing leaves before Save", bruno().ours == null)
        click("Save for both"); wait("it arrived", 25) { bruno().usesShared }
        // What the open chat does over there.
        runBlocking { t.bruno.parts.media.fetchBackground(t.b) }
        assertTrue(bruno().background?.startsWith("image:") == true)
        assertEquals(0, bruno().look.dim); assertTrue(bruno().usesShared)
        rest(900); shot("look/chat-full")
        // The photo's own white, not a grey one.
        val full = brightest(); assertTrue("the picture at full strength: $full", full > 235)

        // Colours and dimming alone: the picture is not sent again.
        val before = t.w.relay.blobs.size
        runBlocking { t.ada.parts.media.shareLook(t.a, ada().ours!!.background, ChatLook(dim = 60, mine = 0xFF6A2BFF, mine2 = 0xFFFF5C8A, theirs = 0xFF0F3B2E)) }
        wait("the look arrived") { bruno().look == ChatLook(60, 0xFF6A2BFF, 0xFFFF5C8A, 0xFF0F3B2E) }
        assertEquals(before, t.w.relay.blobs.size)
        assertTrue(bruno().background?.startsWith("image:") == true)
        rest(900); shot("look/chat-dim")
        assertTrue("darker: ${brightest()} after $full", brightest() < full * 0.6)

        // Just for me: Bruno keeps what both had.
        press("Conversation options"); click("Appearance"); rest(300); shot("look/shared"); click("Just me"); rest(300); click("Save for me"); rest(500)
        wait("my own") { !ada().usesShared }
        assertEquals(60, bruno().look.dim)
        assertTrue(ada().look == ChatLook())
    }

    /** The brightest spot in the middle of the chat, where the photo has its white disc and no message lies. */
    private fun Stage.brightest(): Int { ui.waitForIdle(); val i = ui.captureToImage().toAwtImage(); return (400 until 890 step 6).maxOf { x -> (160 until 420 step 6).maxOf { y -> val c = Color(i.getRGB(x, y)); minOf(c.red, c.green, c.blue) } } }

    @Test fun `a full picture can be closed at its corner`() = chat { t ->
        val dir = t.w.folder("things").apply { mkdirs() }
        val photo = picture(File(dir, "sunset.jpg"))
        Files.picked = { photo }
        assertTrue("the title bar moves the window", grip.free(500, 8))
        plus("Photos or videos"); rest(500)
        assertTrue("not while something covers it", !grip.free(500, 8))
        click("Send"); wait("the photo", 25) { t.got().any { it.kind == MessageKind.IMAGE } }; rest(700)
        assertTrue(grip.free(500, 8))
        ui.onAllNodesWithContentDescription("Photo").onLast().performMouseInput { click() }; rest(600); shot("look/viewer")
        val x = ui.onAllNodesWithContentDescription("Close").onLast().fetchSemanticsNode().boundsInWindow.center
        assertTrue("the X is ours and not the title bar's", !grip.free(x.x.toInt(), x.y.toInt()))
        ui.onAllNodes(isRoot()).onLast().performMouseInput { click(x) }; rest(600)
        wait("it is closed") { grip.free(500, 8) }
    }

    @Test fun `pictures, files and sounds`() = chat { t ->
        val dir = t.w.folder("things").apply { mkdirs() }
        val photo = picture(File(dir, "sunset.jpg"))
        Files.picked = { photo }
        plus("Photos or videos"); rest(600); shot("chat/preview"); click("Send")
        wait("the photo", 25) { t.got().any { it.kind == MessageKind.IMAGE } }
        rest(600)
        val doc = File(dir, "notes.pdf").apply { writeBytes(ByteArray(2_300_000) { (it * 31).toByte() }) }
        Files.picked = { doc }
        plus("File")
        wait("the file", 25) { t.got().any { it.effect is Fx.File } }
        val hash = (t.got().first { it.effect is Fx.File }.effect as Fx.File).hash
        rest(800); shot("chat/files")
        // Nothing has been downloaded until somebody asks. Then it goes straight from one to the other.
        runBlocking { t.bruno.parts.files.want(t.got().first { it.effect is Fx.File }.id) }
        wait("the file at the other end", 45) { runBlocking { t.bruno.parts.database.files().get(hash)?.state == "READY" } }
        val copy = runBlocking { File(t.bruno.parts.database.files().get(hash)!!.path!!) }
        check(copy.readBytes().contentEquals(doc.readBytes())) { "the file changed on its way" }
        val wav = tune(File(dir, "horn.wav"))
        Files.picked = { wav }
        plus("Sound"); press("Add a sound from the computer"); waitText("New sound"); rest(300); shot("chat/cutter"); click("Save"); waitText("horn"); rest(300); click("horn"); rest(300); shot("chat/sound"); click("Send horn")
        wait("the sound", 25) { t.got().any { it.effect is Fx.Clip } }
        rest(500); shot("chat/sounds")
    }

    @Test fun `several photos from the camera go at once`() = chat { t ->
        fun photos() = t.got().filter { it.kind == MessageKind.IMAGE }
        fun kept() = File(t.ada.context.cacheDir, "photos").listFiles().orEmpty().size
        fun shoot(n: Int) { wait("the camera") { has("Take a photo") }; rest(900); if (n == 1) shot("snap/camera"); press("Take a photo"); wait("photo $n") { kept() == n && sees("Take another") }; rest(500) }
        runBlocking { t.bruno.parts.engine.sendText(t.b, "show me") }
        waitText("show me"); menu("show me"); click("Reply"); write("from today")
        plus("Camera"); shoot(1); shot("snap/one")
        assertTrue("the words waiting in the chat become the caption", sees("from today"))
        click("Take another"); rest(900); shot("snap/again"); shoot(2)
        click("Take another"); shoot(3); shot("snap/three"); waitText("Send 3 photos")
        // A line over the first, and the second goes.
        press("Photo 1 of 3"); rest(500); press("Draw on it"); rest(200)
        ui.onNodeWithTag("photo_canvas").performMouseInput { moveTo(center); press(); moveBy(androidx.compose.ui.geometry.Offset(120f, 60f)); release() }; rest(200)
        press("Done drawing"); rest(200); press("Photo 2 of 3"); rest(400); shot("snap/drawn"); press("Remove this photo"); rest(400)
        waitText("Send 2 photos"); wait("its file is gone") { kept() == 2 }
        assertEquals("nothing leaves before Send", 0, photos().size)
        click("Send 2"); wait("both", 30) { photos().size == 2 }
        val (one, two) = photos().sortedBy { it.createdAt }
        assertEquals("", one.body); assertEquals("from today", two.body)
        assertTrue("the first is the answer", one.replyToId != null && two.replyToId == null)
        wait("nothing stays behind") { kept() == 0 }
        rest(900); shot("snap/sent")
    }

    /** Media servers out in the world are asked when ours refuses, so nothing but this computer can be reached. */
    private fun offline(act: () -> Unit) {
        val usual = java.net.ProxySelector.getDefault()
        java.net.ProxySelector.setDefault(object : java.net.ProxySelector() {
            override fun select(u: java.net.URI) = listOf(if (u.host == "127.0.0.1") java.net.Proxy.NO_PROXY else java.net.Proxy(java.net.Proxy.Type.HTTP, java.net.InetSocketAddress("127.0.0.1", 9)))
            override fun connectFailed(u: java.net.URI, a: java.net.SocketAddress, e: java.io.IOException) = Unit
        })
        try { act() } finally { java.net.ProxySelector.setDefault(usual) }
    }

    @Test fun `photos that can't be sent come back`() = offline { chat { t ->
        fun kept() = File(t.ada.context.cacheDir, "photos").listFiles().orEmpty().size
        fun photos() = t.got().filter { it.kind == MessageKind.IMAGE }
        plus("Camera"); rest(900); press("Take a photo"); waitText("Take another"); click("Take another"); rest(900); press("Take a photo"); waitText("Send 2 photos"); rest(500)
        fill("Add a caption", "both of them")
        // Too big to travel inside the message, unlike the stripes of the pretended camera.
        File(t.ada.context.cacheDir, "photos").listFiles()!!.forEach { f ->
            val r = java.util.Random(7); val i = BufferedImage(900, 600, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until 600) for (x in 0 until 900) i.setRGB(x, y, r.nextInt(0xFFFFFF))
            ImageIO.write(i, "jpg", f)
        }
        t.w.relay.full = true
        click("Send 2"); wait("they are back", 30) { sees("Couldn't upload it", part = true) }; shot("snap/back")
        assertEquals(2, kept()); assertEquals(0, photos().size); assertTrue(sees("both of them"))
        t.w.relay.full = false
        click("Send 2"); wait("both", 30) { photos().size == 2 }; assertEquals("both of them", photos().maxBy { it.createdAt }.body)
        // Leaving asks first, because they are nowhere else.
        plus("Camera"); rest(900); press("Take a photo"); waitText("Take another"); rest(400); press("Back"); waitText("Throw this photo away?"); shot("snap/discard"); click("Throw away"); rest(500)
        assertEquals(0, kept()); assertTrue(!sees("Take another")); assertEquals(2, photos().size)
    } }

    @Test fun `voice and video messages`() = chat { t ->
        plus("Voice"); press("Start recording"); rest(1800); Thread.sleep(900); shot("chat/recording"); press("Stop recording"); rest(1200); click("Robot"); rest(900); shot("chat/voice"); click("Send")
        wait("the voice message", 25) { t.got().any { it.kind == MessageKind.VOICE } }
        plus("Video note"); rest(1500); shot("chat/camera"); press("Record"); repeat(4) { rest(500); Thread.sleep(400) }; press("Stop"); rest(1200); shot("chat/round"); click("Send")
        wait("the video", 30) { t.got().any { it.effect is Fx.Round } }
        rest(1500); shot("chat/voices")
    }

    @Test fun `stickers`() = chat { t ->
        val dir = t.w.folder("things").apply { mkdirs() }
        Files.picked = { picture(File(dir, "sun.jpg")) }
        press("Stickers"); rest(300); press("Make a sticker"); rest(900); shot("chat/editor"); click("Save sticker")
        wait("the sticker is kept", 20) { runBlocking { t.ada.parts.database.library().observeStickers().first().isNotEmpty() } }
        rest(700); shot("chat/panel")
        val name = runBlocking { t.ada.parts.database.library().observeStickers().first().first().name }
        press(name)
        wait("the sticker", 25) { t.got().any { it.effect is Fx.Sticker } }
        rest(600); shot("chat/stickers")
    }

    @Test fun `games, events and the look are in the plus menu, and effects are nowhere`() = chat { t ->
        say("hello"); assertTrue(!has("Message effects"))
        plus("Game"); shot("chat/games"); click("Five in a row"); rest(900)
        press("Add to message"); waitText("Event"); assertTrue(!sees("Effect", part = true)); escape()
        plus("Event"); escape(); check(!sees("Plan something")) { "Esc left the sheet open" }
        plus("Event"); fill("Movie night", "Film"); rest(200); shot("chat/event"); click("Plan it"); rest(700)
        plus("My look"); rest(900); shot("chat/cards")
    }

    @Test fun `messages of kinds that are no more are plain words after the update`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            val chat = befriend(ada, bruno).first
            val db = ada.parts.database.messages()
            val ids = listOf("ink", "bomb", "nuke").map { kind -> ada.parts.engine.sendText(chat, "words of $kind").also { id -> 
                val was = if (kind == "bomb") Body.Text("Something this version can't show", fxw = FxW(kind, """{"text":"words of bomb","at":4000000000000}""")) else Body.Text("words of $kind", fxw = FxW(kind))
                db.update(listOf(db.get(id)!!.copy(body = was.text, fx = kind, extraJson = WireJson.encodeToString(Body.serializer(), was))))
            } }
            w.close("Ada")
            val updated = w.reopen("Ada")
            until("they are plain") { ids.all { updated.parts.database.messages().get(it)?.fx == null } }
            assertEquals(listOf("words of ink", "words of bomb", "words of nuke"), ids.map { updated.parts.database.messages().get(it)!!.body })
        }
    }
}
