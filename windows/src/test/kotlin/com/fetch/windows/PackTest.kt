package com.fetch.windows

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import com.fetch.core.model.Message
import com.fetch.core.model.MessageKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files as Disk
import javax.imageio.ImageIO

/** Several photos at once, and a chat that looks the way its sample did. */
@OptIn(ExperimentalTestApi::class)
class PackTest {
    private fun picture(f: File, hue: Float, w: Int = 900, h: Int = 600) = f.apply {
        parentFile.mkdirs()
        val i = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        i.createGraphics().apply {
            paint = GradientPaint(0f, 0f, Color.getHSBColor(hue, 0.7f, 0.3f), w.toFloat(), h.toFloat(), Color.getHSBColor(hue + 0.12f, 0.6f, 0.95f)); fillRect(0, 0, w, h)
            color = Color(255, 255, 255, 200); fillOval(w / 3, h / 4, h / 2, h / 2); dispose()
        }
        ImageIO.write(i, "jpg", this)
    }

    private fun on(width: Int, height: Int, act: Stage.(World, Account, Account, String, String, File) -> Unit) = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!; val bruno = w.account("Bruno")
        val (a, b) = runBlocking { befriend(ada, bruno) }
        val root = Disk.createTempDirectory("fetch-pack").toFile(); File(root, "Pictures").mkdirs()
        Files.root = root
        val ways = Computer.ways.value
        Computer.change { it.copy(folder = null, rows = false, order = "") }
        try { stage(desk, width, height) { click("Bruno"); rest(300); act(w, ada, bruno, a, b, root) } } finally { Files.root = null; Files.picked = null; Computer.change { ways }; root.deleteRecursively() }
    }

    @Test fun `photos picked together arrive as one`() = on(1180, 860) { _, _, bruno, _, b, root ->
        val now = System.currentTimeMillis()
        val files = List(7) { n -> picture(File(root, "Pictures/IMG_${2040 + n}.jpg"), n / 7f, if (n % 3 == 0) 500 else 900, 700).also { it.setLastModified(now - n * 9_000_000L) } }
        fun got(): List<Message> = runBlocking { bruno.parts.chats.timeline(b).first().filter { it.kind == MessageKind.IMAGE } }
        plus("Photos or videos"); waitText("Choose photos or videos"); waitText("IMG_2046.jpg"); rest(900)
        files.forEach { press(it.name) }; waitText("7 chosen"); shot("pack/pick")
        press(files[6].name); waitText("6 chosen"); press(files[6].name)
        click("Choose 7"); waitText("Send 7 photos"); rest(900); shot("pack/preview")
        fill("Add a caption", "from the lake"); click("Send 7")
        wait("all of them", 40) { got().size == 7 }
        assertEquals("one pack", 1, got().map { it.attachment?.pack }.distinct().size); assertTrue(got()[0].attachment?.pack != null)
        assertTrue("the files stay where they are", files.all { it.exists() })
        val (two, three) = "a" to "b"
        runBlocking {
            val m = bruno.parts.media
            files.take(2).forEach { m.sendJpeg(b, it.readBytes(), 900, 700, "", null, pack = two) }
            bruno.parts.engine.sendText(b, "and these")
            files.drop(2).take(3).forEach { m.sendJpeg(b, it.readBytes(), 900, 700, "", null, pack = three) }
        }
        wait("those of Bruno", 25) { has("2 photos") && has("3 photos") && has("7 photos") }; rest(1500); shot("pack/chat")
        press("All 7 photos"); wait("all of them") { has("Photo 7 of 7") }; rest(900); shot("pack/all")
        press("Photo 2 of 7"); waitText("2 / 7"); rest(700); press("Next photo"); waitText("3 / 7"); rest(500); shot("pack/viewer")
        escape(); escape(); rest(400)
        menu("from the lake"); shot("pack/menu"); click("Delete"); waitText("Delete 7 photos"); click("Delete for everyone")
        wait("gone over there", 25) { got().count { it.deleted } == 7 }; waitText("7 photos deleted"); shot("pack/deleted")
    }

    /** What the pixels around the middle of a node look like, in the part of it given from 0 to 1. */
    private fun Stage.colour(tag: String, x: Float, y: Float): Color {
        val r = ui.onAllNodesWithTag(tag).onFirst().fetchSemanticsNode().boundsInRoot
        return Color(colourAt((r.left + r.width * x).toInt(), (r.top + r.height * y).toInt()))
    }

    @Test fun `the chat looks like its sample, and colours go down to black`() = on(460, 900) { _, ada, _, a, _, root ->
        // Red on the left, green in the middle, blue on the right: which of them is seen says how the photo lies.
        val photo = File(root, "stripes.jpg").apply { val i = BufferedImage(1200, 900, BufferedImage.TYPE_INT_RGB); i.createGraphics().apply { listOf(Color(200, 30, 30), Color(30, 170, 30), Color(30, 30, 200)).forEachIndexed { n, c -> color = c; fillRect(n * 400, 0, 400, 900) }; dispose() }; ImageIO.write(i, "jpg", this) }
        fun look() = runBlocking { ada.parts.chats.conversation(a).first()!!.look }
        fun slide(label: String, to: Float) { ui.onNodeWithContentDescription(label).performSemanticsAction(SemanticsActions.SetProgress) { it(to) }; rest(300) }
        press("Conversation options"); click("Appearance"); rest(400)
        Files.picked = { photo }
        click("Photo"); wait("the photo in the sample") { sees("Size") }; rest(700); shot("look2/start")
        ui.onNodeWithTag("look_sample").performMouseInput { moveTo(center); press(); repeat(12) { moveBy(Offset(12f, 0f)) }; release() }; rest(500); shot("look2/moved")
        val there = listOf(0.1f, 0.5f, 0.9f).map { colour("look_sample", it, 0.8f) }
        slide("Sent: hue", 0.33f); slide("Sent: darkness", 0.6f); rest(300); shot("look2/darker"); slide("Sent: darkness", 1f); rest(300); shot("look2/black")
        click("Save for both"); wait("it is kept", 25) { look().mine == 0xFF000000 }; say("in black"); rest(1500); shot("look2/chat")
        assertTrue("moved to its left edge: ${look()}", look().x < 100)
        val here = listOf(0.1f, 0.5f, 0.9f).map { colour("timeline", it, 0.4f) }
        there.zip(here).forEach { (s, c) -> assertTrue("sample $there, chat $here", kotlin.math.abs(s.red - c.red) + kotlin.math.abs(s.green - c.green) + kotlin.math.abs(s.blue - c.blue) < 60) }
        press("Conversation options"); click("Appearance"); rest(400); slide("Size of the photo", 0f); rest(400); shot("look2/whole"); click("Save for both"); wait("whole", 25) { look().zoom == 0 }; rest(1200); shot("look2/chat-whole")
    }
}
