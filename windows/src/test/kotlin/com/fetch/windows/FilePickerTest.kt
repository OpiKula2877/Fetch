package com.fetch.windows

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files as Disk
import javax.imageio.ImageIO

/** The window that picks files and places for new ones, on folders made for it. */
@OptIn(ExperimentalTestApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
class FilePickerTest {
    private fun picture(f: File, hue: Float, w: Int = 900, h: Int = 600) = f.apply {
        parentFile.mkdirs()
        val i = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        i.createGraphics().apply { paint = GradientPaint(0f, 0f, Color.getHSBColor(hue, 0.7f, 0.25f), w.toFloat(), h.toFloat(), Color.getHSBColor(hue + 0.12f, 0.6f, 0.95f)); fillRect(0, 0, w, h); color = Color(255, 255, 255, 190); fillOval(w / 3, h / 4, h / 2, h / 2); dispose() }
        ImageIO.write(i, "jpg", this)
    }

    private fun on(width: Int = 1180, height: Int = 800, act: Stage.(File) -> Unit) = World().use { w ->
        val desk = w.desk("Ada")
        val root = Disk.createTempDirectory("fetch-pick").toFile()
        val now = System.currentTimeMillis()
        listOf("Desktop", "Downloads", "Pictures", "Videos", "Music", "Documents").forEach { File(root, it).mkdirs() }
        repeat(9) { n -> picture(File(root, "Pictures/IMG_${2040 + n}.jpg"), n / 9f, if (n % 3 == 0) 500 else 900, 700).setLastModified(now - n * 9_000_000L) }
        listOf("Holidays", "Screenshots", "Wallpapers").forEach { File(root, "Pictures/$it").mkdirs() }
        picture(File(root, "Pictures/Holidays/lake.jpg"), 0.5f)
        File(root, "Pictures/notes.txt").writeText("no picture")
        File(root, "Downloads/huliva.apk").writeBytes(ByteArray(3_400_000)); File(root, "Downloads/c.zip").writeBytes(ByteArray(80_000)); File(root, "Documents/A rather long name of a contract, signed.pdf").writeBytes(ByteArray(420_000))
        Files.root = root
        val ways = Computer.ways.value
        Computer.change { it.copy(folder = null, rows = false, order = "") }
        try { stage(desk, width, height) { rest(500); act(root) } } finally { Files.root = null; Computer.change { ways }; root.deleteRecursively() }
    }

    private fun Stage.open() = wait("the picker") { ui.onAllNodesWithTag("file_picker").fetchSemanticsNodes(false).isNotEmpty() }

    @Test fun `a file is picked from the newest, from a folder and by its name`() = on { root ->
        val any = GlobalScope.async(Dispatchers.Default) { Files.open(null) }
        open(); waitText("huliva.apk"); rest(1200); shot("pick/recent")
        press("huliva.apk"); assertFalse("one click only picks", any.isCompleted); shot("pick/chosen")
        click("Choose"); wait("the file") { any.isCompleted }
        assertEquals(File(root, "Downloads/huliva.apk"), runBlocking { any.await() })

        val photo = GlobalScope.async(Dispatchers.Default) { Files.open(Files.PICTURES) }
        open(); waitText("Choose a photo"); wait("only pictures") { !has("huliva.apk") }
        click("Pictures"); waitText("IMG_2040.jpg"); assertFalse(has("notes.txt")); rest(1200); shot("pick/pictures")
        press("Show as a list"); rest(600); shot("pick/list"); press("Show as tiles")
        press("Holidays"); waitText("lake.jpg"); press("Back"); waitText("IMG_2040.jpg")
        fill("Search in Pictures, or paste a path", "lake"); wait("found below") { has("lake.jpg") && !has("IMG_2040.jpg") }; rest(600); shot("pick/search")
        type(listOf(Key.Enter)); wait("the photo") { photo.isCompleted }
        assertEquals(File(root, "Pictures/Holidays/lake.jpg"), runBlocking { photo.await() })

        val none = GlobalScope.async(Dispatchers.Default) { Files.open(null) }
        open(); escape(); wait("closed") { none.isCompleted }; assertNull(runBlocking { none.await() })
    }

    @Test fun `saving asks before it replaces something`() = on { root ->
        val to = GlobalScope.async(Dispatchers.Default) { Files.save("huliva.apk") }
        open(); waitText("Save as"); rest(600); shot("pick/save")
        click("Save"); waitText("Replace huliva.apk?"); assertFalse(to.isCompleted); shot("pick/replace"); click("Replace")
        wait("the place") { to.isCompleted }; assertEquals(File(root, "Downloads/huliva.apk"), runBlocking { to.await() })
    }

    @Test fun `a photo on the whole screen can be downloaded`() = World().use { w ->
        val desk = w.desk("Ada"); val ada = desk.current.value!!; val bruno = w.account("Bruno")
        val root = Disk.createTempDirectory("fetch-keep").toFile(); File(root, "Downloads").mkdirs()
        val (_, his) = runBlocking { befriend(ada, bruno) }
        Files.root = root
        try {
            runBlocking { bruno.parts.media.sendImage(his, android.net.Uri.fromFile(picture(File(root, "a.jpg"), 0.6f)), "", null) }
            stage(desk, 1180, 800) {
                click("Bruno"); wait("the photo", 25) { has("Photo") }; rest(800)
                press("Photo"); wait("on the whole screen") { has("Download") }; rest(500); shot("pick/photo")
                press("Download"); waitText("Saved to Downloads"); shot("pick/photo_saved")
                val got = File(root, "Downloads").listFiles()!!.single()
                assertTrue(got.name, Regex("Fetch_\\d{8}_\\d{6}\\.jpg").matches(got.name)); assertEquals(900, ImageIO.read(got).width)
            }
        } finally { Files.root = null; root.deleteRecursively() }
    }

    @Test fun `it fits a narrow window`() = on(460, 700) {
        val any = GlobalScope.async(Dispatchers.Default) { Files.open(null) }
        open(); waitText("huliva.apk"); rest(1200); shot("pick/narrow"); escape(); wait("closed") { any.isCompleted }
    }
}
