package android.webkit

object MimeTypeMap {
    fun getSingleton() = this
    fun getMimeTypeFromExtension(extension: String): String? = KNOWN[extension.lowercase()] ?: java.net.URLConnection.guessContentTypeFromName("a.$extension")
    fun getExtensionFromMimeType(mime: String): String? = KNOWN.entries.firstOrNull { it.value == mime }?.key

    private val KNOWN = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp", "bmp" to "image/bmp", "heic" to "image/heic", "svg" to "image/svg+xml",
        "mp4" to "video/mp4", "m4v" to "video/mp4", "mkv" to "video/x-matroska", "webm" to "video/webm", "mov" to "video/quicktime", "avi" to "video/x-msvideo", "3gp" to "video/3gpp",
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "ogg" to "audio/ogg", "opus" to "audio/opus", "wav" to "audio/wav", "flac" to "audio/flac",
        "pdf" to "application/pdf", "txt" to "text/plain", "md" to "text/markdown", "csv" to "text/csv", "html" to "text/html", "json" to "application/json",
        "zip" to "application/zip", "7z" to "application/x-7z-compressed", "rar" to "application/vnd.rar", "apk" to "application/vnd.android.package-archive", "exe" to "application/vnd.microsoft.portable-executable",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    )
}
