@file:Suppress("unused", "UNUSED_PARAMETER")

package android.content

import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Uri
import android.webkit.MimeTypeMap
import com.fetch.core.common.bytesOnceFree
import com.fetch.core.common.takePlaceOf
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * What the shared code means by "where am I": the folder of one account. Every account has its own, so several
 * of them live side by side without knowing of each other.
 */
class Context(val root: File) {
    val filesDir: File get() = File(root, "files").apply { mkdirs() }
    val cacheDir: File get() = File(root, "cache").apply { mkdirs() }
    val applicationContext: Context get() = this
    val packageName: String get() = "com.fetch.windows"
    val contentResolver = ContentResolver()
    private val prefs = HashMap<String, SharedPreferences>()

    fun getDatabasePath(name: String): File = File(File(root, "databases").apply { mkdirs() }, name)
    fun deleteDatabase(name: String): Boolean {
        val f = getDatabasePath(name)
        listOf("-wal", "-shm", "-journal").forEach { File(f.path + it).delete() }
        return f.delete()
    }

    @Synchronized
    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs.getOrPut(name) { SharedPreferences(File(File(root, "prefs").apply { mkdirs() }, "$name.json")) }

    @Suppress("UNCHECKED_CAST")
    fun <T> getSystemService(type: Class<T>): T = when (type) {
        AudioManager::class.java -> AudioManager as T
        ConnectivityManager::class.java -> ConnectivityManager as T
        else -> error("There is no ${type.simpleName} on Windows")
    }

    /** Whatever keeps this account's files open lives in here. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun close() = runBlocking { scope.coroutineContext.job.cancelAndJoin() }

    companion object { const val MODE_PRIVATE = 0 }
}

/** Small values in a JSON file, written whole each time so a crash never leaves half of one. */
class SharedPreferences internal constructor(private val file: File) {
    private var map: Map<String, JsonElement> = read()

    /** One that can't be read right now must never pass for an empty one: the next write would erase what is in it, the keys of an account too. */
    private fun read(): Map<String, JsonElement> {
        val text = file.bytesOnceFree()?.decodeToString() ?: return emptyMap()
        return try { Json.parseToJsonElement(text) as JsonObject } catch (_: Exception) {
            file.copyTo(File(file.path + ".broken"), overwrite = true)
            emptyMap()
        }
    }

    val all: Map<String, Any?> @Synchronized get() = map.mapValues { (it.value as? JsonPrimitive)?.contentOrNull }
    @Synchronized fun contains(key: String) = key in map
    @Synchronized fun getString(key: String, otherwise: String?): String? = (map[key] as? JsonPrimitive)?.contentOrNull ?: otherwise
    @Synchronized fun getLong(key: String, otherwise: Long): Long = (map[key] as? JsonPrimitive)?.longOrNull ?: otherwise
    @Synchronized fun getInt(key: String, otherwise: Int): Int = getLong(key, otherwise.toLong()).toInt()
    @Synchronized fun getBoolean(key: String, otherwise: Boolean): Boolean = (map[key] as? JsonPrimitive)?.booleanOrNull ?: otherwise
    fun edit() = Editor()

    inner class Editor {
        private val steps = mutableListOf<(MutableMap<String, JsonElement>) -> Unit>()
        private fun set(key: String, value: JsonPrimitive?) = apply { steps += { m -> if (value == null) m.remove(key) else m[key] = value } }
        fun putString(key: String, value: String?) = set(key, value?.let { JsonPrimitive(it) })
        fun putLong(key: String, value: Long) = set(key, JsonPrimitive(value))
        fun putInt(key: String, value: Int) = set(key, JsonPrimitive(value))
        fun putBoolean(key: String, value: Boolean) = set(key, JsonPrimitive(value))
        fun remove(key: String) = set(key, null)
        fun clear() = apply { steps += { it.clear() } }
        fun apply() { commit() }
        fun commit(): Boolean = synchronized(this@SharedPreferences) {
            val next = map.toMutableMap().also { m -> steps.forEach { it(m) } }
            runCatching {
                file.parentFile.mkdirs()
                val part = File(file.path + ".new")
                part.writeText(Json.encodeToString(JsonObject.serializer(), JsonObject(next)))
                check(part.takePlaceOf(file))
                map = next
            }.isSuccess
        }
    }
}

/** Files somebody picked. On Windows a [Uri] is always a file. */
class ContentResolver {
    fun openInputStream(uri: Uri): InputStream? = uri.file.takeIf { it.isFile }?.inputStream()
    fun openOutputStream(uri: Uri): OutputStream? = uri.file.outputStream()
    fun getType(uri: Uri): String? = MimeTypeMap.getSingleton().getMimeTypeFromExtension(uri.file.extension.lowercase())
    fun query(uri: Uri, columns: Array<String>, where: String?, args: Array<String>?, order: String?): Cursor? = uri.file.takeIf { it.exists() }?.let { Cursor(it, columns) }
}

class Cursor internal constructor(private val file: File, private val columns: Array<String>) : Closeable {
    fun moveToFirst() = true
    fun isNull(i: Int) = false
    fun getString(i: Int): String? = if (columns[i] == android.provider.OpenableColumns.SIZE) getLong(i).toString() else file.name
    fun getLong(i: Int): Long = file.length()
    override fun close() = Unit
}
