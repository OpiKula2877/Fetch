package com.fetch.windows

import androidx.compose.ui.test.ExperimentalTestApi
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import com.fetch.core.protocol.ChatLook
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.click
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toAwtImage
import com.fetch.core.model.Message
import com.fetch.core.model.MessageKind
import com.fetch.core.protocol.Fx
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
        plus("Photo or video"); rest(500)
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
        plus("Photo or video"); rest(600); shot("chat/preview"); click("Send")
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

    @Test fun `message effects`() = chat { t ->
        press("Message effects"); check(!sees("Invisible ink")); shot("chat/effects"); click("Sealed")
        fill("At least 4 characters", "melon"); click("Seal the next message"); say("the code is 7")
        wait("the sealed one") { t.got().any { it.effect is Fx.Sealed } }
        press("Message effects"); click("Bomb"); rest(200); shot("chat/bomb"); click("Set the bomb"); say("tick tock")
        press("Message effects"); click("Burns after reading"); say("read once")
        press("Message effects"); click("Earthquake"); say("shake"); shot("chat/quake")
        wait("all of them") { t.got().size >= 4 }
        rest(1500); shot("chat/armed")
        plus("Game"); shot("chat/games"); click("Five in a row"); rest(900)
        plus("Event"); escape(); check(!sees("Plan something")) { "Esc left the sheet open" }
        plus("Event"); fill("Movie night", "Film"); rest(200); shot("chat/event"); click("Plan it"); rest(700)
        plus("My look"); rest(900); shot("chat/cards")
        press("Message effects"); click("Nuke"); rest(300); shot("chat/nuke"); click("Launch")
        repeat(38) { rest(500); Thread.sleep(300) }
        shot("chat/after")
    }
}
