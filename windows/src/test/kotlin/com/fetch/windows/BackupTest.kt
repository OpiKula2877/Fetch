package com.fetch.windows

import com.fetch.core.crypto.Kdf
import com.fetch.core.crypto.XChaCha20Poly1305
import com.fetch.core.crypto.b64
import com.fetch.core.data.BackupException
import com.fetch.core.data.BackupManager
import com.fetch.core.data.KeyVault
import com.fetch.core.database.settle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

/** An account goes into a file and comes back out of it on another device. */
class BackupTest {
    private val password = "correct horse"
    private suspend fun fails(a: Account, file: ByteArray, password: String = this.password) = try { a.parts.backup.restore(password, file.inputStream()); throw AssertionError("It worked") } catch (e: BackupException) { e.message!! }
    /** An account that isn't anybody's yet. Settings aren't part of a backup, so it has to know where the others are. */
    private suspend fun fresh(w: World) = w.empty("New").also { a -> a.parts.settings.update { it.copy(relays = listOf(w.relay.url), blossomServer = w.relay.media) } }
    private fun files(name: String, w: World) = File(w.folder(name), "files/stories")

    @Test fun `everything comes back, the photos of the archive too`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            val (a, b) = befriend(ada, bruno); bruno.parts.engine.sendText(b, "hello"); until("it") { "hello" in ada.texts(a) }
            w.clock(15, ada, days = -1)
            val first = ada.parts.stories.postMoment(mountains(1080, 1920), 1080, 1920, "Alps", "", tone(1_500), "Wind")
            w.clock(15, ada); val second = ada.moment("Next day")
            ada.parts.stories.post(storyPicture(), 540, 960, "Only a story", "", 3_600_000, emptyList())
            val photos = listOf(first, second).associateWith { ada.parts.stories.picture(it)!!.readBytes() }; val sound = ada.parts.stories.sound(first)!!.readBytes()
            val before = ada.runOf(ada.me)!!
            val file = ByteArrayOutputStream().also { ada.parts.backup.export(password, it) }.toByteArray()
            assertTrue("nothing lies around", !File(w.folder("Ada"), "cache/backup").exists())
            w.close("Ada")

            val new = fresh(w)
            assertEquals("Wrong password or damaged file", fails(new, file, "not this one"))
            assertEquals("Wrong password or damaged file", fails(new, file.copyOf(file.size - 1_000)))
            assertEquals("Wrong password or damaged file", fails(new, file.copyOf().also { it[file.size / 2] = (it[file.size / 2] + 1).toByte() }))
            assertEquals("That isn't a Fetch backup", fails(new, "something else altogether, and long enough".toByteArray()))
            assertTrue("nothing has changed yet", !new.parts.identity.hasIdentity && files("New", w).list().orEmpty().isEmpty())
            new.parts.backup.restore(password, file.inputStream())
            // The one that starts next asks everybody for new keys. This one must not do it in its place.
            delay(700); assertTrue(new.parts.identity.identity.value == null && KeyVault(new.context).contains("restored"))
            assertTrue("nothing lies around", !File(w.folder("New"), "files/backup").exists())
            // What is in the file counts, not what the media server still has.
            assertEquals(setOf("$first.jpg", "$first.m4a", "$second.jpg"), files("New", w).list()!!.toSet())
            w.close("New")

            val back = w.reopen("New"); w.clock(15, back)
            assertEquals("Ada", back.parts.identity.identity.value!!.profile.displayName)
            until("the chat") { "hello" in back.texts(a) }
            assertEquals(listOf("Alps", "Next day"), back.parts.stories.archive.first().map { it.title })
            photos.forEach { (id, bytes) -> assertArrayEquals(bytes, back.parts.stories.picture(id)!!.readBytes()) }
            assertArrayEquals(sound, back.parts.stories.sound(first)!!.readBytes())
            assertEquals(before, back.runOf(back.me))
            back.parts.engine.sendText(a, "from the new one"); until("Bruno reads it", 40) { "from the new one" in bruno.texts(b) }
            assertTrue("still there after tidying up", back.parts.stories.picture(first) != null)
        }
    }

    @Test fun `a backup from before there was an archive still opens`() = World().use { w ->
        runBlocking {
            val ada = w.account("Ada"); val bruno = w.account("Bruno")
            val (a, b) = befriend(ada, bruno); bruno.parts.engine.sendText(b, "hello"); until("it") { "hello" in ada.texts(a) }
            // As 1.4.1 wrote it.
            val vault = BackupManager::class.java.getDeclaredField("vault").apply { isAccessible = true }.get(ada.parts.backup) as KeyVault
            ada.parts.database.settle()
            val keys = Json.encodeToString(vault.exportAll().mapValues { it.value.b64() }).toByteArray(); val db = w.folder("Ada").walk().first { it.name == "fetch.db" }.readBytes()
            val plain = ByteArrayOutputStream().also { o -> DataOutputStream(o).run { writeInt(keys.size); write(keys); writeInt(db.size); write(db) } }.toByteArray()
            val magic = "FETCHBK1".toByteArray(); val salt = ByteArray(16) { 7 }
            val file = magic + salt + XChaCha20Poly1305.seal(Kdf.argon2id(password.toByteArray(), salt, memoryKiB = 64 * 1024), plain, magic)
            w.close("Ada")
            val new = fresh(w)
            assertEquals("Wrong password or damaged file", fails(new, file, "not this one"))
            new.parts.backup.restore(password, file.inputStream()); w.close("New")
            val back = w.reopen("New")
            assertEquals("Ada", back.parts.identity.identity.value!!.profile.displayName); until("the chat") { "hello" in back.texts(a) }
            assertTrue(back.parts.stories.archive.first().isEmpty())
        }
    }
}
