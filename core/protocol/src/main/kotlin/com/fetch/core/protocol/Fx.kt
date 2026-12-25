package com.fetch.core.protocol

import com.fetch.core.crypto.Kdf
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.XChaCha20Poly1305
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import com.fetch.core.model.MessageEffect
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What a message does beyond showing its words. It rides inside the message kinds every version knows, so a
 * phone that has never heard of [kind] still shows the message's own text instead of dropping it.
 */
@Serializable
data class FxW(@SerialName("k") val kind: String, @SerialName("d") val data: String = "")

sealed interface Fx : MessageEffect {
    /** Words nobody can read without the password, not even the phone that hosts the server. Up to 1.3.2; since then they can only be opened. */
    @Serializable
    data class Sealed(@SerialName("s") val salt: Bytes, @SerialName("d") val data: Bytes, @SerialName("h") val hint: String = "") : Fx

    /** A picture without a bubble. [size] is its side in dp; [sheet] its frames if it moves. */
    @Serializable
    data class Sticker(@SerialName("n") val name: String, @SerialName("z") val size: Int, @SerialName("m") val sheet: Bytes? = null) : Fx

    /** A short sound that can be kept and played in voice rooms. */
    @Serializable
    data class Clip(@SerialName("n") val name: String) : Fx

    /** A video shot as a circle. */
    @Serializable
    data object Round : Fx

    /** A file that waits on its sender's phone until somebody asks for it. [hash] is its [Pieces.root]. */
    @Serializable
    data class File(@SerialName("n") val name: String, @SerialName("h") val hash: String, @SerialName("p") val preview: Bytes? = null) : Fx

    @Serializable
    data class Event(@SerialName("n") val title: String, val at: Long, @SerialName("pl") val place: String = "", @SerialName("ab") val about: String = "") : Fx

    @Serializable
    data class Game(@SerialName("g") val game: String, /** Hangman's word, not readable at a glance. */ @SerialName("w") val word: String = "") : Fx

    /** Step [n] of the game that message [game] started. */
    @Serializable
    data class Move(@SerialName("g") val game: String, val n: Int, @SerialName("m") val move: String) : Fx

    /** Somebody's look, ready to be put on. */
    @Serializable
    data class Theme(val code: String) : Fx

    /** What the page behind [url] says about itself. The sender's device looked it up, so nobody else has to ask the site. */
    @Serializable
    data class Link(@SerialName("u") val url: String, @SerialName("n") val title: String, @SerialName("ab") val about: String = "", @SerialName("p") val picture: Bytes? = null) : Fx

    /** Words that must not leak into previews, search, forwards or old versions. */
    val secret: Boolean get() = this is Sealed

    companion object {
        const val SEALED = "sealed"
        const val STICKER = "sticker"
        const val CLIP = "clip"
        const val ROUND = "round"
        const val FILE = "file"
        const val EVENT = "event"
        const val GAME = "game"
        const val MOVE = "move"
        const val THEME = "theme"
        const val LINK = "link"

        const val MIN_STICKER = 64
        const val MAX_STICKER = 280

        /** What [w] says, or null when this version doesn't know it or it makes no sense. */
        fun of(w: FxW?): Fx? {
            val serializer = FxKinds.all[w?.kind] ?: return null
            return runCatching { WireJson.decodeFromString(serializer, w!!.data.ifEmpty { "{}" }) }.getOrNull()
        }

        /** Only on photos, sounds and files; everything else belongs to text. */
        fun onMedia(f: Fx) = f is Sticker || f is Clip || f is Round || f is File

        /** What phones without this kind show, and what lists and notifications say. */
        fun fallback(f: Fx, text: String = ""): String = when (f) {
            is Sealed -> "Sealed message"
            is Event -> "Event: ${f.title}"
            is Game -> Games.name(f.game)
            is Move -> "Played a move"
            is Theme -> f.code
            else -> text
        }
    }
}

/** Apart from [Fx], whose own setup must not wait for that of its kinds. */
private object FxKinds {
    val all: Map<String, KSerializer<out Fx>> = mapOf(
        Fx.SEALED to Fx.Sealed.serializer(),
        Fx.STICKER to Fx.Sticker.serializer(), Fx.CLIP to Fx.Clip.serializer(), Fx.ROUND to Fx.Round.serializer(), Fx.FILE to Fx.File.serializer(),
        Fx.EVENT to Fx.Event.serializer(), Fx.GAME to Fx.Game.serializer(), Fx.MOVE to Fx.Move.serializer(), Fx.THEME to Fx.Theme.serializer(),
        Fx.LINK to Fx.Link.serializer(),
    )
}

fun Fx.wire(): FxW = when (this) {
    is Fx.Sealed -> pack(Fx.SEALED, Fx.Sealed.serializer(), this)
    is Fx.Sticker -> pack(Fx.STICKER, Fx.Sticker.serializer(), this)
    is Fx.Clip -> pack(Fx.CLIP, Fx.Clip.serializer(), this)
    Fx.Round -> FxW(Fx.ROUND)
    is Fx.File -> pack(Fx.FILE, Fx.File.serializer(), this)
    is Fx.Event -> pack(Fx.EVENT, Fx.Event.serializer(), this)
    is Fx.Game -> pack(Fx.GAME, Fx.Game.serializer(), this)
    is Fx.Move -> pack(Fx.MOVE, Fx.Move.serializer(), this)
    is Fx.Theme -> pack(Fx.THEME, Fx.Theme.serializer(), this)
    is Fx.Link -> pack(Fx.LINK, Fx.Link.serializer(), this)
}

private fun <T> pack(kind: String, s: KSerializer<T>, value: T) = FxW(kind, WireJson.encodeToString(s, value))

val Body.fx: Fx? get() = when (this) {
    is Body.Text -> Fx.of(fxw)?.takeUnless(Fx::onMedia)
    is Body.Media -> Fx.of(fxw)?.takeIf(Fx::onMedia)
    else -> null
}

/** Answers to an event. They are plain reactions, so phones without events can answer as well. */
object Rsvp {
    const val YES = "✅"
    const val MAYBE = "🤔"
    const val NO = "❌"
    val all = listOf(YES, MAYBE, NO)
}

/**
 * Kinds of messages there were up to 1.3.2: bombs, capsules, messages that burned, earthquakes, nukes and what took
 * them back. Friends with an older version still send them, and old chats have them. Now they are just their words.
 */
object Retired {
    const val BOMB = "bomb"
    private const val CAPSULE = "capsule"
    private const val BURN = "burn"
    val kinds = setOf(BOMB, CAPSULE, BURN, "ink", "quake", "nuke", "sweep")

    /** [text] is null when the words stand in the message itself. A bomb is gone at [until]; what burned goes [seconds] after it was read. */
    class Was(val text: String?, val until: Long? = null, val seconds: Long = 0)

    @Serializable
    private class Inside(val text: String? = null, val at: Long? = null)

    /** What [w] was, or null if it isn't one of these. */
    fun of(w: FxW?): Was? {
        if (w == null || w.kind !in kinds) return null
        val i = runCatching { WireJson.decodeFromString(Inside.serializer(), w.data.ifEmpty { "{}" }) }.getOrNull()
        return when (w.kind) {
            BOMB -> Was(i?.text, i?.at)
            CAPSULE -> Was(i?.text)
            BURN -> Was(i?.text, seconds = 60)
            else -> Was(null)
        }
    }
}

/** Without a kind that is no more. */
fun Body.Text.plain(): Body.Text = Retired.of(fxw)?.let { copy(text = it.text ?: text, fxw = null) } ?: this

/** Password-sealed words: Argon2id stretches the password, XChaCha20-Poly1305 locks the text. */
object Sealing {
    private const val CONTEXT = "fetch-sealed-v1"

    fun seal(text: String, password: String, hint: String = ""): Fx.Sealed {
        val salt = Rand.bytes(16)
        return Fx.Sealed(salt, XChaCha20Poly1305.seal(key(password, salt), Envelope.pad(text.toByteArray()), CONTEXT.toByteArray()), hint.trim().take(60))
    }

    /** Null when the password is wrong. Slow on purpose: call it off the main thread. */
    fun open(s: Fx.Sealed, password: String): String? =
        runCatching { Envelope.unpad(XChaCha20Poly1305.open(key(password, s.salt), s.data, CONTEXT.toByteArray())).decodeToString() }.getOrNull()

    private fun key(password: String, salt: ByteArray) = Kdf.argon2id(password.trim().toByteArray(), salt)
}

/** Numbers of an app version, compared part by part. */
object Versions {
    private fun parts(v: String): List<Int>? =
        v.trim().removePrefix("v").removePrefix("V").substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }.takeIf { it.isNotEmpty() }

    /** False whenever either isn't a version: better no update than a wrong one. */
    fun newer(candidate: String, installed: String): Boolean {
        val a = parts(candidate) ?: return false
        val b = parts(installed) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = (a.getOrElse(i) { 0 }).compareTo(b.getOrElse(i) { 0 })
            if (d != 0) return d > 0
        }
        return false
    }
}

/** Hides a word from a glance at the raw message. It keeps honest players honest, nothing more. */
object Veil {
    fun on(word: String, salt: String): String = mix(word.toByteArray(), salt).toHex()
    fun off(veiled: String, salt: String): String = runCatching {
        mix(veiled.chunked(2).map { it.toInt(16).toByte() }.toByteArray(), salt).decodeToString()
    }.getOrDefault("")

    private fun mix(b: ByteArray, salt: String): ByteArray {
        val k = sha256("fetch-veil|$salt".toByteArray())
        return ByteArray(b.size) { (b[it].toInt() xor k[it % k.size].toInt()).toByte() }
    }
}
