package com.fetch.windows

import com.fetch.core.data.Pcm
import com.fetch.core.data.Story
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.WireJson
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.sin

/** A picture as tall as a story, with enough in it not to be tiny. */
fun storyPicture(from: Color = Color(20, 30, 60), to: Color = Color(240, 150, 90)): ByteArray {
    val i = BufferedImage(540, 960, BufferedImage.TYPE_INT_RGB)
    i.createGraphics().apply {
        paint = GradientPaint(0f, 0f, from, 540f, 960f, to); fillRect(0, 0, 540, 960)
        val r = java.util.Random(4)
        repeat(900) { color = Color(255, 255, 255, 30 + r.nextInt(120)); val s = 1 + r.nextInt(5); fillOval(r.nextInt(540), r.nextInt(960), s, s) }
        dispose()
    }
    return ByteArrayOutputStream().also { ImageIO.write(i, "jpg", it) }.toByteArray()
}

fun tone(ms: Int, rate: Int = 44_100) = Pcm(ShortArray(ms * rate / 1000) { (sin(it * 2 * Math.PI * 330 / rate) * 9_000).toInt().toShort() }, rate)

suspend fun Account.shows(who: String): List<Story> = parts.stories.rings.first().firstOrNull { it.authorId == who }?.stories.orEmpty()

private const val DAY = 86_400_000L

/** Stories between accounts, without any screens. */
class StoriesTest {
    private suspend fun Account.post(title: String = "Alps", hidden: List<String> = emptyList(), lasting: Long = DAY, sound: Pcm? = null) =
        parts.stories.post(storyPicture(), 540, 960, title, "Three days without a signal", lasting, hidden, sound, "Wind")

    @Test fun `a story reaches friends with its picture and sound, and the author sees who looked`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno)
            val id = ada.post(sound = tone(4_000))
            until("Bruno has it") { bruno.shows(ada.me).size == 1 }
            val s = bruno.shows(ada.me).single()
            assertEquals("Alps", s.title); assertEquals("Three days without a signal", s.about); assertEquals("Wind", s.soundName)
            assertTrue("${s.soundMs}", s.soundMs in 3_900..4_100)
            assertNotNull("something to see at once", s.small)
            assertFalse(s.seen); assertTrue(bruno.parts.stories.rings.first().single().fresh)
            val file = File(bruno.folder, "files").walk()
            until("the picture came by itself") { file.any { it.name == "$id.jpg" } && file.any { it.name == "$id.m4a" } }
            assertArrayEquals(ada.parts.stories.picture(id)!!.readBytes(), bruno.parts.stories.picture(id)!!.readBytes())
            assertTrue("the server can't read it", w.relay.blobs.values.none { it.size > 2 && it[0] == 0xFF.toByte() && it[1] == 0xD8.toByte() })
            assertTrue(ada.parts.stories.viewers(id).first().isEmpty())
            bruno.parts.stories.seen(id)
            until("Ada sees who looked") { ada.parts.stories.viewers(id).first().map { it.name } == listOf("Bruno") }
            assertFalse(bruno.parts.stories.rings.first().single().fresh)
            assertEquals("nobody writes about it", 0, bruno.parts.chats.conversations().first().sumOf { it.unread })
            ada.parts.stories.drop(id)
            until("gone at Bruno's") { bruno.shows(ada.me).isEmpty() && file.none { it.name.startsWith(id) } }
            assertTrue(ada.parts.stories.mine.first().isEmpty())
        }
    }

    @Test fun `who is left out never hears of it, and is left out the next time`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno"); val clara = w.account("Clara")
            befriend(ada, bruno); befriend(ada, clara)
            assertTrue(ada.parts.stories.friends().none { it.hidden })
            val id = ada.post(hidden = listOf(clara.me))
            until("Bruno has it") { bruno.shows(ada.me).size == 1 }
            assertEquals(listOf("Bruno" to false, "Clara" to true), ada.parts.stories.friends().map { it.name to it.hidden })
            // Clara can't be told she saw something she never got.
            clara.parts.engine.seenStory(id)
            ada.parts.stories.drop(id)
            until("gone at Bruno's") { bruno.shows(ada.me).isEmpty() }
            delay(1_000)
            assertNull(clara.parts.database.stories().get(id))
        }
    }

    @Test fun `a friend from today on sees what is up, a stranger doesn't`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            ada.post("Before we met")
            befriend(ada, bruno)
            until("Bruno has it") { bruno.shows(ada.me).map { it.title } == listOf("Before we met") }
            ada.parts.engine.blockContact(bruno.me)
            bruno.post("Never mind me")
            delay(1_500)
            assertTrue(ada.shows(bruno.me).isEmpty())
        }
    }

    @Test fun `a story ends by itself, with its files`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno)
            val id = ada.post(lasting = 6_000)
            until("Bruno has it") { bruno.shows(ada.me).size == 1 }
            until("over for both") { bruno.shows(ada.me).isEmpty() && ada.parts.stories.mine.first().isEmpty() }
            until("nothing is left") { listOf(ada, bruno).all { a -> a.parts.database.stories().get(id) == null && a.folder.walk().none { it.name.startsWith(id) } } }
        }
    }

    @Test fun `a picture the server has lost comes from its author once more`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno)
            w.close("Bruno")
            val id = ada.post()
            w.relay.blobs.clear()
            val again = w.reopen("Bruno")
            until("Bruno has the story") { again.shows(ada.me).size == 1 }
            until("and its picture") { again.folder.walk().any { it.name == "$id.jpg" } }
            assertEquals("still one", 1, again.shows(ada.me).size)
        }
    }

    @Test fun `a story from elsewhere is cut to size or refused`() {
        val now = 1_700_000_000_000
        val pic = Body.Media(mime = "image/jpeg", size = 9_000, url = "https://media.example/x", key = ByteArray(32), sha256 = "")
        val good = Body.Story("0123456789abcdef0123456789abcdef", now, now + DAY, "  Hello ", "x".repeat(900), pic)
        good.clean(now)!!.let { assertEquals("Hello", it.title); assertEquals(Body.Story.MAX_ABOUT, it.about.length) }
        assertNull("over", good.clean(now + 2 * DAY))
        assertNull("too long", good.copy(until = now + 40 * DAY).clean(now))
        assertNull("too long, with a clock set ahead", good.copy(at = now + 100 * DAY, until = now + 101 * DAY).clean(now))
        assertNull("a path for a name", good.copy(id = "../../../../etc/passwd0000000000").clean(now))
        assertNull("a huge picture", good.copy(picture = pic.copy(size = 90_000_000)).clean(now))
        assertNull("not a picture", good.copy(picture = pic.copy(mime = "text/html")).clean(now))
        assertNull("nothing to load", good.copy(picture = pic.copy(url = "file:///c:/x")).clean(now))
        assertNull("a small picture that isn't small", good.copy(small = ByteArray(50_000)).clean(now)!!.small)
        assertNull(good.copy(sound = pic).clean(now)!!.sound)
        assertEquals(now, good.copy(at = now + 1000).clean(now)!!.at)
        val text = WireJson.encodeToString(Body.serializer(), good)
        assertEquals("Hello", (WireJson.decodeFromString(Body.serializer(), text) as Body.Story).title.trim())
    }

    @Test fun `a linked computer shows stories, posts them and marks them seen`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno)
            val theirs = bruno.post("From Bruno")
            until("the phone has it") { ada.shows(bruno.me).size == 1 }
            val pc = w.link(ada)
            until("so does the computer") { pc.shows(bruno.me).size == 1 }
            assertNotNull(pc.parts.stories.picture(theirs))
            pc.parts.stories.seen(theirs)
            until("Bruno sees who looked") { bruno.parts.stories.viewers(theirs).first().map { it.name } == listOf("Ada") }
            until("seen on the phone") { ada.shows(bruno.me).single().seen }
            assertEquals(listOf("Bruno"), pc.parts.stories.friends().map { it.name })
            val id = pc.post("From the computer")
            until("Bruno has it") { bruno.shows(ada.me).map { it.title } == listOf("From the computer") }
            until("the phone has its picture") { ada.folder.walk().any { it.name == "$id.jpg" } }
            bruno.parts.stories.seen(id)
            until("the computer learns who looked") { pc.parts.stories.viewers(id).first().map { it.name } == listOf("Bruno") }
            // The phone has the file even when the server doesn't.
            w.relay.blobs.clear()
            pc.folder.walk().filter { it.name.startsWith(id) }.toList().forEach { it.delete() }
            assertNotNull(pc.parts.stories.picture(id))
            pc.parts.stories.drop(id)
            until("gone everywhere") { bruno.shows(ada.me).isEmpty() && ada.parts.stories.mine.first().isEmpty() && pc.parts.stories.mine.first().isEmpty() }
        }
    }

    @Test fun `a computer that was updated later than the phone catches up on stories`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno)
            val pc = w.link(ada)
            val own = ada.post("From the phone"); val theirs = bruno.post("From Bruno")
            until("posted on the phone, seen on the computer") { pc.parts.stories.mine.first().map { it.id } == listOf(own) && pc.shows(bruno.me).size == 1 }
            until("the copy is complete") { pc.parts.database.link().state("back") == "done" }
            // An older version passes over tables it doesn't know, and never asks for them again.
            pc.parts.database.stories().delete(listOf(own, theirs))
            pc.parts.database.link().setState("versions", "1.3.1|1.3.2")
            w.close("pc")
            val updated = w.reopen("pc")
            until("everything that is up is there", 40) { updated.parts.stories.mine.first().map { it.id } == listOf(own) && updated.shows(bruno.me).map { it.id } == listOf(theirs) }
            assertNotNull(updated.parts.stories.picture(own)); assertNotNull(updated.parts.stories.picture(theirs))
        }
    }

    @Test fun `a friend who updates later still gets what is up`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            befriend(ada, bruno)
            val id = ada.post("Before Bruno's update")
            until("Bruno has it") { bruno.shows(ada.me).size == 1 }
            delay(3_000)
            // An older version takes the message, says it got it and does nothing with it.
            bruno.parts.database.stories().delete(listOf(id))
            bruno.parts.database.link().setState("told", "0")
            ada.parts.database.contacts().setSpeaks(bruno.me, 0)
            w.close("Bruno")
            val updated = w.reopen("Bruno")
            until("Bruno has it after the update") { updated.shows(ada.me).map { it.id } == listOf(id) }
            assertNotNull(updated.parts.stories.picture(id))
        }
    }

    @Test fun `a part is cut out of a longer sound`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada")
            // Silence for two seconds, then a tone.
            val t = tone(3_000)
            val file = File(w.folder("things").apply { mkdirs() }, "Night drive.m4a")
            com.fetch.core.data.AudioFiles.encode(Pcm(ShortArray(2 * t.rate) + t.samples, t.rate), file, 96_000)
            val uri = android.net.Uri.fromFile(file)
            val (name, ms) = ada.parts.stories.openSong(uri)
            assertEquals("Night drive", name); assertTrue("$ms", ms in 4_900..5_200)
            fun loud(p: Pcm) = p.samples.maxOf { kotlin.math.abs(it.toInt()) }
            ada.parts.stories.cut(uri, 0, 1_500).let { assertEquals(1_500.0, it.durationMs.toDouble(), 5.0); assertTrue("quiet", loud(it) < 500) }
            ada.parts.stories.cut(uri, 3_000, 1_000).let { assertEquals(1_000.0, it.durationMs.toDouble(), 5.0); assertTrue("loud", loud(it) > 6_000) }
        }
    }
}
