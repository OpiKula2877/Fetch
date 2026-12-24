package com.fetch.windows

import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** Windows' own dialogs for picking and saving files. */
object Files {
    val PICTURES = listOf("jpg", "jpeg", "png", "gif", "webp", "bmp")
    val VIDEOS = listOf("mp4", "m4v", "mov", "mkv", "webm", "avi", "3gp")
    private val SOUNDS = listOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac")

    /** The window the dialogs belong to. */
    var owner: Frame? = null

    /** Tests pick files without anybody clicking. */
    var picked: ((kinds: List<String>?) -> File?)? = null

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

    suspend fun open(kinds: List<String>?): File? {
        picked?.let { return it(kinds) }
        return withContext(Dispatchers.IO) {
            val d = FileDialog(owner, "Open", FileDialog.LOAD)
            if (kinds != null) d.file = kinds.joinToString(";") { "*.$it" }
            d.isVisible = true
            d.files.firstOrNull()
        }
    }

    suspend fun save(name: String): File? {
        picked?.let { return it(null) }
        return withContext(Dispatchers.IO) {
            val d = FileDialog(owner, "Save", FileDialog.SAVE)
            d.file = name
            d.isVisible = true
            d.files.firstOrNull()
        }
    }
}
