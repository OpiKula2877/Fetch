package com.fetch.core.protocol

import com.fetch.core.crypto.Kdf
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.Schnorr
import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.X25519
import com.fetch.core.crypto.hexToBytes
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * What a phone and a computer linked to it tell each other. The account lives on the phone: its keys, and the state
 * of every encrypted chat, never leave it. The computer has keys of its own that open nothing but this channel. It
 * gets a copy of what there is to see, and asks the phone to do whatever the user does on it.
 *
 * Everything here travels in the same sealed and signed envelopes as messages, on relays that don't keep it, or
 * straight from one to the other over a connection whose fingerprints came in such envelopes.
 */
@Serializable
sealed class LinkMsg {
    // ── getting to know each other ──

    /** Phone to a computer that shows [LinkCode]. Sealed to a key only somebody who saw the code can work out. */
    @Serializable @SerialName("knock")
    data class Knock(@SerialName("n") val name: String) : LinkMsg()

    /** The computer's answer. [LinkCode.fits] proves it is the one whose screen shows the code. */
    @Serializable @SerialName("card")
    data class Card(@SerialName("i") val identity: IdentityW, @SerialName("x") val nonce: Bytes, @SerialName("n") val name: String, @SerialName("s") val system: String) : LinkMsg()

    /** The user said yes on the phone. */
    @Serializable @SerialName("welcome")
    data class Welcome(@SerialName("r") val relays: List<String>) : LinkMsg()

    /** The computer isn't linked (any more) and has to let go of its copy. */
    @Serializable @SerialName("removed")
    data object Removed : LinkMsg()

    // ── being there ──

    /** Computer to phone, every half a minute and whenever something of it changes. */
    @Serializable @SerialName("hello")
    data class Hello(
        @SerialName("v") val version: String,
        /** What it knows about the account, see [Me.mark]. */
        @SerialName("m") val mark: String = "",
        /** Somebody sits in front of it with Fetch open. */
        @SerialName("a") val active: Boolean = false,
        /** A call goes on there. */
        @SerialName("b") val busy: Boolean = false,
        /** It just came, or came back: what was said to it before got lost. */
        @SerialName("f") val fresh: Boolean = false,
    ) : LinkMsg()

    /** The phone's side of it: also who writes and who is there, which no table holds. */
    @Serializable @SerialName("here")
    data class Here(
        @SerialName("v") val version: String,
        @SerialName("b") val busy: Boolean = false,
        @SerialName("w") val typing: Map<String, List<String>> = emptyMap(),
        /** Null: the same as last time. */
        @SerialName("o") val online: Map<String, List<String>>? = null,
    ) : LinkMsg()

    /** The account as its owner sees it, and the settings that belong to it rather than to one device. */
    @Serializable @SerialName("me")
    data class Me(
        @SerialName("p") val profile: ProfileW,
        @SerialName("s") val status: String,
        @SerialName("b") val banner: Bytes? = null,
        @SerialName("m") val motion: Bytes? = null,
        @SerialName("w") val password: String,
        @SerialName("c") val prefs: PrefsW,
        /** What the phone looks like. Taken over once, when a computer is new. */
        @SerialName("l") val look: String = "",
        @SerialName("k") val mark: String = "",
    ) : LinkMsg()

    // ── the copy ──

    /** Asks for whatever is new after [seq], for older things from [back] on, and for the rows [again]. Repeated until answered. */
    @Serializable @SerialName("pull")
    data class Pull(@SerialName("n") val ask: Long, @SerialName("s") val seq: Long, @SerialName("b") val back: String, @SerialName("a") val again: List<String> = emptyList()) : LinkMsg()

    /** Rows of tables, and where to ask on from. Counts only if it answers the last [Pull]. */
    @Serializable @SerialName("rows")
    data class Rows(@SerialName("n") val ask: Long, @SerialName("d") val data: Bytes, @SerialName("s") val seq: Long, @SerialName("b") val back: String, @SerialName("l") val left: Long = 0) : LinkMsg()

    /** Asks for something that lies in a file on the phone. */
    @Serializable @SerialName("want")
    data class Want(@SerialName("n") val ask: Long, @SerialName("k") val kind: String, @SerialName("i") val id: String) : LinkMsg()

    @Serializable @SerialName("bytes")
    data class Loaded(@SerialName("n") val ask: Long, @SerialName("d") val data: Bytes? = null) : LinkMsg()

    // ── doing things ──

    /** Carried out once, however often it arrives. */
    @Serializable @SerialName("do")
    data class Do(@SerialName("i") val id: String, @SerialName("a") val act: Act) : LinkMsg()

    /** [seq]: once the copy has got that far, it shows what the act did. */
    @Serializable @SerialName("done")
    data class Done(@SerialName("i") val id: String, @SerialName("r") val value: String = "", @SerialName("e") val error: String? = null, @SerialName("s") val seq: Long = 0) : LinkMsg()

    @Serializable @SerialName("typing")
    data class Typing(@SerialName("c") val conversation: String, @SerialName("a") val active: Boolean) : LinkMsg()

    /**
     * Opens the direct connection between the two ([PeerSignal.hash] is [LinkCodec.ROAD]), or hands a file from one to the
     * other. With [with] it goes on to somebody else, or came from there: a computer reaches others only through its phone.
     */
    @Serializable @SerialName("peer")
    data class Peer(@SerialName("s") val signal: PeerSignal, @SerialName("w") val with: IdentityW? = null, @SerialName("r") val room: String? = null) : LinkMsg()

    /** Something the phone would show a notification for. */
    @Serializable @SerialName("news")
    data class News(
        @SerialName("k") val kind: Kind, @SerialName("i") val id: String, @SerialName("n") val title: String = "", @SerialName("x") val text: String = "",
        /** The message it was written under. Since 1.5.2, as all below. */
        @SerialName("th") val thread: String? = null,
        /** Which story or photo of the day it is about. With SEEN: what was said about that one has been read. */
        @SerialName("st") val story: String? = null,
        /** It is about hearts, not comments. */
        @SerialName("h") val heart: Boolean = false,
    ) : LinkMsg() {
        @Serializable enum class Kind { MESSAGE, CONTACT, JOIN, SERVER, SEEN, SERVER_SEEN, /** Since 1.3.3. */ STORY }
    }

    // ── calls ──

    @Serializable @SerialName("cout")
    data class CallOut(@SerialName("to") val to: IdentityW, @SerialName("r") val room: String? = null, @SerialName("s") val signal: CallSignal, @SerialName("k") val stored: Boolean) : LinkMsg()

    @Serializable @SerialName("cin")
    data class CallIn(@SerialName("f") val from: IdentityW, @SerialName("s") val signal: CallSignal) : LinkMsg()

    @Serializable @SerialName("vout")
    data class VoiceOut(@SerialName("c") val conversation: String, @SerialName("g") val tag: String, @SerialName("in") val inside: Boolean) : LinkMsg()

    @Serializable @SerialName("vin")
    data class VoiceIn(@SerialName("c") val conversation: String, @SerialName("f") val who: IdentityW, @SerialName("g") val tag: String, @SerialName("in") val inside: Boolean) : LinkMsg()

    @Serializable @SerialName("probe")
    data class Probe(@SerialName("s") val server: String) : LinkMsg()

    /** The call was picked up or turned down somewhere else: stop ringing. */
    @Serializable @SerialName("taken")
    data class Taken(@SerialName("i") val call: String) : LinkMsg()
}

/** Settings that belong to the account and not to one of its devices. */
@Serializable
data class PrefsW(
    val receipts: Boolean, val typing: Boolean, val online: Boolean, val lastSeen: Boolean, val screenshots: Boolean, val disappearing: Long,
    val relays: List<String>, val media: String, val stun: List<String>, val turn: String = "", val turnUser: String = "", val turnPassword: String = "", val hide: Boolean = false, val entrance: String = "",
)

/** Things the phone does because the user did them on a computer. */
@Serializable
sealed class Act {
    // people
    @Serializable @SerialName("add") data class AddContact(val code: String, val password: String) : Act()
    @Serializable @SerialName("accept") data class Accept(val id: String) : Act()
    @Serializable @SerialName("decline") data class Decline(val id: String) : Act()
    @Serializable @SerialName("block") data class Block(val id: String) : Act()
    @Serializable @SerialName("verified") data class Verified(val id: String, val on: Boolean) : Act()
    @Serializable @SerialName("nick") data class Nickname(val id: String, val name: String?) : Act()
    @Serializable @SerialName("open") data class OpenDirect(val id: String) : Act()
    @Serializable @SerialName("saved") data object OpenSaved : Act()

    // messages
    /** [body] is finished: what didn't fit into it was uploaded by the computer. */
    @Serializable @SerialName("send") data class Send(val id: String, val conversation: String, val body: Body) : Act()
    @Serializable @SerialName("forward") data class Forward(val id: String, val message: String, val to: String) : Act()
    @Serializable @SerialName("retry") data class Retry(val message: String) : Act()
    @Serializable @SerialName("edit") data class Edit(val message: String, val text: String) : Act()
    @Serializable @SerialName("unsend") data class DeleteForAll(val message: String) : Act()
    @Serializable @SerialName("drop") data class DeleteForMe(val message: String) : Act()
    @Serializable @SerialName("react") data class React(val message: String, val emoji: String, val on: Boolean) : Act()
    @Serializable @SerialName("burn") data class OpenBurning(val message: String) : Act()
    @Serializable @SerialName("read") data class Read(val conversation: String, val until: Long) : Act()
    @Serializable @SerialName("later") data class Later(
        val id: String, val conversation: String, val text: String, val fx: String? = null, val replyTo: String? = null, val threadRoot: String? = null, val at: Long, val createdAt: Long,
    ) : Act()
    @Serializable @SerialName("unlater") data class DropLater(val id: String) : Act()
    @Serializable @SerialName("pick") data class Pick(val conversation: String, val game: String, val n: Int, val lock: String, val key: String) : Act()
    @Serializable @SerialName("show") data class ShowPick(val conversation: String, val game: String, val n: Int) : Act()

    // chats
    @Serializable @SerialName("mute") data class Mute(val conversation: String, val on: Boolean) : Act()
    @Serializable @SerialName("pin") data class Pin(val conversation: String, val on: Boolean) : Act()
    /** [picture] goes with a [value] of "image:". */
    @Serializable @SerialName("wall") data class Background(val conversation: String, val value: String?, val picture: Bytes? = null, val look: ChatLook? = null) : Act()
    @Serializable @SerialName("useshared") data class UseShared(val conversation: String, val on: Boolean) : Act()
    @Serializable @SerialName("share") data class Share(val conversation: String, val value: String, val picture: Body.Media? = null, val look: ChatLook? = null) : Act()
    @Serializable @SerialName("timer") data class Disappearing(val conversation: String, val seconds: Long) : Act()
    @Serializable @SerialName("clear") data class DeleteChat(val conversation: String) : Act()

    // groups
    @Serializable @SerialName("group") data class CreateGroup(val title: String, val members: List<String>, val avatar: Bytes? = null) : Act()
    @Serializable @SerialName("gadd") data class AddMembers(val group: String, val members: List<String>) : Act()
    @Serializable @SerialName("gdrop") data class RemoveMember(val group: String, val member: String) : Act()
    @Serializable @SerialName("gadmin") data class SetAdmin(val group: String, val member: String, val on: Boolean) : Act()
    @Serializable @SerialName("gname") data class RenameGroup(val group: String, val title: String) : Act()
    @Serializable @SerialName("gleave") data class LeaveGroup(val group: String) : Act()

    // servers
    @Serializable data class MaskW(val name: String, val avatar: Bytes? = null, val apart: Boolean = false)
    @Serializable @SerialName("snew") data class CreateServer(val name: String, val accent: Long, val mask: MaskW? = null) : Act()
    @Serializable @SerialName("sjoin") data class JoinServer(val code: String, val mask: MaskW? = null) : Act()
    @Serializable @SerialName("smask") data class SetMask(val server: String, val mask: MaskW? = null) : Act()
    @Serializable @SerialName("sinvite") data class Invite(val server: String, val uses: Int, val valid: Long) : Act()
    @Serializable @SerialName("sop") data class Admin(val server: String, val op: ServerOp) : Act()
    @Serializable @SerialName("sasset") data class PutAsset(val server: String, val key: String, val data: Bytes? = null) : Act()
    @Serializable @SerialName("spost") data class Post(val conversation: String, val body: Body) : Act()
    @Serializable @SerialName("snotify") data class Notify(val server: String, val level: String) : Act()
    @Serializable @SerialName("sforget") data class ForgetServer(val server: String) : Act()
    /** Since 1.4.0. */
    @Serializable @SerialName("spause") data class PauseServer(val server: String, val off: Boolean) : Act()
    /** Since 1.5.0: keep somebody else's server going while its host is away, or stop. */
    @Serializable @SerialName("sstand") data class StandIn(val server: String, val on: Boolean) : Act()
    @Serializable @SerialName("srefresh") data class Refresh(val server: String) : Act()

    // stories
    /** [story] is finished, as in [Send]. [hidden]: friends who don't get it. */
    @Serializable @SerialName("story") data class PostStory(val story: Body.Story, val hidden: List<String> = emptyList()) : Act()
    @Serializable @SerialName("unstory") data class DropStory(val id: String) : Act()
    @Serializable @SerialName("sawstory") data class SeenStory(val id: String, /** Since 1.5.2: not the story, but what was said about it. */ val news: Boolean = false, val hearts: Boolean = false) : Act()
    // Since 1.3.3. An older phone can't read these, so it has to say its version first.
    @Serializable @SerialName("likestory") data class LikeStory(val id: String, val on: Boolean) : Act()
    @Serializable @SerialName("note") data class Comment(val story: String, val id: String, val text: String, val tags: List<TagW> = emptyList()) : Act()
    @Serializable @SerialName("unnote") data class DropComment(val id: String) : Act()
    /** Since 1.5.0: takes a photo of the day out of our archive. */
    @Serializable @SerialName("unkeep") data class DropKept(val id: String) : Act()
    /** A bet on the wheel. The answer is empty when it was lost. */
    @Serializable @SerialName("spin") data class Spin(val red: Boolean) : Act()

    // things kept
    @Serializable @SerialName("stick") data class KeepSticker(val name: String, val data: Bytes, val sheet: Bytes? = null, val source: String, val origin: String? = null) : Act()
    @Serializable @SerialName("fav") data class Favourite(val id: String, val on: Boolean) : Act()
    @Serializable @SerialName("unstick") data class DropSticker(val id: String) : Act()
    @Serializable @SerialName("used") data class UsedSticker(val id: String) : Act()
    @Serializable @SerialName("clip") data class KeepClip(val name: String, val mime: String, val data: Bytes, val duration: Long, val source: String) : Act()
    @Serializable @SerialName("clipname") data class RenameClip(val id: String, val name: String) : Act()
    @Serializable @SerialName("unclip") data class DropClip(val id: String) : Act()

    // calls
    @Serializable @SerialName("called") data class Called(
        val call: String, val conversation: String, val caller: String, val incoming: Boolean, val video: Boolean, val outcome: String, val startedAt: Long, val duration: Long, val text: String,
    ) : Act()
    @Serializable @SerialName("callseen") data object CallsSeen : Act()
    @Serializable @SerialName("uncall") data class ForgetCall(val id: String) : Act()
    @Serializable @SerialName("uncalls") data object ClearCalls : Act()

    // the account
    @Serializable @SerialName("profile") data class Profile(val profile: ProfileW, val banner: Bytes? = null, val motion: Bytes? = null, val heavy: Boolean) : Act()
    @Serializable @SerialName("status") data class Status(val status: String) : Act()
    @Serializable @SerialName("password") data class Password(val password: String) : Act()
    @Serializable @SerialName("prefs") data class Prefs(val prefs: PrefsW) : Act()
    /** The computer lets go of the account. */
    @Serializable @SerialName("bye") data object Bye : Act()
}

/**
 * The code a computer shows so a phone can find it. It is a fingerprint of the computer's own keys, so whoever takes
 * a picture of it still can't pass another computer off as this one. Two keys for the first contact come from it too.
 */
object LinkCode {
    private const val PREFIX = "fetch-pc:"
    private const val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"
    private const val LENGTH = 28
    /** A code nobody used in this time is replaced by a new one. */
    const val VALID = 5 * 60_000L

    /** Keys for a computer, made on it. */
    fun keys(): LocalKeys = keysOf(Ed25519.generate().private, X25519.generate().private, Schnorr.generatePrivateKey())

    fun keysOf(sign: ByteArray, dh: ByteArray, inbox: ByteArray) =
        LocalKeys(sign, dh, inbox, IdentityW(Ed25519.publicFrom(sign).toHex(), X25519.publicFrom(dh).toHex(), Schnorr.publicKey(inbox).toHex()))

    fun nonce(): ByteArray = Rand.bytes(16)

    /** 28 letters and digits nobody mixes up: about 138 bits. */
    fun of(computer: IdentityW, nonce: ByteArray): String {
        val h = sha256("fetch-link-v1|${computer.sign}|${computer.dh}|${computer.inbox}|${nonce.toHex()}".toByteArray())
        var n = java.math.BigInteger(1, h)
        val base = java.math.BigInteger.valueOf(ALPHABET.length.toLong())
        return buildString { repeat(LENGTH) { val (q, r) = n.divideAndRemainder(base); append(ALPHABET[r.toInt()]); n = q } }
    }

    fun fits(code: String, card: LinkMsg.Card): Boolean = clean(code) == of(card.identity, card.nonce)

    /** What the QR code says. */
    fun picture(code: String) = PREFIX + code
    /** In groups of four, for typing it off. */
    fun spoken(code: String) = code.chunked(4).joinToString(" ")

    fun clean(text: String): String = text.trim().lowercase().removePrefix(PREFIX).filter { !it.isWhitespace() && it != '-' }
    fun looksRight(text: String): Boolean = clean(text).let { it.length == LENGTH && it.all(ALPHABET::contains) }

    /** Where phone and computer meet for the first time. */
    fun meeting(code: String): LocalKeys {
        val c = clean(code).toByteArray()
        fun part(name: String) = Kdf.hkdf(c, "fetch-link-v1".toByteArray(), name, 32)
        return keysOf(part("sign"), part("dh"), part("inbox"))
    }
}

/** Packs messages and cuts them into pieces that fit through a relay or a data channel. */
object LinkCodec {
    /** Stands where a file's name would be when a signal is about the line itself. */
    const val ROAD = "link"
    /** Base64 is applied twice on the way out; more than this and an event passes the 64 KB many relays allow. */
    const val RELAY_PIECE = 28 * 1024
    const val PIPE_PIECE = 15 * 1024
    private const val HEAD = 12
    private const val MAX = 48 * 1024 * 1024

    fun pack(m: LinkMsg): ByteArray {
        val d = Deflater(Deflater.BEST_SPEED)
        try {
            d.setInput(WireJson.encodeToString(LinkMsg.serializer(), m).toByteArray())
            d.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (!d.finished()) out.write(buf, 0, d.deflate(buf))
            return out.toByteArray()
        } finally { d.end() }
    }

    fun unpack(data: ByteArray): LinkMsg {
        val i = Inflater()
        try {
            i.setInput(data)
            val out = ByteArrayOutputStream(data.size * 3)
            val buf = ByteArray(16 * 1024)
            while (!i.finished()) {
                val n = try { i.inflate(buf) } catch (e: java.util.zip.DataFormatException) { throw ProtocolException("Broken message") }
                if (n == 0 && (i.needsInput() || i.needsDictionary())) throw ProtocolException("Broken message")
                out.write(buf, 0, n)
                if (out.size() > MAX) throw ProtocolException("Message too long")
            }
            return WireJson.decodeFromString(LinkMsg.serializer(), out.toByteArray().decodeToString())
        } finally { i.end() }
    }

    fun cut(data: ByteArray, size: Int): List<ByteArray> {
        val id = Rand.bytes(8)
        val count = maxOf(1, (data.size + size - 1) / size)
        require(count <= 0xFFFF) { "Message too long" }
        return List(count) { n ->
            val from = n * size
            val to = minOf(data.size, from + size)
            ByteArray(HEAD + to - from).also {
                id.copyInto(it)
                it[8] = (n ushr 8).toByte(); it[9] = n.toByte(); it[10] = (count ushr 8).toByte(); it[11] = count.toByte()
                data.copyInto(it, HEAD, from, to)
            }
        }
    }

    /** Puts pieces together again, in whatever order they come. */
    class Joiner {
        private class Open(val parts: Array<ByteArray?>) { var here = 0; var bytes = 0 }
        private val open = object : LinkedHashMap<String, Open>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Open>?) = size > 12
        }

        /** The whole message once its last piece is here. */
        @Synchronized
        fun add(piece: ByteArray): ByteArray? {
            if (piece.size < HEAD) return null
            fun two(at: Int) = ((piece[at].toInt() and 0xff) shl 8) or (piece[at + 1].toInt() and 0xff)
            val n = two(8); val count = two(10)
            if (count == 0 || n >= count) return null
            val body = piece.copyOfRange(HEAD, piece.size)
            if (count == 1) return body
            val id = piece.copyOf(8).toHex()
            val o = open.getOrPut(id) { Open(arrayOfNulls(count)) }
            if (o.parts.size != count || o.parts[n] != null) return null
            o.parts[n] = body; o.here++; o.bytes += body.size
            if (o.bytes > MAX) { open.remove(id); return null }
            if (o.here < count) return null
            open.remove(id)
            val out = ByteArray(o.bytes)
            var at = 0
            o.parts.forEach { p -> p!!.copyInto(out, at); at += p.size }
            return out
        }
    }
}
