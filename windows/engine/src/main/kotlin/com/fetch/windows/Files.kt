package com.fetch.windows

import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sun.jna.platform.win32.KnownFolders
import com.sun.jna.platform.win32.Shell32Util
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** Picking and saving files: in a window of ours, or in Windows' own where there is none to show it. */
object Files {
    /** Somebody has to pick up to [most] files of these [kinds] (null for any), or a place for a new one called [name]. */
    class Ask internal constructor(val kinds: List<String>?, val name: String?, val most: Int = 1) {
        internal val answer = CompletableDeferred<List<File>>()
        fun give(file: File?) = give(listOfNotNull(file))
        fun give(files: List<File>) { answer.complete(files) }
    }

    /** What the window has to ask right now. */
    var asking: Ask? by mutableStateOf(null)
        private set

    /** How many windows show what is being asked. */
    @Volatile var shown = 0

    val PICTURES = listOf("jpg", "jpeg", "png", "gif", "webp", "bmp")
    val VIDEOS = listOf("mp4", "m4v", "mov", "mkv", "webm", "avi", "3gp")
    val SOUNDS = listOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac")

    /** The window the dialogs belong to. */
    var owner: Frame? = null

    /** Tests pick files without anybody clicking. */
    var picked: ((kinds: List<String>?) -> File?)? = null

    /** Tests have folders of their own in here, instead of somebody's real ones. */
    var root: File? = null

    val downloads: File get() = folder(KnownFolders.FOLDERID_Downloads, "Downloads")

    /** Where people keep their things. Each of them can have been moved, to OneDrive for example. */
    fun homes(): List<Pair<String, File>> = listOf(
        "Desktop" to folder(KnownFolders.FOLDERID_Desktop, "Desktop"), "Downloads" to downloads,
        "Pictures" to folder(KnownFolders.FOLDERID_Pictures, "Pictures"), "Videos" to folder(KnownFolders.FOLDERID_Videos, "Videos"),
        "Music" to folder(KnownFolders.FOLDERID_Music, "Music"), "Documents" to folder(KnownFolders.FOLDERID_Documents, "Documents"),
    ).filter { it.second.isDirectory }

    private fun folder(id: com.sun.jna.platform.win32.Guid.GUID, usual: String) =
        root?.let { File(it, usual) } ?: File(runCatching { Shell32Util.getKnownFolderPath(id) }.getOrNull() ?: "${System.getProperty("user.home")}\\$usual")

    private suspend fun ask(a: Ask): List<File> {
        asking?.give(emptyList())
        asking = a
        try { return a.answer.await() } finally { if (asking === a) asking = null }
    }

    /** Endings for kinds of files as Android names them; null for any. */
    fun kinds(mimes: List<String>): List<String>? = mimes.flatMap { m ->
        when {
            m == "*/*" || m == "application/octet-stream" -> return null
            m == "image/*" -> PICTURES
            m == "video/*" -> VIDEOS
            m == "audio/*" -> SOUNDS
            else -> listOfNotNull(MimeTypeMap.getSingleton().getExtensionFromMimeType(m))
        }
    }.ifEmpty { null }

    suspend fun open(kinds: List<String>?): File? = openMany(kinds, 1).firstOrNull()

    /** The files in the order they were picked. */
    suspend fun openMany(kinds: List<String>?, most: Int): List<File> {
        picked?.let { return listOfNotNull(it(kinds)) }
        if (shown > 0) return ask(Ask(kinds, null, most))
        return withContext(Dispatchers.IO) {
            val d = FileDialog(owner, "Open", FileDialog.LOAD)
            d.isMultipleMode = most > 1
            if (kinds != null) d.file = kinds.joinToString(";") { "*.$it" }
            d.isVisible = true
            d.files.take(most)
        }
    }

    suspend fun save(name: String): File? {
        picked?.let { return it(null) }
        if (shown > 0) return ask(Ask(null, name)).firstOrNull()
        return withContext(Dispatchers.IO) {
            val d = FileDialog(owner, "Save", FileDialog.SAVE)
            d.file = name
            d.isVisible = true
            d.files.firstOrNull()
        }
    }
}
