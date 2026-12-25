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
    /** Words nobody can read without the password, not even the phone that hosts the server. */
    @Serializable
    data class Sealed(@SerialName("s") val salt: Bytes, @SerialName("d") val data: Bytes, @SerialName("h") val hint: String = "") : Fx

    /** Blows up at [at], on every phone, with the message. */
    @Serializable
    data class Bomb(val text: String, val at: Long) : Fx

    /** Opens at [at]. The app keeps it shut; it isn't encrypted against its reader. */
    @Serializable
    data class Capsule(val text: String, val at: Long) : Fx

    /** Gone [seconds] after somebody opened it. */
    @Serializable
    data class Burn(val text: String, @SerialName("s") val seconds: Int = 10) : Fx

    /** Shakes the chat it lands in. */
    @Serializable
    data object Quake : Fx

    /** Blows away everything written before [at]. Nothing is deleted. */
    @Serializable
    data class Nuke(val at: Long) : Fx

    /** Takes [targets] back: before the blast it defuses them, afterwards the messages return. */
    @Serializable
    data class Sweep(@SerialName("g") val targets: List<String>) : Fx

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
    val secret: Boolean get() = this is Sealed || this is Bomb || this is Capsule || this is Burn

    companion object {
        const val SEALED = "sealed"
        const val BOMB = "bomb"
        /** Hid the words until they were rubbed clear, up to 1.2.1. Now they are just words. */
        const val INK = "ink"
        const val CAPSULE = "capsule"
        const val BURN = "burn"
        const val QUAKE = "quake"
        const val NUKE = "nuke"
        const val SWEEP = "sweep"
        const val STICKER = "sticker"
        const val CLIP = "clip"
        const val ROUND = "round"
        const val FILE = "file"
        const val EVENT = "event"
        const val GAME = "game"
        const val MOVE = "move"
        const val THEME = "theme"
        const val LINK = "link"

        /** A nuke or a bomb may tick this long. */
        const val MIN_FUSE = 5_000L
        const val MAX_FUSE = 30L * 86_400_000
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
            is Bomb -> "Message with a timer"
            is Capsule -> "Time capsule"
            is Burn -> "Burns after reading"
            is Nuke -> "<NUKE>"
            is Sweep -> "<SWEEP_TIME>"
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
        Fx.SEALED to Fx.Sealed.serializer(), Fx.BOMB to Fx.Bomb.serializer(), Fx.CAPSULE to Fx.Capsule.serializer(),
        Fx.BURN to Fx.Burn.serializer(), Fx.QUAKE to Fx.Quake.serializer(), Fx.NUKE to Fx.Nuke.serializer(), Fx.SWEEP to Fx.Sweep.serializer(),
        Fx.STICKER to Fx.Sticker.serializer(), Fx.CLIP to Fx.Clip.serializer(), Fx.ROUND to Fx.Round.serializer(), Fx.FILE to Fx.File.serializer(),
        Fx.EVENT to Fx.Event.serializer(), Fx.GAME to Fx.Game.serializer(), Fx.MOVE to Fx.Move.serializer(), Fx.THEME to Fx.Theme.serializer(),
        Fx.LINK to Fx.Link.serializer(),
    )
}

fun Fx.wire(): FxW = when (this) {
    is Fx.Sealed -> pack(Fx.SEALED, Fx.Sealed.serializer(), this)
    is Fx.Bomb -> pack(Fx.BOMB, Fx.Bomb.serializer(), this)
    is Fx.Capsule -> pack(Fx.CAPSULE, Fx.Capsule.serializer(), this)
    is Fx.Burn -> pack(Fx.BURN, Fx.Burn.serializer(), this)
    Fx.Quake -> FxW(Fx.QUAKE)
    is Fx.Nuke -> pack(Fx.NUKE, Fx.Nuke.serializer(), this)
    is Fx.Sweep -> pack(Fx.SWEEP, Fx.Sweep.serializer(), this)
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

/** Who a message counts on when it changes a whole chat. */
object Blasts {
    /** A nuke whose clock makes sense for a message written at [sentAt]. A minute of slack covers clocks that disagree. */
    fun plausible(at: Long, sentAt: Long) = at >= sentAt && at - sentAt <= Fx.MAX_FUSE + 60_000

    data class Nuke(val id: String, val at: Long, val sentAt: Long, val swept: Boolean) {
        fun ticking(now: Long) = !swept && now < at
        fun blown(now: Long) = !swept && now >= at
    }

    /** [nukes] as (id, at, sentAt). A sweep may arrive before the nuke it takes back. */
    fun settle(nukes: List<Triple<String, Long, Long>>, sweeps: List<Fx.Sweep>): List<Nuke> {
        val swept = sweeps.flatMap { it.targets }.toSet()
        return nukes.map { (id, at, sent) -> Nuke(id, at, sent, id in swept) }.sortedBy { it.at }
    }

    /** Messages written up to this moment are blown away; 0 when nothing was. */
    fun gone(all: List<Nuke>, now: Long): Long = all.filter { it.blown(now) }.maxOfOrNull { it.at } ?: 0

    private val COMMAND = Regex("""<\s*NUKE(?:\s+(\d{1,7})\s*([smhd]))?\s*>""", RegexOption.IGNORE_CASE)
    private val SWEEP = Regex("""<\s*SWEEP[_ ]TIME\s*>""", RegexOption.IGNORE_CASE)

    sealed interface Command {
        /** [fuse] in milliseconds, or null when the time has yet to be picked. */
        data class Nuke(val fuse: Long?) : Command
        data object Sweep : Command
    }

    /** Reads a typed command. Only a message that is nothing else counts. */
    fun command(text: String): Command? {
        val t = text.trim()
        if (SWEEP.matches(t)) return Command.Sweep
        val m = COMMAND.matchEntire(t) ?: return null
        val n = m.groupValues[1].toLongOrNull() ?: return Command.Nuke(null)
        val unit = when (m.groupValues[2].lowercase()) { "s" -> 1_000L; "m" -> 60_000L; "h" -> 3_600_000L; else -> 86_400_000L }
        return Command.Nuke((n * unit).coerceIn(Fx.MIN_FUSE, Fx.MAX_FUSE))
    }
}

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
