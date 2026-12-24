package com.fetch.core.data

import android.content.Context
import com.fetch.core.crypto.Kdf
import com.fetch.core.crypto.Rand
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
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

class BackupException(message: String) : Exception(message)

/**
 * Encrypted backup: identity keys, profile, contacts, sessions and history in one file.
 * Format: "FETCHBK1" ‖ salt(16) ‖ XChaCha20-Poly1305(Argon2id(password, salt), payload).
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
        db.settle()
        val dbBytes = context.getDatabasePath(FetchDatabase.NAME).readBytes()
        val vaultJson = Json.encodeToString(mapSer, vault.exportAll().mapValues { it.value.b64() })
        val payload = ByteArrayOutputStream().also { bos ->
            DataOutputStream(bos).use { d ->
                val v = vaultJson.toByteArray()
                d.writeInt(v.size); d.write(v)
                d.writeInt(dbBytes.size); d.write(dbBytes)
            }
        }.toByteArray()
        val salt = Rand.bytes(16)
        val key = Kdf.argon2id(password.toByteArray(), salt, memoryKiB = 64 * 1024)
        out.write(MAGIC)
        out.write(salt)
        out.write(XChaCha20Poly1305.seal(key, payload, MAGIC))
        out.flush()
    }

    /** Restores a backup over the current (empty) profile. The app must restart afterwards. */
    suspend fun restore(password: String, input: InputStream) = withContext(Dispatchers.IO) {
        val all = input.readBytes()
        if (all.size < 24 || !all.copyOfRange(0, 8).contentEquals(MAGIC)) throw BackupException("That isn't a Fetch backup")
        val salt = all.copyOfRange(8, 24)
        val key = Kdf.argon2id(password.toByteArray(), salt, memoryKiB = 64 * 1024)
        val payload = runCatching { XChaCha20Poly1305.open(key, all.copyOfRange(24, all.size), MAGIC) }
            .getOrElse { throw BackupException("Wrong password or damaged file") }
        val d = DataInputStream(payload.inputStream())
        val vaultJson = ByteArray(d.readInt()).also(d::readFully).decodeToString()
        val dbBytes = ByteArray(d.readInt()).also(d::readFully)
        engine.stop()
        db.close()
        vault.importAll(Json.decodeFromString(mapSer, vaultJson).mapValues { it.value.unb64() })
        val path = context.getDatabasePath(FetchDatabase.NAME)
        listOf(path, java.io.File(path.path + "-wal"), java.io.File(path.path + "-shm")).forEach { it.delete() }
        path.writeBytes(dbBytes)
        identity.markRestored()
        identity.reload()
    }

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

    private companion object {
        val MAGIC = "FETCHBK1".toByteArray()
    }
}
