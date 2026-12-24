package android.net

import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

/** A file, wherever the phone would have an address of one. */
class Uri private constructor(val file: File) {
    val lastPathSegment: String? get() = file.name
    val path: String get() = file.path
    override fun toString(): String = file.toURI().toString()
    override fun equals(other: Any?) = other is Uri && other.file == file
    override fun hashCode() = file.hashCode()

    companion object {
        fun fromFile(file: File) = Uri(file)
        fun parse(text: String): Uri = if (text.startsWith("file:")) Uri(File(java.net.URI(text))) else Uri(File(text))
        fun encode(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
        fun decode(text: String): String = URLDecoder.decode(text, "UTF-8")
    }
}

/** Computers are rarely on a connection that counts every megabyte. */
object ConnectivityManager {
    val activeNetwork: Any? = null
    fun getNetworkCapabilities(network: Any?): NetworkCapabilities? = NetworkCapabilities
}

object NetworkCapabilities {
    const val NET_CAPABILITY_NOT_METERED = 11
    fun hasCapability(what: Int) = true
}
