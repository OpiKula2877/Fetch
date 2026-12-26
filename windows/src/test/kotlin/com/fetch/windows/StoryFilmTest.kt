package com.fetch.windows

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import com.fetch.core.data.AudioFiles
import com.fetch.core.data.FilmFiles
import com.fetch.core.data.Films
import com.fetch.core.data.Pcm
import com.fetch.core.protocol.SongW
import com.fetch.feature.stories.StoriesRow
import com.fetch.windows.media.Recorder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer

/** Four corners in four colours, and a white bar that goes from left to right in a second. */
fun film(to: File, seconds: Int, w: Int = 640, h: Int = 368, sound: Boolean = true, lies: Boolean = false): File {
    val corners = listOf(Color(200, 40, 40), Color(40, 170, 60), Color(50, 70, 210), Color(220, 190, 40)).map { c ->
        val y = 16 + (65.5 * c.red + 128.6 * c.green + 25 * c.blue) / 255; val u = 128 + (-37.8 * c.red - 74.2 * c.green + 112 * c.blue) / 255; val v = 128 + (112 * c.red - 93.8 * c.green - 18.2 * c.blue) / 255
        Triple(y.toInt().toByte(), u.toInt().toByte(), v.toInt().toByte())
    }
    Recorder(to, if (sound) Recorder.Sound(44_100, 96_000) else null, Recorder.Picture(w, h, 1_500_000)).use { r ->
        val tone = tone(1_000); val wave = ShortArray(44_100) { i -> tone.samples[(i.toLong() * tone.rate / 44_100).toInt().coerceAtMost(tone.samples.size - 1)] }
        repeat(seconds * 30) { n ->
            if (sound && n % 30 == 0) r.sound(wave)
            val bar = (n % 30) * w / 30
            fun plane(a: Int, b: Int, of: (Triple<Byte, Byte, Byte>) -> Byte, white: Byte) = ByteArray(a * b) { i -> val x = i % a; val y = i / a; if (x * w / a in bar until bar + w / 20) white else of(corners[(if (y < b / 2) 0 else 2) + if (x < a / 2) 0 else 1]) }
            r.picture(listOf(plane(w, h, { it.first }, 235.toByte()), plane(w / 2, h / 2, { it.second }, 128.toByte()), plane(w / 2, h / 2, { it.third }, 128.toByte())), n * 1_000_000L / 30)
        }
        r.finish()
    }
    if (lies) {
        // The way phones do it: the pictures lie, and the file says to turn them clockwise.
        val b = to.readBytes(); val at = String(b, Charsets.ISO_8859_1).indexOf("tkhd")
        ByteBuffer.wrap(b).apply { position(at + 4 + 40); intArrayOf(0, 0x10000, 0, -0x10000, 0, 0, h shl 16, 0, 0x40000000).forEach(::putInt) }
        to.writeBytes(b)
    }
    return to
}

@OptIn(ExperimentalTestApi::class)
class StoryFilmTest {
    private fun Stage.tagged(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes(false).isNotEmpty()
    private fun Account.mine() = runBlocking { parts.stories.mine.first() }
    private fun near(a: Int, b: Color, how: Int = 40) = kotlin.math.abs((a shr 16 and 255) - b.red) < how && kotlin.math.abs((a shr 8 and 255) - b.green) < how && kotlin.math.abs((a and 255) - b.blue) < how
    private fun Stage.pull(tag: String, from: Pair<Float, Float>, to: Pair<Float, Float>) {
        ui.onNodeWithTag(tag).performMouseInput {
            moveTo(Offset(width * from.first, height * from.second)); press()
            repeat(12) { i -> val k = (i + 1) / 12f; moveTo(Offset(width * (from.first + (to.first - from.first) * k), height * (from.second + (to.second - from.second) * k)), 16) }
            release()
        }; rest(400)
    }

    @Test fun `a part of a video comes out small, upright and with its sound`() {
        val dir = File("windows/build/films").apply { mkdirs() }
        val from = film(File(dir, "lies.mp4"), 6, lies = true)
        val f = FilmFiles.facts(from)!!
        assertEquals("seen upright", 368 to 640, f.width to f.height); assertTrue("${f.ms}", f.ms in 5_900..6_100)
        val to = File(dir, "cut.mp4"); val steps = ArrayList<Float>()
        val own = AudioFiles.decode(from, 2_000, 1_500)
        FilmFiles.cut(from, to, 1_500, 2_000, Films.mix(own, 0.5f, tone(700), 2_000)) { steps += it }
        val g = FilmFiles.facts(to)!!
        assertEquals(368 to 640, g.width to g.height); assertTrue("${g.ms}", g.ms in 1_900..2_150)
        assertTrue(steps.size in 55..61 && steps == steps.sorted())
        assertTrue(AudioFiles.decode(to).durationMs in 1_900..2_150)
        var seen = 0
        FilmFiles.frames(to, listOf(500), 2_000, quick = false) { _, b ->
            seen++; assertEquals(368 to 640, b.width to b.height)
            // Turned clockwise, what was below on the left is above on the left. The bar goes down, and is at the top after two whole seconds.
            assertTrue(Integer.toHexString(b.getPixel(60, 200)), near(b.getPixel(60, 200), Color(50, 70, 210)))
            assertTrue(Integer.toHexString(b.getPixel(300, 200)), near(b.getPixel(300, 200), Color(200, 40, 40)))
            assertTrue(Integer.toHexString(b.getPixel(60, 500)), near(b.getPixel(60, 500), Color(220, 190, 40)))
            assertTrue(Integer.toHexString(b.getPixel(300, 500)), near(b.getPixel(300, 500), Color(40, 170, 60)))
            assertTrue("the bar", near(b.getPixel(180, 14), Color.WHITE, 60))
        }
        assertEquals(1, seen)
        assertNull("a photo isn't a video", FilmFiles.facts(File(dir, "p.jpg").apply { writeBytes(mountains(200, 200)) }))
        assertNull("nothing to hear", Films.mix(own, 0f, null, 500)); assertEquals(44_100, Films.mix(null, 1f, Pcm(ShortArray(80) { 9 }, 8_000), 1_000)!!.samples.size)
        assertEquals(720 to 1280, Films.size(2160, 3840)); assertEquals(1280 to 720, Films.size(1920, 1080)); assertEquals(640 to 480, Films.size(640, 480))
    }

    @Test fun `a video becomes a story with everything a photo can have`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!; val bruno = w.account("Bruno")
        runBlocking { befriend(ada, bruno) }
        val dir = w.folder("pictures").apply { mkdirs() }
        val video = film(File(dir, "clip.mp4"), 8, 368, 640); val song = File(dir, "Wind.wav").apply { writeBytes(wav(tone(3_000))) }
        Files.picked = { kinds -> if (kinds != null && "mp4" in kinds && "mp3" !in kinds) video else song }
        try {
            stage(desk, 1180, 860) {
                press("Add to your story"); waitText("Record a video"); shot("film_ask_pc"); click("Choose a video")
                wait("the editor") { tagged("story_canvas") }; rest(900); shot("film_editor_pc")
                click("Trim"); wait("the strip") { tagged("cut_strip") }; rest(900)
                pull("cut_strip", 0.985f to 0.5f, 0.5f to 0.5f); pull("cut_strip", 0.01f to 0.5f, 0.13f to 0.5f); shot("film_cut_pc")
                click("Filters"); click("Dusk"); shot("film_filter_pc")
                click("Backdrop"); click("Blurred"); click("Rounded"); shot("film_frame_pc")
                click("Text")
                val field = hasSetTextAction() and hasAnyAncestor(hasTestTag("writing"))
                wait("the field") { ui.onAllNodes(field).fetchSemanticsNodes(false).isNotEmpty() }
                ui.onNode(field).performTextInput("It moves"); rest(200); click("Done")
                click("Stickers"); click("🔥"); rest(300)
                click("Sound"); waitText("The video itself"); click("Choose a sound file"); wait("read") { has("Remove the sound") }; rest(300); click("Vinyl"); rest(400); shot("film_sound_pc")
                click("Next"); wait("details") { tagged("story_details") }
                fill("Three days in the Alps", "Moving"); shot("film_details_pc")
                press("Back to the video"); wait("the editor") { tagged("story_canvas") }; rest(500); click("Next")
                click("Share"); wait("shared", 60) { ada.mine().size == 1 && !tagged("story_editor") }
                press("Your story"); waitText("Moving"); rest(1_200); shot("film_own_pc"); escape()
            }
        } finally { Files.picked = null }
        val s = runBlocking { until("Bruno has it") { bruno.shows(ada.me).size == 1 }; bruno.shows(ada.me).single() }
        val f = s.film!!
        assertEquals("Moving", s.title); assertEquals("Wind", s.soundName); assertTrue("${s.soundMs}", s.soundMs in 2_300..3_700); assertNotNull(f.tint); assertTrue(f.sound); assertEquals(SongW.SPIN, s.song!!.kind)
        assertEquals(540f, f.x, 1f); assertTrue(f.tall < 1920)
        runBlocking {
            val file = bruno.parts.stories.film(s.id)!!; val got = FilmFiles.facts(file)!!
            assertEquals(368 to 640, got.width to got.height); assertTrue("${got.ms} ${s.soundMs}", kotlin.math.abs(got.ms - s.soundMs) < 150)
            assertNotNull("whoever doesn't know films sees how it begins", bruno.parts.stories.picture(s.id))
            File("windows/build/shots/film_still.jpg").writeBytes(bruno.parts.stories.picture(s.id)!!.readBytes())
        }
        assertTrue("nothing is left of what it was made from", File(ada.folder, "").walk().none { it.name.startsWith("film_") })
        stageOf(bruno, 411, 860, { StoriesRow({}) }) {
            press("Ada, new story"); waitText("Moving"); rest(500); shot("film_seen_a"); rest(400); shot("film_seen_b")
            wait("closed by itself when it is over", 12) { !tagged("story_viewer") }
        }
    }

    @Test fun `a video is recorded and shown`() = World().use { w ->
        val ada = w.account("Ada"); val bruno = w.account("Bruno")
        runBlocking { befriend(ada, bruno) }
        var took = 0L..0L
        stageOf(ada, 411, 860, { StoriesRow({}) }) {
            press("Add to your story"); click("Record a video"); wait("the camera") { tagged("film_camera") }; rest(1_200); shot("film_camera")
            // The camera goes by the real time, the screen by the one of the test.
            val from = System.nanoTime(); fun passed() = (System.nanoTime() - from) / 1_000_000
            wait("a picture") { live("Record") }; press("Record"); wait("it records") { has("Stop") }; val on = passed(); while (passed() < on + 2_600) rest(48); shot("film_recording"); val least = passed() - on - 500; press("Stop"); took = least..passed() + 300
            wait("the editor") { tagged("story_canvas") }; rest(900); shot("film_editor_phone")
            press("Trim"); rest(900); shot("film_cut_phone"); press("Done")
            press("Turn the sound off"); assertTrue(has("Turn the sound on"))
            click("Next"); wait("details") { tagged("story_details") }; click("Share"); wait("shared", 60) { ada.mine().size == 1 && !tagged("story_editor") }
        }
        val s = runBlocking { until("Bruno has it") { bruno.shows(ada.me).size == 1 }; bruno.shows(ada.me).single() }
        assertTrue("${s.soundMs}, not in $took", s.soundMs in took); assertNull(s.soundName); assertNull(s.song); assertNotNull(s.film)
        stageOf(bruno, 411, 860, { StoriesRow({}) }) { press("Ada, new story"); rest(1_000); shot("film_recorded_seen"); assertFalse(sees("This photo isn't here yet")) }
    }
}
