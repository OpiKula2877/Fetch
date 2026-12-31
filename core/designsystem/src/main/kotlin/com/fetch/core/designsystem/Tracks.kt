package com.fetch.core.designsystem

import java.text.Normalizer

/** One sound file on the phone. [address] opens it, [folder] is the one it lies in. */
class Track(val address: String, val title: String, val artist: String?, val file: String, val folder: String, val ms: Long) {
    internal val words = plain("$title ${artist.orEmpty()} $file $folder")
}

/** Those that have every word of [query] somewhere, whatever the order, capitals and accents. */
fun List<Track>.matching(query: String): List<Track> {
    val parts = plain(query).split(' ').filter { it.isNotEmpty() }
    return if (parts.isEmpty()) this else filter { t -> parts.all { it in t.words } }
}

private val marks = Regex("\\p{M}+")
private fun plain(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").lowercase()
