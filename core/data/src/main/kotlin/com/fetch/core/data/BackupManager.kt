package com.fetch.core.data

import android.content.Context
import com.fetch.core.common.takePlaceOf
import com.fetch.core.crypto.DecryptionException
import com.fetch.core.crypto.Kdf
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.SealedInput
import com.fetch.core.crypto.SealedOutput
import com.fetch.core.crypto.XChaCha20Poly1305
import com.fetch.core.crypto.b64
import com.fetch.core.crypto.unb64
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.empty
import com.fetch.core.database.settle
import com.fetch.core.datastore.SettingsStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

class BackupException(message: String) : Exception(message)

/**
 * Encrypted backup: identity keys, profile, contacts, sessions, history and our archive of photos in one file.
 * Format: "FETCHBK2" ‖ salt(16) ‖ [SealedOutput] with Argon2id(password, salt) of name ‖ size ‖ bytes for each file, and
 * an empty name at the end.
 */
@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vault: KeyVault,
    private val db: FetchDatabase,
    private val engine: MessagingEngine,
    private val identity: IdentityRepository,
    private val settings: SettingsStore,
    private val lock: LockRepository,
    private val media: MediaRepository,
    private val line: PhoneLine,
) {
    private val mapSer = MapSerializer(String.serializer(), String.serializer())

    suspend fun export(password: String, out: OutputStream) = withContext(Dispatchers.IO) {
        if (identity.linked) throw BackupException("This account lives on your phone. Make the backup there.")
        if (password.length < 8) throw BackupException("Use at least 8 characters")
        val stage = stage(context.cacheDir)
        try {
            db.settle()
            // A copy first: writing it out with everything else takes a while, and people go on writing.
            val copy = context.getDatabasePath(FetchDatabase.NAME).copyTo(File(stage, DATABASE))
            val ids = db.stories().keptIds().toSet()
            val salt = Rand.bytes(16)
            out.write(MAGIC)
            out.write(salt)
            val sealed = SealedOutput(out, key(password, salt), MAGIC + salt)
            val d = DataOutputStream(sealed)
            fun put(name: String, size: Long, from: InputStream) { d.writeUTF(name); d.writeLong(size); if (from.copyTo(d) != size) throw BackupException("Something changed meanwhile. Try again") }
            val keys = Json.encodeToString(mapSer, vault.exportAll().mapValues { it.value.b64() }).toByteArray()
            put(VAULT, keys.size.toLong(), keys.inputStream())
            copy.inputStream().use { put(DATABASE, copy.length(), it) }
            // One may be deleted right now.
            StoryRepository.folder(context).listFiles().orEmpty().filter { it.name.matches(PHOTO) && it.name.substringBefore('.') in ids }.sortedBy { it.name }
                .forEach { f -> val from = try { f.inputStream() } catch (_: FileNotFoundException) { return@forEach }; from.use { put(f.name, it.channel.size(), it) } }
            d.writeUTF("")
            d.flush()
            sealed.finish()
            out.flush()
        } finally { stage.deleteRecursively() }
    }

    /** Restores a backup over the current (empty) profile. The app must restart afterwards. */
    suspend fun restore(password: String, input: InputStream) = withContext(Dispatchers.IO) {
        // Not in the cache: Android would go on counting what comes from there as such.
        val stage = stage(context.filesDir)
        try {
            // Nothing here changes before all of it has turned out to be right.
            val keys = try { unpack(password, DataInputStream(input), stage) }
            catch (_: DecryptionException) { throw BackupException("Wrong password or damaged file") } catch (_: EOFException) { throw BackupException("Wrong password or damaged file") }
            engine.stop()
            db.close()
            vault.importAll(Json.decodeFromString(mapSer, keys).mapValues { it.value.unb64() })
            val path = context.getDatabasePath(FetchDatabase.NAME)
            listOf(path, File(path.path + "-wal"), File(path.path + "-shm")).forEach { it.delete() }
            fun move(from: File, to: File) { if (!from.takePlaceOf(to)) from.copyTo(to, overwrite = true) }
            path.parentFile?.mkdirs()
            move(File(stage, DATABASE), path)
            stage.listFiles().orEmpty().filter { it.name.matches(PHOTO) }.forEach { move(it, File(StoryRepository.folder(context), it.name)) }
            // Whoever is still running here doesn't learn of it: the marks are for the app that starts after this.
            identity.markRestored()
        } finally { stage.deleteRecursively() }
    }

    /** Lays the files of a backup into [stage] and returns the keys. */
    private fun unpack(password: String, from: DataInputStream, stage: File): String {
        val head = ByteArray(24)
        try { from.readFully(head) } catch (_: EOFException) { throw BackupException("That isn't a Fetch backup") }
        val magic = head.copyOf(8); val salt = head.copyOfRange(8, 24)
        if (magic.contentEquals(FIRST)) {
            val d = DataInputStream(XChaCha20Poly1305.open(key(password, salt), from.readBytes(), FIRST).inputStream())
            val keys = ByteArray(d.readInt()).also(d::readFully).decodeToString()
            File(stage, DATABASE).writeBytes(ByteArray(d.readInt()).also(d::readFully))
            return keys
        }
        if (!magic.contentEquals(MAGIC)) throw BackupException("That isn't a Fetch backup")
        val d = DataInputStream(SealedInput(from, key(password, salt), MAGIC + salt))
        var keys: String? = null
        while (true) {
            val name = d.readUTF().ifEmpty { break }
            val size = d.readLong()
            if (name == VAULT) { if (size !in 0..MOST_KEYS) throw EOFException(); keys = ByteArray(size.toInt()).also(d::readFully).decodeToString(); continue }
            // What a later version adds is passed over. Names become files, so they may be nothing else.
            val to = if (name == DATABASE || name.matches(PHOTO)) File(stage, name).outputStream() else Nowhere
            to.use { d.pour(size, it) }
        }
        if (d.read() != -1 || !File(stage, DATABASE).exists()) throw EOFException()
        return keys ?: throw EOFException()
    }

    private fun InputStream.pour(size: Long, to: OutputStream) {
        val b = ByteArray(64 * 1024); var left = size
        while (left > 0) { val n = read(b, 0, minOf(left, b.size.toLong()).toInt()); if (n < 0) throw EOFException(); to.write(b, 0, n); left -= n }
    }

    private fun key(password: String, salt: ByteArray) = Kdf.argon2id(password.toByteArray(), salt, memoryKiB = 64 * 1024)
    private fun stage(dir: File) = File(dir, "backup").apply { deleteRecursively(); mkdirs() }

    /** Panic wipe: everything goes, the app restarts as a fresh install. */
    suspend fun wipeEverything() = withContext(Dispatchers.IO) {
        // Linked devices are told to let go of their copies. Without a connection that must not hold up anything.
        withTimeoutOrNull(3_000) { runCatching { line.farewell?.invoke() } }
        engine.stop()
        runCatching { db.empty() }
        db.close()
        context.deleteDatabase(FetchDatabase.NAME)
        media.wipe()
        settings.clear()
        lock.clearPin()
        vault.wipe()
        identity.forget()
    }

    private object Nowhere : OutputStream() { override fun write(b: Int) = Unit; override fun write(b: ByteArray, off: Int, len: Int) = Unit }

    private companion object {
        val MAGIC = "FETCHBK2".toByteArray()
        /** Up to 1.4.1: vault and database in one box, without photos. */
        val FIRST = "FETCHBK1".toByteArray()
        const val VAULT = "vault"
        const val DATABASE = "database"
        const val MOST_KEYS = 64L * 1024 * 1024
        /** Of the archive: a photo, or what plays to it. */
        val PHOTO = Regex("[0-9a-f]{32}\\.(jpg|m4a)")
    }
}
