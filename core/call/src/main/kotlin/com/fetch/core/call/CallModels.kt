package com.fetch.core.call

import com.fetch.core.protocol.IdentityW
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

class CallException(message: String) : Exception(message)

enum class CallKind { DIRECT, GROUP, ROOM }

enum class CallPhase { OUTGOING, INCOMING, CONNECTING, ACTIVE, ENDED }

enum class LinkState { RINGING, CONNECTING, CONNECTED, RECONNECTING }

/** [EndReason.ELSEWHERE]: another device of ours has it now. */
enum class EndReason { HUNG_UP, LEFT, DECLINED, BUSY, NO_ANSWER, MISSED, LOST, FULL, REMOVED, ELSEWHERE }

/** What somebody is sending. Told to the others over the call's own data channel. */
@Serializable
data class MediaFlags(
    @SerialName("m") val mic: Boolean = true,
    @SerialName("c") val camera: Boolean = false,
    @SerialName("s") val screen: Boolean = false,
    /** This phone has a second channel for short sounds. 1.0 doesn't. */
    @SerialName("b") val sounds: Boolean = false,
)

/** Somebody we may be in a call with. */
data class Party(
    val identity: IdentityW, val name: String, val avatar: ByteArray?, val maySpeak: Boolean = true,
    /** Who we are to them, when it isn't who we usually are. */
    val me: String? = null,
    /** Room we know them from. Our keys may differ there. */
    val room: String? = null,
) {
    val id: String get() = identity.sign
    override fun equals(other: Any?) = other is Party && other.identity == identity && other.name == name &&
        other.maySpeak == maySpeak && other.avatar.contentEquals(avatar)
    override fun hashCode() = identity.hashCode()
}

data class CallPerson(
    val id: String,
    val name: String,
    val avatar: ByteArray?,
    val link: LinkState,
    val media: MediaFlags,
    val maySpeak: Boolean,
    val speaking: Boolean,
    /** Phone to phone, through a TURN server, or not known yet. */
    val direct: Boolean?,
) {
    override fun equals(other: Any?) = other is CallPerson && other.id == id && other.name == name && other.link == link &&
        other.media == media && other.maySpeak == maySpeak && other.speaking == speaking && other.direct == direct &&
        other.avatar.contentEquals(avatar)
    override fun hashCode() = id.hashCode()
}

data class CallState(
    val call: String,
    val kind: CallKind,
    val conversationId: String,
    val title: String,
    val avatar: ByteArray?,
    val phase: CallPhase,
    val incoming: Boolean,
    /** Started as a video call. */
    val video: Boolean,
    val callerId: String,
    val startedAt: Long,
    val connectedAt: Long?,
    val people: List<CallPerson>,
    /** At least one phone said that it rings. */
    val reached: Boolean,
    val me: MediaFlags,
    val maySpeak: Boolean,
    val speaking: Boolean,
    val ended: EndReason?,
) {
    val live: Boolean get() = phase == CallPhase.CONNECTING || phase == CallPhase.ACTIVE
    val caller: CallPerson? get() = people.firstOrNull { it.id == callerId }
    override fun equals(other: Any?) = other is CallState && other.call == call && other.phase == phase && other.title == title &&
        other.incoming == incoming && other.connectedAt == connectedAt && other.people == people && other.reached == reached && other.me == me &&
        other.maySpeak == maySpeak && other.speaking == speaking && other.ended == ended && other.avatar.contentEquals(avatar)
    override fun hashCode() = call.hashCode()
}

/** A call or voice room somebody is in right now, whether or not we are. */
data class Ongoing(val call: String, val video: Boolean, val people: Map<String, Seat>) {
    data class Seat(val tag: String, val until: Long)
}

/** One finished call, for the history. */
data class CallRecord(
    val call: String,
    val kind: CallKind,
    val conversationId: String,
    val callerId: String,
    val callerName: String,
    val incoming: Boolean,
    val video: Boolean,
    val outcome: Outcome,
    val startedAt: Long,
    val durationMs: Long,
) {
    enum class Outcome { ANSWERED, MISSED, DECLINED, NO_ANSWER, BUSY, FAILED }
}
