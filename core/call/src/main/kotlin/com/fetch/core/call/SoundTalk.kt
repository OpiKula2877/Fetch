package com.fetch.core.call

import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import com.fetch.core.protocol.WireJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What goes over a call's second channel, next to the sound's own bytes. */
@Serializable
internal data class SoundNote(
    @SerialName("k") val kind: String,
    @SerialName("h") val hash: String,
    @SerialName("n") val name: String = "",
    @SerialName("s") val size: Int = 0,
    @SerialName("e") val entrance: Boolean = false,
)

/** Sounds heard in calls lately, so each travels once. */
class SoundCache(private val most: Int = 48) {
    private val kept = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>) = size > most
    }
    operator fun get(hash: String): ByteArray? = kept[hash]
    operator fun set(hash: String, data: ByteArray) { kept[hash] = data }
}

/**
 * Short sounds between us and one other person in a call. Only the name of a sound is sent; whoever doesn't
 * have it yet asks for its bytes. Whether we want to hear it at all is decided before asking.
 */
internal class SoundTalk(
    private val say: (data: ByteArray, binary: Boolean) -> Unit,
    private val cache: SoundCache,
    private val clock: () -> Long,
    private val wanted: (entrance: Boolean) -> Boolean,
    private val onSound: (name: String, data: ByteArray, entrance: Boolean) -> Unit,
) {
    private class Asked(val note: SoundNote, val at: Long)

    private val offered = HashSet<String>()
    private val asked = HashMap<String, Asked>()
    private val plays = ArrayDeque<Long>()
    private var coming: SoundNote? = null
    private var got = java.io.ByteArrayOutputStream()

    fun play(name: String, data: ByteArray, entrance: Boolean = false) {
        if (data.size !in 1..MAX) return
        val hash = sha256(data).toHex()
        cache[hash] = data
        offered += hash
        note(SoundNote(PLAY, hash, name.take(24), data.size, entrance))
    }

    fun onText(text: String) {
        val n = runCatching { WireJson.decodeFromString(SoundNote.serializer(), text) }.getOrNull() ?: return
        when (n.kind) {
            PLAY -> {
                val now = clock()
                while (plays.isNotEmpty() && now - plays.first() > WINDOW) plays.removeFirst()
                if (n.size !in 1..MAX || plays.size >= IN_WINDOW || !wanted(n.entrance)) return
                plays += now
                val here = cache[n.hash]
                if (here != null) return onSound(n.name.take(24), here, n.entrance)
                if (asked.size >= IN_WINDOW * 2) asked.clear()
                val before = asked.put(n.hash, Asked(n, now))
                if (before == null) note(SoundNote(WANT, n.hash))
            }
            // Only what we offered to this person, never anything else we happen to have.
            WANT -> if (offered.remove(n.hash)) cache[n.hash]?.let { data ->
                note(SoundNote(DATA, n.hash, size = data.size))
                data.asList().chunked(PIECE).forEach { say(it.toByteArray(), true) }
            }
            DATA -> if (n.hash in asked && n.size in 1..MAX) { coming = n; got = java.io.ByteArrayOutputStream() }
        }
    }

    fun onBytes(piece: ByteArray) {
        val c = coming ?: return
        got.write(piece)
        if (got.size() < c.size) return
        coming = null
        val data = got.toByteArray()
        val a = asked.remove(c.hash) ?: return
        if (data.size != c.size || sha256(data).toHex() != c.hash) return
        cache[c.hash] = data
        if (clock() - a.at < LATE) onSound(a.note.name.take(24), data, a.note.entrance)
    }

    private fun note(n: SoundNote) = say(WireJson.encodeToString(SoundNote.serializer(), n).toByteArray(), false)

    companion object {
        const val MAX = 64 * 1024
        const val PIECE = 16 * 1024
        private const val PLAY = "play"
        private const val WANT = "want"
        private const val DATA = "data"
        /** Nobody gets to hammer on the board: this many sounds in this long. */
        const val IN_WINDOW = 5
        const val WINDOW = 4_000L
        /** A sound that took longer than this to come would only confuse. */
        const val LATE = 8_000L
    }
}
