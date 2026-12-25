package com.fetch.windows

import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.fetch.core.data.Pcm
import com.fetch.core.data.Story
import com.fetch.feature.stories.StoriesRow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.GradientPaint
import java.awt.Polygon
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO

/** Mountains in the evening, drawn, so that nobody's photo is needed. */
fun mountains(w: Int = 1600, h: Int = 1200, sky: Pair<Color, Color> = Color(38, 44, 92) to Color(244, 150, 108)): ByteArray {
    val i = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
    i.createGraphics().apply {
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        paint = GradientPaint(0f, 0f, sky.first, 0f, h * 0.7f, sky.second); fillRect(0, 0, w, h)
        color = Color(255, 236, 200); fillOval((w * 0.62).toInt(), (h * 0.36).toInt(), w / 11, w / 11)
        val r = java.util.Random(7)
        listOf(Color(120, 92, 128), Color(74, 62, 104), Color(36, 36, 70), Color(16, 18, 38)).forEachIndexed { layer, c ->
            val base = h * (0.52 + layer * 0.12); val p = Polygon(); p.addPoint(0, h)
            var x = 0
            while (x <= w + 120) { p.addPoint(x, (base - r.nextInt((h * (0.2 - layer * 0.035)).toInt())).toInt()); x += 60 + r.nextInt(110) }
            p.addPoint(w + 120, h); color = c; fillPolygon(p)
        }
        dispose()
    }
    return ByteArrayOutputStream().also { ImageIO.write(i, "jpg", it) }.toByteArray()
}

fun wav(p: Pcm): ByteArray = ByteBuffer.allocate(44 + p.samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
    put("RIFF".toByteArray()); putInt(36 + p.samples.size * 2); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
    putInt(p.rate); putInt(p.rate * 2); putShort(2); putShort(16); put("data".toByteArray()); putInt(p.samples.size * 2)
    asShortBuffer().put(p.samples)
}.array()

/** Rings above the chats, looking at stories and making them. */
@OptIn(ExperimentalTestApi::class)
class StoryScreensTest {
    private val day = 86_400_000L
    private suspend fun Account.post(title: String, picture: ByteArray = mountains(1080, 1920), about: String = "Three days without a signal", sound: Pcm? = null) =
        parts.stories.post(picture, 1080, 1920, title, about, day, emptyList(), sound, "Wind")
    private fun Account.mine(): List<Story> = runBlocking { parts.stories.mine.first() }
    private fun Stage.tagged(tag: String) = ui.onAllNodesWithTag(tag).fetchSemanticsNodes(false).isNotEmpty()
    private fun Stage.canvas(x: Float, y: Float) { ui.onNodeWithTag("story_canvas").performMouseInput { click(Offset(width * x, height * y)) }; rest(300) }

    /** Straight into the field: it has to have the focus by itself. */
    private fun Stage.words(text: String, inside: String = "text_panel") {
        val field = hasSetTextAction() and isFocused() and hasAnyAncestor(hasTestTag(inside))
        wait("the field") { ui.onAllNodes(field).fetchSemanticsNodes(false).isNotEmpty() }
        ui.onNode(field).performTextInput(text); rest(200)
    }

    /** The one on top, where the same name is also in the list behind. */
    private fun Stage.last(text: String) { waitText(text); ui.onAllNodesWithText(text).onLast().performMouseInput { click() }; rest(350) }

    @Test fun `rings open stories one after another, and looking is known`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        val bruno = w.account("Bruno"); val clara = w.account("Clara")
        runBlocking {
            befriend(ada, bruno); befriend(ada, clara)
            bruno.post("Above the clouds"); bruno.post("The way down", mountains(1080, 1920, Color(20, 60, 90) to Color(190, 220, 220)))
            clara.post("Home again")
            until("all there") { ada.shows(bruno.me).size == 2 && ada.shows(clara.me).size == 1 }
        }
        stage(desk, 1180, 860) {
            wait("rings") { has("Bruno, new story") && has("Clara, new story") }; rest(700)
            assertTrue(has("Add to your story"))
            shot("stories_rings_pc")
            press("Clara, new story"); waitText("Home again")
            press("Next story")
            waitText("Above the clouds"); rest(900)
            shot("stories_viewer_pc")
            wait("seen") { runBlocking { ada.shows(bruno.me).any { it.seen } } }
            type(listOf(Key.DirectionRight)); waitText("The way down")
            type(listOf(Key.DirectionLeft)); waitText("Above the clouds")
            press("Next story"); waitText("The way down")
            press("Next story"); wait("closed after the last one") { !tagged("story_viewer") }
            wait("no longer new") { has("Bruno, story") && has("Clara, story") }
            shot("stories_rings_seen_pc")
            press("Bruno, story"); waitText("Above the clouds"); escape(); assertFalse(tagged("story_viewer"))
            press("Clara, story"); press("Message Clara"); wait("her chat") { tagged("composer_input") }
        }
    }

    @Test fun `a story goes on by itself`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!; val bruno = w.account("Bruno")
        runBlocking { befriend(ada, bruno); bruno.post("One"); bruno.post("Two"); until("both") { ada.shows(bruno.me).size == 2 } }
        stage(desk, 1180, 860) {
            press("Bruno, new story"); waitText("One")
            rest(7_500); waitText("Two")
            type(listOf(Key.Spacebar)); rest(8_000)
            assertTrue("held", tagged("story_viewer"))
            type(listOf(Key.Spacebar)); rest(7_500)
            wait("closed") { !tagged("story_viewer") }
        }
    }

    @Test fun `our own story shows who saw it and can be deleted`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!; val bruno = w.account("Bruno")
        val id = runBlocking { befriend(ada, bruno); ada.post("Alps").also { id -> until("Bruno has it") { bruno.shows(ada.me).size == 1 }; bruno.parts.stories.seen(id); until("known") { ada.parts.stories.viewers(id).first().isNotEmpty() } } }
        stage(desk, 1180, 860) {
            press("Your story"); waitText("Alps")
            click("Seen by 1"); waitText("Bruno"); rest(400); shot("stories_seen_by_pc"); escape()
            press("Delete this story"); click("Delete")
            wait("gone") { ada.mine().isEmpty() }
            wait("closed") { !tagged("story_viewer") }
            wait("empty ring") { has("Add to your story") }
        }
        runBlocking { until("gone at Bruno's") { bruno.shows(ada.me).isEmpty() } }
        assertTrue(id.isNotEmpty())
    }

    @Test fun `a photo becomes a story with a filter, words, a sticker and a sound`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!; val bruno = w.account("Bruno"); val clara = w.account("Clara")
        runBlocking { befriend(ada, bruno); befriend(ada, clara) }
        val photo = File(w.folder("pictures").apply { mkdirs() }, "alps.jpg").apply { writeBytes(mountains()) }
        val song = File(w.folder("pictures").apply { mkdirs() }, "Wind.wav").apply { writeBytes(wav(tone(40_000))) }
        Files.picked = { kinds -> if (kinds != null && "jpg" in kinds) photo else song }
        try {
            stage(desk, 1180, 860) {
                press("Add to your story"); click("Choose a photo")
                wait("the editor") { tagged("story_canvas") }; rest(400)
                shot("stories_editor_pc")
                click("Filters"); click("Dusk"); shot("stories_filters_pc")
                click("Text"); words("Three days\nabove the clouds")
                click("Background"); click("See-through"); shot("stories_text_pc")
                click("Font"); click("Quote"); click("Colour"); press("Colour 5"); shot("stories_colour_pc")
                click("Stickers"); click("🏔️"); wait("on it") { sees("Add another") }
                shot("stories_sticker_pc")
                press("Delete sticker"); press("Undo"); rest(200)
                click("Sound"); click("Choose a sound file"); wait("read") { has("Remove the sound") }; rest(400)
                shot("stories_sound_pc")
                click("Next"); wait("details") { tagged("story_details") }
                fill("Three days in the Alps", "Alps"); fill("Optional", "Nobody around, only wind.")
                click("3 days")
                click("Leave somebody out"); last("Clara"); rest(300); shot("stories_who_pc"); escape()
                waitText("1 of 2 friends"); shot("stories_details_pc")
                click("Share")
                wait("shared", 30) { ada.mine().size == 1 && !tagged("story_editor") }
                shot("stories_shared_pc")
            }
        } finally { Files.picked = null }
        runBlocking {
            until("Bruno has it") { bruno.shows(ada.me).size == 1 }
            val s = bruno.shows(ada.me).single()
            assertEquals("Alps", s.title); assertEquals("Nobody around, only wind.", s.about); assertEquals("Wind", s.soundName)
            assertTrue("${s.soundMs}", s.soundMs in 14_500..15_500)
            assertEquals(3 * day, s.until - s.at)
            val i = ImageIO.read(ByteArrayInputStream(bruno.parts.stories.picture(s.id)!!.readBytes()))
            assertEquals(1080, i.width); assertEquals(1920, i.height)
            File("windows/build/shots/stories_baked.jpg").writeBytes(bruno.parts.stories.picture(s.id)!!.readBytes())
            kotlinx.coroutines.delay(1_500)
            assertTrue("Clara was left out", clara.shows(ada.me).isEmpty())
        }
    }

    @Test fun `leaving the editor asks once there is something to lose`() = World().use { w ->
        val desk = w.desk("Ada")
        val photo = File(w.folder("pictures").apply { mkdirs() }, "alps.jpg").apply { writeBytes(mountains()) }
        Files.picked = { photo }
        try {
            stage(desk, 1180, 860) {
                press("Add to your story"); click("Choose a photo"); wait("the editor") { tagged("story_canvas") }
                press("Close the editor"); wait("nothing to lose") { !tagged("story_editor") }
                press("Add to your story"); click("Choose a photo"); wait("the editor") { tagged("story_canvas") }
                click("Filters"); click("Noir"); press("Close the editor"); waitText("Throw this story away?"); click("Cancel"); assertTrue(tagged("story_editor"))
                press("Close the editor"); click("Throw away"); wait("left") { !tagged("story_editor") }
            }
        } finally { Files.picked = null }
    }

    @Test fun `the same on a phone`() = World().use { w ->
        val ada = w.account("Ada"); val bruno = w.account("Bruno")
        runBlocking { befriend(ada, bruno); bruno.post("Above the clouds", sound = tone(3_000)); until("there") { ada.shows(bruno.me).size == 1 } }
        val photo = File(w.folder("pictures").apply { mkdirs() }, "alps.jpg").apply { writeBytes(mountains()) }
        Files.picked = { photo }
        try {
            val turned = mutableIntStateOf(0)
            stageOf(ada, 411, 860, { key(turned.intValue) { StoriesRow({}) } }) {
                wait("ring") { has("Bruno, new story") }; rest(700); shot("stories_rings_phone")
                press("Bruno, new story"); waitText("Above the clouds"); rest(700); shot("stories_viewer_phone"); escape()
                press("Add to your story"); click("Choose a photo"); wait("the editor") { tagged("story_canvas") }; rest(300)
                click("Filters"); ui.onNodeWithText("Frost").performTouchInput { down(center); repeat(12) { moveBy(Offset(-25f, 0f)) }; up() }; rest(600); click("Film"); shot("stories_filters_phone")
                click("Text"); words("Above the clouds")
                click("Background"); click("Solid"); shot("stories_text_phone")
                canvas(0.5f, 0.9f); assertFalse("nothing chosen", tagged("text_panel"))
                canvas(0.5f, 0.42f); assertTrue("chosen again", tagged("text_panel"))
                ui.onNodeWithTag("story_canvas").performMouseInput { moveTo(Offset(width * 0.5f, height * 0.42f)); press(); repeat(10) { moveBy(Offset(0f, height * 0.03f)) }; release() }; rest(300)
                canvas(0.5f, 0.42f); assertFalse("not there any more", tagged("text_panel"))
                canvas(0.5f, 0.72f); assertTrue("dragged here", tagged("text_panel")); shot("stories_dragged_phone")
                click("Next"); wait("details") { tagged("story_details") }; click("Other"); rest(300); shot("stories_details_phone")
                fill("Three days in the Alps", "Alps"); turned.value++; rest(500)
                assertTrue("a turned phone loses nothing", sees("Alps") && tagged("story_details") && sees("2 days"))
                press("Back to the photo"); press("Undo"); assertTrue(tagged("story_canvas"))
            }
        } finally { Files.picked = null }
    }

    /** Everything about photos of the day by the clock of a month ahead, see [clock]. */
    @Test fun `the photo of the day is made, replaced and deleted, and friends have theirs`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!; val bruno = w.account("Bruno"); val clara = w.account("Clara")
        w.clock(15, ada, bruno, clara)
        runBlocking {
            befriend(ada, bruno); befriend(ada, clara)
            until("known") { listOf(ada, bruno, clara).all { a -> a.parts.database.contacts().all().all { it.speaks != null } } }
            ada.had(6, 1); bruno.had(11, 1); clara.had(3, 1)
            bruno.parts.stories.postMoment(mountains(1080, 1920), 1080, 1920, "Morning run", "")
            clara.moment().let { clara.parts.stories.drop(it) }
            until("his, and only the days of Clara") { ada.runOf(clara.me)?.count == 3 && ada.moments().friends.none { it.ring.authorId == clara.me && it.ring.stories.isNotEmpty() } }
            until("his") { ada.moments().friends.count { it.ring.stories.isNotEmpty() } == 1 }
        }
        stage(desk, 1180, 860) {
            press("Photos of the day, streak of 6, new photos"); waitText("No photo today yet"); rest(600); shot("moments_open_pc")
            assertTrue("whoever has none is there with their streak", sees("Clara") && sees("No photo yet", part = true) && has("Streak of 3 days"))
            click("Clara"); rest(300); assertFalse("nothing opens without a photo", tagged("story_viewer"))
            click("Take a photo"); wait("the camera, without asking") { tagged("camera") }; assertFalse("the gallery isn't offered", sees("Choose a photo"))
            rest(900); press("Take a photo"); wait("the editor") { tagged("story_canvas") }; rest(500)
            click("Next"); waitText("Photo of the day"); assertFalse("it always stays for a day", sees("How long it stays")); shot("moments_details_pc")
            click("Share"); wait("shared", 30) { runBlocking { ada.moments().mine.ring.stories.size == 1 } }
            waitText("Today's photo is up"); assertTrue(sees("7")); rest(400); shot("moments_done_pc")
            last("Bruno"); waitText("Morning run"); rest(700); assertTrue("no screenshots of it", Shield.up); shot("moments_viewer_pc")
            press("Give it a heart"); wait("his heart") { runBlocking { bruno.parts.stories.viewers(bruno.moments().mine.ring.stories.single().id).first().any { it.liked } } }
            click("Add a comment"); waitText("Nobody has written anything yet."); words("Where was that?", "comments"); press("Send the comment")
            waitText("Where was that?"); rest(500); shot("comments_pc")
            wait("at Bruno's") { runBlocking { bruno.parts.stories.notes(bruno.moments().mine.ring.stories.single().id).first().size == 1 } }
            press("Delete this comment"); wait("taken back") { runBlocking { bruno.parts.stories.notes(bruno.moments().mine.ring.stories.single().id).first().isEmpty() } }
            escape(); escape(); wait("the viewer is closed") { !tagged("story_viewer") }
            assertFalse("only while it is open", Shield.up); shot("moments_seen_pc")
            click("Delete"); waitText("Delete today's photo?"); last("Delete")
            waitText("No photo today yet"); assertEquals(6, runBlocking { ada.runOf(ada.me)!!.count })
            press("Back from photos of the day"); wait("closed") { !tagged("moments") }
        }
    }

    @Test fun `a missed day is bet on red or black`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        w.clock(9, ada)
        val red = runBlocking { ada.had(6, 2); ada.runOf(ada.me)!!.let { com.fetch.core.protocol.Streaks.red(ada.me, it, it.last + 1) } }
        stage(desk, 1180, 860) {
            press("Photos of the day, streak of 6"); waitText("You missed yesterday"); rest(500); shot("moments_rescue_pc")
            click("Take a photo"); waitText("Start over?"); click("Cancel")
            click(if (red) "Red" else "Black"); rest(900); shot("moments_wheel_pc")
            assertFalse("nothing is given away while it turns", sees("Your streak is saved"))
            wait("it stands still", 25) { rest(300); sees("Your streak is saved") }
            assertTrue(has("The wheel stopped on ${if (red) "red" else "black"}")); shot("moments_saved_pc")
            click("Close"); wait("the wheel is gone") { !tagged("rescue") }; assertTrue(sees("6"))
        }
    }

    @Test fun `a tapped notification opens the comments of the story, or the photos of the day`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        val id = runBlocking { ada.post("Alps") }
        stage(desk, 1180, 860) {
            wait("the ring") { has("Your story") }
            ada.parts.stories.wanted.value = id
            waitText("Alps"); waitText("Comments"); escape(); escape(); wait("closed") { !tagged("story_viewer") }
            ada.parts.stories.wanted.value = com.fetch.core.data.engine.MessagingEngine.MOMENTS
            waitText("No photo today yet")
        }
    }

    @Test fun `the wheel stops on the right colour from anywhere`() {
        for (from in listOf(0f, 13f, 359f, 4321.5f)) for (red in listOf(true, false)) assertEquals("$from", red, com.fetch.feature.stories.redAt(com.fetch.feature.stories.landing(from, red)))
    }
}
