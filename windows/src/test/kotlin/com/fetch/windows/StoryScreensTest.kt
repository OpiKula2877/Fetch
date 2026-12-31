package com.fetch.windows

import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toAwtImage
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
import com.fetch.core.protocol.SongW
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
    private fun Stage.words(text: String, inside: String = "writing") {
        val field = hasSetTextAction() and isFocused() and hasAnyAncestor(hasTestTag(inside))
        wait("the field") { ui.onAllNodes(field).fetchSemanticsNodes(false).isNotEmpty() }
        ui.onNode(field).performTextInput(text); rest(200)
    }

    /** Pulls the mouse over the story, from one place to another, in parts of its size. */
    private fun Stage.pull(from: Pair<Float, Float>, vararg to: Pair<Float, Float>, on: String = "story_canvas", hold: Boolean = false) {
        ui.onNodeWithTag(on).performMouseInput {
            moveTo(Offset(width * from.first, height * from.second)); press(); var last = from
            to.forEach { t -> repeat(12) { i -> val k = (i + 1) / 12f; moveTo(Offset(width * (last.first + (t.first - last.first) * k), height * (last.second + (t.second - last.second) * k)), 16) }; last = t }
            if (!hold) release()
        }; rest(300)
    }
    private fun Stage.writes() = tagged("writing")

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

    @Test fun `on a phone on its side the rings stand in a column that rolls`() = World().use { w ->
        val ada = w.account("Ada"); val bruno = w.account("Bruno")
        runBlocking { befriend(ada, bruno); bruno.post("Up here"); until("the story") { ada.shows(bruno.me).size == 1 } }
        stageOf(ada, 100, 160, { StoriesRow({}, tall = true) }) {
            fun top(label: String) = ui.onAllNodesWithContentDescription(label, substring = true).fetchSemanticsNodes(false).firstOrNull()?.boundsInRoot?.top
            wait("the rings") { top("Photos of the day") != null }; rest(300); shot("rings_column")
            assertTrue(top("Add to your story")!! < top("Photos of the day")!!)
            assertFalse("there is no place for it yet", has("Bruno, new story"))
            repeat(6) { ui.onNodeWithTag("stories").performMouseInput { moveTo(center); scroll(3f) }; rest(200) }
            shot("rings_column_down")
            press("Bruno, new story"); wait("it opens") { tagged("story_viewer") }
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

    @Test fun `a photo becomes a story with words, a drawing, stickers and a song`() = World().use { w ->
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
                click("Backdrop"); click("Blurred"); click("Print"); shot("stories_frame_pc")
                click("Text"); words("Three days\nabove the clouds")
                press("Background: None"); click("Quote"); press("Colour 5"); shot("stories_text_pc")
                click("Done"); assertFalse(writes()); shot("stories_text_done_pc")
                click("Draw"); click("Neon"); press("Colour 14"); pull(0.2f to 0.75f, 0.5f to 0.7f, 0.8f to 0.76f, on = "draw_layer")
                click("Arrow"); pull(0.2f to 0.2f, 0.35f to 0.3f, on = "draw_layer"); shot("stories_draw_pc")
                click("Stickers"); click("🏔️"); click("Mention"); rest(400); last("Bruno"); shot("stories_sticker_pc")
                click("Sound"); click("Choose a sound file"); wait("read") { has("Remove the sound") }; rest(400)
                shot("stories_sound_pc")
                click("Vinyl"); fill("Optional", "The Mountains"); shot("stories_vinyl_pc")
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
            assertEquals("his record turns too", SongW.SPIN, s.song!!.kind); assertEquals(540f, s.song!!.x, 1f)
            assertEquals(3 * day, s.until - s.at)
            val i = ImageIO.read(ByteArrayInputStream(bruno.parts.stories.picture(s.id)!!.readBytes()))
            assertEquals(1080, i.width); assertEquals(1920, i.height)
            File("windows/build/shots/stories_baked.jpg").writeBytes(bruno.parts.stories.picture(s.id)!!.readBytes())
            kotlinx.coroutines.delay(1_500)
            assertTrue("Clara was left out", clara.shows(ada.me).isEmpty())
        }
        stageOf(bruno, 411, 860, { StoriesRow({}) }) {
            press("Ada, new story"); waitText("Alps"); rest(900); shot("stories_vinyl_a"); assertFalse("its name is on the record already", sees("Wind"))
            rest(700); shot("stories_vinyl_b")
        }
    }

    @Test fun `every way a song can show, and only heard`() = World().use { w ->
        val ada = w.account("Ada"); val bruno = w.account("Bruno")
        runBlocking { befriend(ada, bruno) }
        val photo = File(w.folder("pictures").apply { mkdirs() }, "alps.jpg").apply { writeBytes(mountains(1080, 1920)) }
        val song = File(w.folder("pictures").apply { mkdirs() }, "Wind.wav").apply { writeBytes(wav(tone(8_000))) }
        Files.picked = { kinds -> if (kinds != null && "jpg" in kinds) photo else song }
        val looks = listOf("Cover" to SongW.BEAT, "Name" to SongW.BEAT, "Wave" to SongW.WAVE, "Only sound" to SongW.HIDDEN)
        try {
            stageOf(ada, 411, 860, { StoriesRow({}) }) {
                looks.forEachIndexed { n, (name, _) ->
                    if (n == 0) press("Add to your story") else { press("Your story"); press("Add another") }
                    click("Choose a photo"); wait("the editor") { tagged("story_canvas") }; rest(300)
                    press("Sound"); click("Choose a sound file"); wait("read") { has("Remove the sound") }; rest(300)
                    if (name == "Cover") { press("Listen"); rest(500); shot("song_panel_phone") }
                    if (name != "Only sound") ui.onNodeWithText("Vinyl").performTouchInput { down(center); repeat(10) { moveBy(Offset(-28f, 0f)) }; up() }; rest(500)
                    if (name == "Cover") ui.onNodeWithText("Vinyl").performTouchInput { down(center); repeat(12) { moveBy(Offset(28f, 0f)) }; up() }
                    rest(500); click(name); if (name != "Only sound") click("Light".takeIf { n == 2 } ?: "Dark"); press("Done"); shot("song_${n}_phone")
                    click("Next"); wait("details") { tagged("story_details") }; click("Share"); wait("shared", 30) { ada.mine().size == n + 1 && !tagged("story_editor") }; rest(400)
                }
            }
        } finally { Files.picked = null }
        runBlocking { until("all there") { bruno.shows(ada.me).size == looks.size } }
        assertEquals(looks.map { it.second }, runBlocking { bruno.shows(ada.me) }.map { it.song!!.kind })
        stageOf(bruno, 411, 860, { StoriesRow({}) }) {
            press("Ada, new story"); looks.indices.forEach { n -> rest(1_500); assertFalse(sees("Wind")); shot("song_${n}_seen"); type(listOf(Key.DirectionRight)) }
        }
    }

    @Test fun `leaving the editor asks once there is something to lose`() = World().use { w ->
        val desk = w.desk("Ada")
        val photo = File(w.folder("pictures").apply { mkdirs() }, "alps.jpg").apply { writeBytes(mountains()) }
        Files.picked = { photo }
        try {
            stage(desk, 1180, 860) {
                press("Add to your story"); click("Choose a photo"); wait("the editor") { tagged("story_canvas") }
                click("Text"); assertTrue(writes()); escape(); assertFalse("back only ends the writing", writes()); assertTrue(tagged("story_editor"))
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
                press("Bruno, new story"); waitText("Above the clouds"); assertTrue("one from before 1.5.0 says what plays", sees("Wind")); rest(700); shot("stories_viewer_phone"); escape()
                press("Add to your story"); click("Choose a photo"); wait("the editor") { tagged("story_canvas") }; rest(300); shot("stories_editor_phone")
                // A tap on the photo writes, another one ends it, and nothing written leaves nothing.
                canvas(0.4f, 0.6f); assertTrue(writes()); shot("stories_empty_phone"); canvas(0.4f, 0.72f); assertFalse(writes()); assertFalse("nothing stays of it", has("Undo"))
                press("Filters"); ui.onNodeWithText("Frost").performTouchInput { down(center); repeat(12) { moveBy(Offset(-25f, 0f)) }; up() }; rest(600); click("Film"); shot("stories_filters_phone")
                press("Done")
                press("Text"); words("Above the clouds"); press("Background: None"); shot("stories_text_phone")
                click("Done"); shot("stories_text_done_phone")
                canvas(0.4f, 0.44f); assertTrue("a tap goes on writing", writes()); assertTrue(sees("Above the clouds")); click("Done")
                pull(0.5f to 0.44f, 0.5f to 0.74f)
                canvas(0.4f, 0.74f); assertTrue("dragged here", writes()); click("Done")
                canvas(0.4f, 0.44f); assertTrue(writes()); assertFalse("no longer there", sees("Above the clouds")); click("Done")
                pull(0.5f to 0.74f, 0.5f to 0.8f, 0.5f to 0.935f, hold = true); assertTrue(has("Drop it here to delete it")); shot("stories_bin_phone")
                ui.onNodeWithTag("story_canvas").performMouseInput { release() }; rest(300); canvas(0.4f, 0.74f); assertTrue(writes()); assertFalse("in the bin", sees("Above the clouds")); click("Done")
                press("Undo"); rest(200); canvas(0.4f, 0.74f); assertTrue("and out of it again", sees("Above the clouds")); click("Done")
                press("Draw"); pull(0.2f to 0.6f, 0.4f to 0.5f, 0.7f to 0.62f, on = "draw_layer"); press("Fill"); press("Eraser")
                pull(0.15f to 0.3f, 0.85f to 0.32f, 0.2f to 0.4f, 0.85f to 0.44f, on = "draw_layer"); shot("stories_draw_phone")
                press("Colour from the picture"); assertFalse(tagged("draw_panel")); pull(0.5f to 0.62f, 0.5f to 0.66f, on = "pick_layer"); assertTrue("picked", tagged("draw_panel"))
                press("Undo"); press("Undo"); click("Done"); press("Stickers"); shot("stories_stickers_phone")
                click("Time"); shot("stories_time_phone"); canvas(0.5f, 0.5f); canvas(0.5f, 0.5f); shot("stories_clock_phone")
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
            // Bruno is in Tokyo today.
            val home = java.util.TimeZone.getDefault()
            try { java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Tokyo")); bruno.parts.stories.postMoment(mountains(1080, 1920), 1080, 1920, "Morning run", "") } finally { java.util.TimeZone.setDefault(home) }
            clara.moment().let { clara.parts.stories.drop(it) }
            until("his, and only the days of Clara") { ada.runOf(clara.me)?.count == 3 && ada.moments().friends.none { it.ring.authorId == clara.me && it.ring.stories.isNotEmpty() } }
            until("his") { ada.moments().friends.count { it.ring.stories.isNotEmpty() } == 1 }
        }
        stage(desk, 1180, 860) {
            press("Photos of the day, streak of 6, new photos"); waitText("No photo today yet"); rest(600); shot("moments_open_pc")
            val clock = runBlocking { ada.moments().friends.first { it.ring.authorId == bruno.me }.ring.stories.single() }.let { it.place!!.clock(it.at)!! }
            assertTrue(clock, Regex("Japan \\d\\d:\\d\\d").matches(clock)); assertTrue(sees(clock, part = true))
            assertTrue("whoever has none is there with their streak", sees("Clara") && sees("No photo yet", part = true) && has("Streak of 3 days"))
            click("Clara"); rest(300); assertFalse("nothing opens without a photo", tagged("story_viewer"))
            click("Take a photo"); wait("the camera, without asking") { tagged("camera") }; assertFalse("the gallery isn't offered", sees("Choose a photo"))
            rest(900); press("Take a photo"); wait("the editor") { tagged("story_canvas") }; rest(500)
            click("Next"); waitText("Photo of the day"); assertFalse("it always stays for a day", sees("How long it stays")); shot("moments_details_pc")
            click("Share"); wait("shared", 30) { runBlocking { ada.moments().mine.ring.stories.size == 1 } }
            waitText("Today's photo is up"); assertTrue(sees("7")); rest(400); shot("moments_done_pc")
            last("Bruno"); waitText("Morning run"); assertTrue("his clock", sees(clock, part = true)); rest(700); assertTrue("no screenshots of it", Shield.up); shot("moments_viewer_pc")
            press("Give it a heart"); wait("his heart") { runBlocking { bruno.parts.stories.viewers(bruno.moments().mine.ring.stories.single().id).first().any { it.liked } } }
            click("Add a comment"); waitText("Nobody has written anything yet."); words("Where was that?", "comments"); press("Send the comment")
            waitText("Where was that?"); rest(500); shot("comments_pc")
            wait("at Bruno's") { runBlocking { bruno.parts.stories.notes(bruno.moments().mine.ring.stories.single().id).first().size == 1 } }
            press("Delete this comment"); wait("taken back") { runBlocking { bruno.parts.stories.notes(bruno.moments().mine.ring.stories.single().id).first().isEmpty() } }
            escape(); escape(); wait("the viewer is closed") { !tagged("story_viewer") }
            assertFalse("only while it is open", Shield.up); shot("moments_seen_pc")
            press("Delete today's photo"); waitText("Delete today's photo?"); last("Delete")
            waitText("No photo today yet"); assertEquals(6, runBlocking { ada.runOf(ada.me)!!.count })
            press("Back from photos of the day"); wait("closed") { !tagged("moments") }
        }
    }

    @Test fun `the archive is a calendar with our photos to look at`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        val days = listOf(-27L, -20L, -19L, -6L, -2L, -1L, 0L)
        val skies = listOf(Color(38, 44, 92) to Color(244, 150, 108), Color(12, 60, 72) to Color(160, 220, 190), Color(80, 24, 60) to Color(250, 190, 120))
        runBlocking { days.forEachIndexed { i, d -> w.clock(15, ada, days = d); ada.parts.stories.postMoment(mountains(1080, 1920, skies[i % 3]), 1080, 1920, "Photo ${i + 1}", "") } }
        val today = ada.parts.stories.today().number
        fun name(d: Long) = java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.ENGLISH).format(java.time.LocalDate.ofEpochDay(today + d))
        stage(desk, 1180, 860) {
            press("Photos of the day, streak of 3"); rest(500); shot("archive_way_pc")
            press("Archive"); wait("the calendar") { tagged("archive") }; assertTrue(sees("Only you can see it · 7 photos")); rest(1500); shot("archive_pc")
            assertTrue("every day has its photo", days.filter { it > -7 }.all { has(name(it) + ", photo") }); assertTrue("and the others none", has(name(-3)))
            press(name(-1) + ", photo"); waitText("Photo 6"); assertTrue(sees(name(-1)) && sees("Only you can see it")); assertFalse("our own", Shield.up); rest(700); shot("archive_viewer_pc")
            rest(6_500); assertTrue("it stays until somebody goes on", sees("Photo 6"))
            press("Previous story"); waitText("Photo 5")
            press("Delete this photo"); waitText("Delete this photo?"); shot("archive_delete_pc"); last("Delete")
            waitText("Photo 6"); escape(); wait("back in the calendar") { !tagged("story_viewer") }
            assertTrue(sees("Only you can see it · 6 photos") && has(name(-2)) && !has(name(-2) + ", photo"))
            press("Back from the archive"); wait("closed") { !tagged("archive") }; assertTrue("the streak stays", sees("3"))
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

    @Test fun `somebody is named in a comment, and a notification leads there`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!; val bruno = w.account("Bruno"); val clara = w.account("Clara")
        val id = runBlocking {
            befriend(ada, bruno); befriend(ada, clara)
            until("known") { listOf(ada, bruno, clara).all { a -> a.parts.database.contacts().all().all { it.speaks != null } } }
            bruno.post("Alps").also { until("Ada has it") { ada.shows(bruno.me).size == 1 } }
        }
        fun texts(a: Account) = runBlocking { a.parts.stories.notes(id).first() }
        stage(desk, 1180, 860) {
            wait("the ring") { has("Bruno, new story") }; ada.parts.stories.wanted.value = com.fetch.core.data.Wanted(id)
            waitText("Alps"); waitText("Comments"); click("Add a comment, @ to mention somebody")
            words("Hey @", "comments"); wait("everybody to choose from") { has("Mention Bruno") && has("Mention Clara") }; shot("mention_offers_pc")
            words("br", "comments"); wait("only who fits") { has("Mention Bruno") && !has("Mention Clara") }
            press("Mention Bruno"); wait("the name") { sees("Hey @Bruno ") }; assertFalse(tagged("taggable"))
            words("wow", "comments"); shot("mention_written_pc"); press("Send the comment"); waitText("Hey @Bruno wow")
            wait("Bruno is named") { texts(bruno).singleOrNull()?.names?.singleOrNull()?.let { it.me && it.from == 4 && it.to == 10 } == true }
            words("@", "comments"); wait("again") { has("Mention Bruno") }; type(listOf(androidx.compose.ui.input.key.Key.Tab)); wait("Tab takes the first") { sees("@Bruno ") }
            runBlocking { bruno.parts.stories.comment(id, "@Ada come along", listOf(com.fetch.core.protocol.TagW(bruno.parts.stories.taggable(id).first { it.name == "Ada" }.tag, 0, 4))) }
            waitText("@Ada come along"); rest(500); shot("mention_me_pc")
        }
    }

    @Test fun `a tapped notification opens the comments of the story, or the photos of the day`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!
        val id = runBlocking { ada.post("Alps") }
        stage(desk, 1180, 860) {
            wait("the ring") { has("Your story") }
            ada.parts.stories.wanted.value = com.fetch.core.data.Wanted(id)
            waitText("Alps"); waitText("Comments"); escape(); escape(); wait("closed") { !tagged("story_viewer") }
            ada.parts.stories.wanted.value = com.fetch.core.data.Wanted(com.fetch.core.data.engine.MessagingEngine.MOMENTS)
            waitText("No photo today yet")
        }
    }

    /** What is drawn on that button, and whether any of it has a colour. The pictures of these people have none. */
    private fun Stage.look(label: String): Pair<List<Int>, Boolean> {
        val b = ui.onAllNodesWithContentDescription(label).onFirst().fetchSemanticsNode().boundsInRoot
        val i = ui.captureToImage().toAwtImage()
        val all = (b.top.toInt() until b.bottom.toInt()).flatMap { y -> (b.left.toInt() until b.right.toInt()).map { x -> i.getRGB(x, y) and 0xFFFFFF } }
        return all to all.any { v -> val c = listOf(v shr 16, v shr 8 and 255, v and 255); c.max() - c.min() > 60 }
    }

    /** How many places changed so much that it can't be the stars far behind them. */
    private fun changed(a: List<Int>, b: List<Int>) = a.zip(b).count { (x, y) -> listOf(16, 8, 0).any { kotlin.math.abs((x shr it and 255) - (y shr it and 255)) > 50 } }

    @Test fun `a ring has a colour and moves until everything was seen`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!; val bruno = w.account("Bruno"); val clara = w.account("Clara")
        runBlocking {
            befriend(ada, bruno); befriend(ada, clara)
            bruno.post("Alps"); clara.post("One"); clara.post("Two"); clara.post("Three")
            until("there") { ada.shows(bruno.me).size == 1 && ada.shows(clara.me).size == 3 }
            ada.parts.stories.seen(ada.shows(clara.me).first().id)
        }
        stage(desk, 1000, 420, 2f) {
            wait("the rings") { has("Bruno, new story") && has("Clara, new story") }; rest(900)
            val before = look("Bruno, new story"); shot("halo_a"); assertTrue("green, as the accent is grey", before.second)
            rest(700); val moved = changed(before.first, look("Bruno, new story").first); assertTrue("it moves: $moved", moved > 200); shot("halo_b")
            runBlocking { ada.parts.settings.update { it.copy(accent = 0xFFA98BFF, accent2 = 0xFFFF7AB6) } }; rest(900); shot("halo_accent")
            runBlocking { ada.parts.stories.seen(ada.shows(bruno.me).single().id) }
            wait("seen") { has("Bruno, story") }; rest(900)
            val after = look("Bruno, story"); assertFalse("no colour any more", after.second)
            rest(700); val still = changed(after.first, look("Bruno, story").first); assertTrue("and it stands: $still", still < 20); shot("halo_seen")
        }
    }

    @Test fun `the wheel stops on the right colour from anywhere`() {
        for (from in listOf(0f, 13f, 359f, 4321.5f)) for (red in listOf(true, false)) assertEquals("$from", red, com.fetch.feature.stories.redAt(com.fetch.feature.stories.landing(from, red)))
    }
}
