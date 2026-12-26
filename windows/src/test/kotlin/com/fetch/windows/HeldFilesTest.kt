package com.fetch.windows

import com.fetch.core.common.takePlaceOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.concurrent.thread

/** An antivirus or a backup reads a file just when it is to be replaced. Windows says no to that. */
class HeldFilesTest {
    private fun hold(file: File, ms: Long) {
        val open = file.inputStream()
        thread { Thread.sleep(ms); open.close() }
    }

    @Test fun `a file that is being read is replaced a moment later`() {
        val dir = Files.createTempDirectory("fetch-held").toFile()
        try {
            val old = File(dir, "old").apply { writeText("old") }
            val new = File(dir, "new").apply { writeText("new") }
            hold(old, 400)
            assertFalse("Windows would have allowed it", new.renameTo(old))
            assertTrue(new.takePlaceOf(old))
            assertEquals("new", old.readText())
            assertFalse(File(dir, "missing").takePlaceOf(old))
            assertEquals("new", old.readText())
        } finally { dir.deleteRecursively() }
    }

    @Test fun `settings and keys are kept although their files are being read`() = World().use { w ->
        val ada = w.account("Ada")
        runBlocking {
            // The first change makes the file. On a busy computer nothing else may have done that yet.
            ada.parts.settings.update { it.copy(sendTyping = !it.sendTyping) }
            hold(File(w.folder("Ada"), "files/datastore/fetch_settings.preferences_pb"), 500)
            ada.parts.settings.update { it.copy(notificationPreview = !it.notificationPreview) }
            val keys = w.folder("Ada").walk().filter { it.isFile && it.parentFile.name == "prefs" }.toList()
            assertTrue(keys.isNotEmpty())
            keys.forEach { hold(it, 500) }
            ada.parts.calls.setTurnPassword("still here")
        }
        w.close("Ada")
        assertEquals("still here", w.reopen("Ada").parts.calls.turnPassword.value)
    }

    /** Taken for empty, it would get a new key, and the account would be gone for good. */
    @Test fun `an account survives being opened while its keys can't be read`() = World().use { w ->
        val me = w.account("Ada").me; w.close("Ada")
        val locks = listOf("prefs/fetch_vault.json", "vault.key").map { f -> RandomAccessFile(File(w.folder("Ada"), f), "rw").let { it to it.channel.lock() } }
        thread { Thread.sleep(700); locks.forEach { (file, _) -> file.close() } }
        assertEquals(me, w.reopen("Ada").parts.identity.identity.value?.id)
        w.close("Ada"); assertEquals(me, w.reopen("Ada").parts.identity.identity.value?.id)
    }

    @Test fun `linking finishes although the settings can't be written`() = World().use { w ->
        val ada = w.account("Ada")
        runBlocking {
            ada.parts.settings.update { it.copy(sendReadReceipts = !it.sendReadReceipts) }
            val theirs = ada.parts.settings.current().sendReadReceipts
            // Made here, so there is a file to hold.
            w.empty("pc").parts.settings.update { it.copy(sendReadReceipts = !theirs) }
            w.close("pc")
            val open = File(w.folder("pc"), "files/datastore/fetch_settings.preferences_pb").inputStream()
            val pc = open.use { w.link(ada) }
            pc.parts.guest.active(true)
            until("the phone's settings", 60) { pc.parts.settings.current().sendReadReceipts == theirs }
        }
    }

    @Test fun `a removed account leaves nothing behind`() = World().use { w ->
        val desk = w.desk("home")
        runBlocking {
            val first = desk.current.value!!
            val second = desk.add()
            w.settle(second, "Second")
            hold(File(second.folder, "vault.key"), 2_500)
            second.parts.backup.wipeEverything()
            desk.reopen(second)
            assertEquals(first, desk.current.value)
            until("its folder to be gone") { !second.folder.exists() }
            assertTrue(first.folder.exists())
        }
    }
}
