package com.fetch.core.protocol

import com.fetch.core.crypto.b64
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import com.fetch.core.crypto.unb64
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json

object B64Serializer : KSerializer<ByteArray> {
    override val descriptor = PrimitiveSerialDescriptor("B64", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: ByteArray) = encoder.encodeString(value.b64())
    override fun deserialize(decoder: Decoder): ByteArray = decoder.decodeString().unb64()
}

typealias Bytes = @Serializable(with = B64Serializer::class) ByteArray

val WireJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
    classDiscriminator = "t"
}

/** How a chat looks besides its background. A colour of 0 is the usual one. */
@Serializable
data class ChatLook(
    /** How much of the background is covered in black, in percent. At 0 a picture is shown as it is. */
    @SerialName("d") val dim: Int = 0,
    /** The bubbles of whoever is looking, and the colour they fade into. */
    @SerialName("m") val mine: Long = 0,
    @SerialName("m2") val mine2: Long = 0,
    /** Everybody else's bubbles. */
    @SerialName("t") val theirs: Long = 0,
    /** A photo behind the chat: at 0 all of it can be seen, at 100 it just fills the chat, above that it is so many percent of that. */
    @SerialName("z") val zoom: Int = 100,
    /** Which part of it, from the left and the top edge (0) to the right and the bottom one (1000). */
    @SerialName("x") val x: Int = 500,
    @SerialName("y") val y: Int = 500,
) {
    /** What came from somebody else, made to fit. */
    fun clean() = ChatLook(dim.coerceIn(0, MAX_DIM), solid(mine), if (mine == 0L) 0 else solid(mine2), solid(theirs), zoom.coerceIn(0, MAX_ZOOM), x.coerceIn(0, 1000), y.coerceIn(0, 1000))
    fun write(): String? = takeIf { it != ChatLook() }?.let { WireJson.encodeToString(serializer(), it) }

    companion object {
        /** Darker than this there would be nothing left to see. */
        const val MAX_DIM = 90
        const val MAX_ZOOM = 300
        private fun solid(c: Long) = if (c == 0L) 0L else 0xFF000000L or (c and 0xFFFFFFL)
        fun read(text: String?): ChatLook = text?.let { runCatching { WireJson.decodeFromString(serializer(), it).clean() }.getOrNull() } ?: ChatLook()
    }
}

/** Public keys of a person, hex encoded. */
@Serializable
data class IdentityW(
    @SerialName("s") val sign: String,
    @SerialName("d") val dh: String,
    @SerialName("i") val inbox: String,
)

@Serializable
data class ProfileW(
    @SerialName("n") val name: String,
    @SerialName("a") val about: String = "",
    @SerialName("p") val avatar: Bytes? = null,
    @SerialName("l") val look: ProfileLookW? = null,
)

/** Colours, picture frame and effect of a profile. Keys a phone doesn't know are drawn as nothing. */
@Serializable
data class ProfileLookW(
    @SerialName("c") val accent: Long = 0,
    @SerialName("c2") val accent2: Long = 0,
    @SerialName("f") val frame: String = "",
    @SerialName("x") val effect: String = "",
    @SerialName("b") val banner: String = "",
    /** Which rank for photos of the day they show: its days, 0 for the highest, -1 for none. Whether they have it is up to their days. */
    @SerialName("r") val rank: Int = 0,
)

/**
 * Outer layer, carried (sealed) inside every envelope. Only the frame types
 * that establish sessions travel without a ratchet.
 */
@Serializable
sealed class Frame {
    /** Asks to become a contact. [proof] binds the request to the recipient's contact password. */
    @Serializable
    @SerialName("req")
    data class ContactRequest(
        val profile: ProfileW,
        @SerialName("ek") val ephemeral: String,
        @SerialName("pf") val proof: String,
        @SerialName("ts") val timestamp: Long,
    ) : Frame()

    @Serializable
    @SerialName("acc")
    data class ContactAccept(
        val profile: ProfileW,
        @SerialName("ek") val ephemeral: String,
        @SerialName("rek") val requestEphemeral: String,
        /** See [Renew.seen]. Only in answers to a [Renew]. */
        @SerialName("sn") val seen: Map<String, Long> = emptyMap(),
    ) : Frame()

    /**
     * Contacts whose session no longer opens each other's messages, for instance because one of them went back to
     * a backup, agree on a new one. The envelope proves who asks, and only an accepted contact may; the answer is a
     * [ContactAccept]. Since 1.2; older versions ignore it.
     */
    @Serializable
    @SerialName("rnw")
    data class Renew(
        @SerialName("ek") val ephemeral: String,
        @SerialName("ts") val timestamp: Long,
        /** The highest number that arrived from the other side: by group, and under "" for the two of us. */
        @SerialName("sn") val seen: Map<String, Long> = emptyMap(),
    ) : Frame()

    /** Session request that is authorized by a group admin's signed introduction instead of a password. */
    @Serializable
    @SerialName("gsi")
    data class GroupSessionInit(
        val profile: ProfileW,
        @SerialName("ek") val ephemeral: String,
        @SerialName("g") val groupId: String,
    ) : Frame()

    /** Signed group snapshot; self-authenticating, so it needs no session. */
    @Serializable
    @SerialName("gst")
    data class GroupState(@SerialName("g") val group: GroupW) : Frame()

    /** The sender leaves the group. The envelope signature proves who is leaving. */
    @Serializable
    @SerialName("glv")
    data class GroupLeave(@SerialName("g") val groupId: String) : Frame()

    /** Between a phone and a computer linked to it: a piece of a [LinkMsg]. Since 1.2; nobody else ever gets one. */
    @Serializable
    @SerialName("lnk")
    data class Link(@SerialName("d") val data: Bytes) : Frame()

    /** Call signalling. Mostly sent as events that relays don't keep. */
    @Serializable
    @SerialName("call")
    data class Call(@SerialName("s") val signal: CallSignal) : Frame()

    @Serializable
    @SerialName("dm")
    data class Ratchet(
        @SerialName("h") val header: RatchetHeader,
        @SerialName("c") val ciphertext: Bytes,
    ) : Frame()

    @Serializable
    @SerialName("gm")
    data class GroupMessage(
        @SerialName("g") val groupId: String,
        @SerialName("ch") val chainId: String,
        @SerialName("it") val iteration: Int,
        @SerialName("c") val ciphertext: Bytes,
        @SerialName("sg") val signature: Bytes,
    ) : Frame()

    /** Finding and handing over files between two phones, since 1.1. Relays don't keep these. */
    @Serializable
    @SerialName("peer")
    data class Peer(@SerialName("s") val signal: PeerSignal) : Frame()

    /**
     * A piece of a deflated [UpW] (member to server) or [ServerDown] (server to member).
     * The envelope around it proves who sent it.
     */
    @Serializable
    @SerialName("srv")
    data class ServerChunk(
        @SerialName("s") val server: String,
        @SerialName("x") val transfer: String,
        @SerialName("i") val index: Int,
        @SerialName("n") val total: Int,
        @SerialName("d") val data: Bytes,
    ) : Frame()
}

@Serializable
data class RatchetHeader(
    @SerialName("k") val dh: String,
    @SerialName("pn") val previousCount: Int,
    @SerialName("n") val number: Int,
)

/** What the frame is wrapped in: the sender's identity plus an Ed25519 signature. */
@Serializable
data class SignedFrame(
    @SerialName("f") val from: IdentityW,
    /** Recipient DH key, signed, so a frame can't be re-sealed to somebody else. */
    @SerialName("to") val to: String,
    @SerialName("ts") val timestamp: Long,
    @SerialName("b") val body: String,
    @SerialName("sg") val signature: Bytes,
)

/**
 * The plaintext inside a ratchet or group message. [seq] counts per sender per
 * conversation so receivers can detect gaps and ask for a resend.
 */
@Serializable
data class Content(
    @SerialName("id") val messageId: String,
    @SerialName("cv") val conversationId: String,
    @SerialName("sq") val seq: Long,
    @SerialName("ts") val sentAt: Long,
    @SerialName("b") val body: Body,
    /** Seconds until the message disappears after being read; 0 = never. */
    @SerialName("ex") val expiresIn: Long = 0,
)

/** What a version of Fetch understands, as its version code. It only rises when there is something new to understand. */
object Level {
    const val NOW = 13
    /** Comments, photos of the day. */
    const val MOMENTS = 13
}

/** A photo of the day [day], and the run it belongs to. */
@Serializable
data class MomentW(@SerialName("d") val day: Long, @SerialName("r") val run: StreakW)

/**
 * The film of a story and where it lies, in pixels of a picture 1080 wide. [over] lies on top of it: everything that was
 * put on the film, what is around it, and a hole for it to be seen through.
 */
@Serializable
data class FilmW(
    @SerialName("f") val film: Body.Media,
    @SerialName("o") val over: Body.Media,
    /** The middle of it, its size before it is turned, and by how many degrees it is. */
    val x: Float, val y: Float, @SerialName("w") val wide: Float, @SerialName("h") val tall: Float, @SerialName("r") val turn: Float = 0f,
    /** Its filter: four rows of five, what each colour becomes. */
    @SerialName("t") val tint: List<Float>? = null,
    /** There is something to hear. */
    @SerialName("s") val sound: Boolean = true,
) {
    /** Null if it can't be shown. */
    fun clean(): FilmW? {
        val ok = Body.Story.held(film, "video/", Body.Story.MAX_FILM) && Body.Story.held(over, "image/", Body.Story.MAX_PICTURE) && film.durationMs in 1L..Body.Story.MAX_FILM_MS + 1_000 &&
            listOf(x, y, wide, tall, turn).all { it.isFinite() } && wide in 1f..MOST && tall in 1f..MOST && x in -MOST..MOST && y in -MOST..MOST
        return if (ok) copy(turn = turn % 360, tint = tint?.takeIf { t -> t.size == 20 && t.all { it.isFinite() && it in -1_000f..1_000f } }) else null
    }

    private companion object { const val MOST = 20_000f }
}

/**
 * What moves on the picture of a story while its sound plays, in pixels of a picture 1080 wide. The picture already has
 * all of it, standing still: whoever doesn't know this loses nothing but the movement.
 */
@Serializable
data class SongW(
    @SerialName("k") val kind: String,
    /** The middle of it, its size before it is turned, and by how many degrees it is. */
    val x: Float = 0f, val y: Float = 0f, @SerialName("w") val wide: Float = 0f, @SerialName("h") val tall: Float = 0f, @SerialName("r") val turn: Float = 0f,
    @SerialName("c") val colour: Long = 0xFFFFFFFF,
    /** How loud each part of the sound is, 0 to 100. */
    @SerialName("v") val wave: Bytes? = null,
) {
    fun clean(): SongW {
        val ok = kind in MOVING && listOf(x, y, wide, tall, turn).all { it.isFinite() } && wide in 1f..MOST && tall in 1f..MOST && x in -MOST..MOST && y in -MOST..MOST && (kind != WAVE || wave != null && wave.size in 4..96)
        return if (ok) copy(turn = turn % 360, wave = wave?.takeIf { kind == WAVE }) else SongW(if (kind == HIDDEN) HIDDEN else STILL)
    }

    override fun equals(other: Any?) = other is SongW && other.kind == kind && other.x == x && other.y == y && other.wide == wide && other.tall == tall && other.turn == turn && other.colour == colour && other.wave.contentEquals(wave)
    override fun hashCode() = kind.hashCode() * 31 + x.hashCode()

    companion object {
        /** Only to be heard. */
        const val HIDDEN = "none"
        const val STILL = "still"
        /** A round part of the picture turns around its middle. */
        const val SPIN = "spin"
        /** A few bars that jump. */
        const val BEAT = "beat"
        /** Bars that light up one after another. */
        const val WAVE = "wave"
        private val MOVING = setOf(SPIN, BEAT, WAVE)
        private const val MOST = 6_000f
    }
}

/**
 * Somebody who is named in a comment: the letters from [from] up to [to] of it are an @ and their name. [who] is a mark
 * like that of a writer, see [NoteW.tag]: those who don't know them only see the name.
 */
@Serializable
data class TagW(@SerialName("w") val who: String, @SerialName("a") val from: Int, @SerialName("b") val to: Int) {
    companion object {
        const val MOST = 10
        /** Those of [tags] that fit [text], in order and none over another. */
        fun clean(text: String, tags: List<TagW>): List<TagW> {
            var end = 0
            return tags.take(4 * MOST).sortedBy { it.from }.filter { t ->
                val ok = t.who.length == 24 && t.from >= end && t.to <= text.length && t.to - t.from >= 2 && text[t.from] == '@'
                if (ok) end = t.to
                ok
            }.take(MOST)
        }
    }
}

/** A comment as others get it. [by] only tells those who know the writer who it is, see [tag]. */
@Serializable
data class NoteW(val id: String, val by: String, @SerialName("n") val name: String, val at: Long, @SerialName("x") val text: String, @SerialName("g") val tags: List<TagW> = emptyList()) {
    companion object {
        const val MAX = 300
        /** From one person, and altogether, under one story. */
        const val EACH = 30
        const val MOST = 200
        fun tag(story: String, who: String): String = sha256("fetch-note|$story|$who".toByteArray()).toHex().take(24)
    }
}

@Serializable
sealed class Body {
    @Serializable @SerialName("text")
    data class Text(
        val text: String,
        @SerialName("rp") val replyTo: String? = null,
        @SerialName("th") val threadRoot: String? = null,
        /** Post title, forum rooms only. */
        @SerialName("ti") val title: String? = null,
        @SerialName("fx") val fxw: FxW? = null,
        /** Written somewhere else first. */
        @SerialName("fw") val forwarded: Boolean = false,
    ) : Body()

    @Serializable @SerialName("media")
    data class Media(
        val mime: String,
        val size: Long,
        @SerialName("cap") val caption: String = "",
        /** Inline bytes for small items (voice notes, thumbnails). */
        @SerialName("in") val inline: Bytes? = null,
        val url: String? = null,
        val sha256: String? = null,
        val key: Bytes? = null,
        @SerialName("dur") val durationMs: Long? = null,
        @SerialName("w") val width: Int? = null,
        @SerialName("h") val height: Int? = null,
        @SerialName("wf") val waveform: List<Int>? = null,
        @SerialName("rp") val replyTo: String? = null,
        @SerialName("th") val threadRoot: String? = null,
        @SerialName("fx") val fxw: FxW? = null,
        @SerialName("fw") val forwarded: Boolean = false,
        /** [Pieces.root] of the bytes themselves, so others in the chat can pass them on once the media server forgot them. */
        @SerialName("rt") val root: String? = null,
        /** Photos sent at once share this and are shown as one. Versions up to 1.5.0 pass over it and show each of them. */
        @SerialName("pk") val pack: String? = null,
    ) : Body()

    @Serializable @SerialName("edit")
    data class Edit(val target: String, val text: String) : Body()

    @Serializable @SerialName("del")
    data class Delete(val target: String) : Body()

    @Serializable @SerialName("react")
    data class React(val target: String, val emoji: String, val remove: Boolean = false) : Body()

    @Serializable @SerialName("rcpt")
    data class Receipt(val ids: List<String>, val read: Boolean) : Body()

    @Serializable @SerialName("typing")
    data class Typing(val active: Boolean) : Body()

    @Serializable @SerialName("presence")
    data class Presence(val status: String, @SerialName("ls") val lastSeen: Long? = null) : Body()

    @Serializable @SerialName("resend")
    data class ResendRequest(val sender: String, val from: Long, val to: Long) : Body()

    @Serializable @SerialName("timer")
    data class DisappearingTimer(val seconds: Long) : Body()

    @Serializable @SerialName("shot")
    data object Screenshot : Body()

    @Serializable @SerialName("profile")
    data class ProfileUpdate(val profile: ProfileW) : Body()

    /** The heavy parts of a profile, each in a message of its own so none outgrows a relay's limit. No [data] removes it. */
    @Serializable @SerialName("part")
    data class ProfilePart(val kind: String, @SerialName("d") val data: Bytes? = null) : Body() {
        companion object {
            const val BANNER = "banner"
            const val MOTION = "motion"
            const val MAX = 20 * 1024
        }
    }

    /**
     * First message after accepting, so the accepting side's ratchet can start sending. Since 1.3.3 it also says what
     * its sender understands, and goes out once more after an update: whoever hears of something newer than they knew
     * sends again what an older version had to pass over.
     */
    @Serializable @SerialName("hello")
    data class Hello(
        /** The [Level] of the sender. Zero before 1.3.3. */
        val v: Int = 0,
        /** The level the sender believes the other side has. */
        @SerialName("k") val known: Int = 0,
    ) : Body()

    @Serializable @SerialName("skd")
    data class SenderKeyDistribution(
        @SerialName("g") val groupId: String,
        @SerialName("ch") val chainId: String,
        @SerialName("ck") val chainKey: Bytes,
        @SerialName("it") val iteration: Int,
        @SerialName("sp") val signPublic: Bytes,
    ) : Body()

    /** "I hold your group messages but not your key": asks a member to re-send their current sender key. */
    @Serializable @SerialName("skr")
    data class SenderKeyRequest(@SerialName("g") val groupId: String) : Body()

    @Serializable @SerialName("group")
    data class GroupState(val group: GroupW) : Body()

    @Serializable @SerialName("leave")
    data class GroupLeave(@SerialName("g") val groupId: String) : Body()

    // Since 1.1. Older versions drop kinds they don't know, so these are never numbered: a number would leave a hole.

    /**
     * The background everybody in a chat may share. The latest [at] wins; an empty [value] takes it away.
     * [look] came with 1.2.2 and always goes along since: without it the sender doesn't know looks, and the one there is stays.
     */
    @Serializable @SerialName("backdrop")
    data class Backdrop(val value: String, val at: Long, @SerialName("p") val picture: Media? = null, @SerialName("l") val look: ChatLook? = null) : Body()

    /** "I opened these and they burned." */
    @Serializable @SerialName("burned")
    data class Burned(val ids: List<String>) : Body()

    // Since 1.3.2.

    /** Something a friend shows until [until]. The same [id] again brings new addresses for the same story. */
    @Serializable @SerialName("story")
    data class Story(
        val id: String,
        val at: Long,
        @SerialName("u") val until: Long,
        @SerialName("ti") val title: String = "",
        @SerialName("ab") val about: String = "",
        @SerialName("p") val picture: Media,
        /** Shown until the picture is there. */
        @SerialName("s") val small: Bytes? = null,
        @SerialName("m") val sound: Media? = null,
        @SerialName("mn") val soundName: String = "",
        /** Since 1.3.3: its author passes on comments. */
        @SerialName("c") val notes: Boolean = false,
        /** Since 1.3.3: a photo of the day. Only sent to those who know what that is. */
        @SerialName("d") val moment: MomentW? = null,
        /** Since 1.5.0: how the sound shows on the picture. */
        @SerialName("sl") val song: SongW? = null,
        /** Since 1.5.0: where its author was. */
        @SerialName("z") val place: PlaceW? = null,
        /** Since 1.5.0: it moves. The picture shows how it begins, for everybody who doesn't know this. */
        @SerialName("f") val film: FilmW? = null,
    ) : Body() {
        /** What came from somebody else, cut to size. Null if it can't be a story, or is over at [now]. */
        fun clean(now: Long): Story? {
            if (!id.matches(ID) || until <= now || until > now + LONGEST || until - at !in 1..LONGEST) return null
            if (!held(picture, "image/", MAX_PICTURE)) return null
            if (moment != null && until - at > Streaks.DAY) return null
            return copy(
                at = minOf(at, now), title = title.trim().take(MAX_TITLE), about = about.trim().take(MAX_ABOUT), small = small?.takeIf { it.size <= MAX_SMALL },
                sound = sound?.takeIf { held(it, "audio/", MAX_SOUND) }, soundName = soundName.trim().take(MAX_TITLE), song = song?.clean(), place = place?.clean(),
                // A photo of the day is a photo.
                film = film?.takeIf { moment == null }?.clean(),
            )
        }

        companion object {
            const val MAX_TITLE = 60
            const val MAX_ABOUT = 400
            const val MAX_SMALL = 7 * 1024
            const val MAX_PICTURE = 8L * 1024 * 1024
            const val MAX_SOUND = 3L * 1024 * 1024
            const val MAX_FILM = 24L * 1024 * 1024
            /** How long a film may be, and what cutting at whole pictures may add. */
            const val MAX_FILM_MS = 60_000L
            const val LONGEST = 31 * 86_400_000L
            /** Of one person at a time. */
            const val MOST = 40
            /** It names files, so it may be nothing else. */
            private val ID = Regex("[0-9a-f]{32}")
            internal fun held(m: Media, kind: String, most: Long) = m.mime.startsWith(kind) && m.size in 1..most && (m.inline != null || m.url?.startsWith("http") == true && m.key != null)
        }
    }

    /** The author took these down. */
    @Serializable @SerialName("storygone")
    data class StoryGone(val ids: List<String>) : Body()

    @Serializable @SerialName("storyseen")
    data class StorySeen(val ids: List<String>) : Body()

    /** "The media server doesn't have the files of these any more." */
    @Serializable @SerialName("storyask")
    data class StoryAsk(val ids: List<String>) : Body()

    // Since 1.3.3. Comments go to the author of a story, who passes them on: the others don't know each other.

    /** A comment of the sender. Empty when they take it back. */
    @Serializable @SerialName("storynote")
    data class StoryNote(@SerialName("s") val story: String, val id: String, val at: Long, @SerialName("x") val text: String = "", @SerialName("g") val tags: List<TagW> = emptyList()) : Body()

    /** Comments under a story of the sender. */
    @Serializable @SerialName("storynotes")
    data class StoryNotes(@SerialName("s") val story: String, val notes: List<NoteW> = emptyList(), val gone: List<String> = emptyList()) : Body()

    @Serializable @SerialName("storylike")
    data class StoryLike(@SerialName("s") val story: String, val on: Boolean) : Body()

    /** The sender's days, when they changed without a new photo. */
    @Serializable @SerialName("streak")
    data class Streak(val run: StreakW) : Body()

    // Server rooms only:

    @Serializable @SerialName("poll")
    data class Poll(
        val question: String,
        val options: List<String>,
        val multi: Boolean = false,
        @SerialName("cl") val closesAt: Long = 0,
    ) : Body()

    /** Replaces the voter's earlier choice; empty takes the vote back. */
    @Serializable @SerialName("vote")
    data class Vote(val target: String, val options: List<Int>) : Body()

    @Serializable @SerialName("pin")
    data class Pin(val target: String, val pinned: Boolean) : Body()

    @Serializable @SerialName("sticker")
    data class Sticker(val name: String, @SerialName("th") val threadRoot: String? = null) : Body()

    /** A small picture shared by the whole server: custom emoji, sticker, icon, banner, member avatar. */
    @Serializable @SerialName("asset")
    data class Asset(val key: String, @SerialName("d") val data: Bytes? = null) : Body()

    /** A line written by the server itself, such as "Ada joined". */
    @Serializable @SerialName("notice")
    data class Notice(val text: String, val event: String? = null) : Body()
}

@Serializable
data class GroupMemberW(
    val identity: IdentityW,
    val name: String,
    val role: String,
    @SerialName("by") val introducedBy: String? = null,
)

/** Signed snapshot of a group's membership. Higher [epoch] wins; ties go to the lower signer key. */
@Serializable
data class GroupW(
    val id: String,
    val title: String,
    val avatar: Bytes? = null,
    val epoch: Long,
    val members: List<GroupMemberW>,
    @SerialName("sb") val signedBy: String,
    @SerialName("sg") val signature: Bytes? = null,
)
