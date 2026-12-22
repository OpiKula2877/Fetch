package com.fetch.core.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * What phones tell each other to set up a call. Signals travel in the same sealed, signed envelopes as
 * messages, so the DTLS fingerprints inside [Sdp] are vouched for by the sender's identity and nobody on
 * the way can put themselves in the middle.
 *
 * Nothing that shows a network address ([Sdp], [Ice]) is sent before both sides are in the call: a call
 * that is ringing, declined or missed never tells the caller where the other phone is.
 *
 * A "tag" names one stay in a call. Leaving and coming back makes a new one, so late signals of the
 * previous stay can't disturb the current one.
 */
@Serializable
sealed class CallSignal {
    abstract val call: String

    /** Asks somebody to pick up. The only signal relays keep, so a phone that was offline shows a missed call. */
    @Serializable
    @SerialName("ring")
    data class Ring(
        @SerialName("i") override val call: String,
        @SerialName("g") val tag: String,
        /** Group id, or null for a call between two people. */
        @SerialName("c") val group: String? = null,
        @SerialName("v") val video: Boolean = false,
        @SerialName("at") val at: Long,
    ) : CallSignal()

    /** The other phone got the ring and is making noise. */
    @Serializable
    @SerialName("ringing")
    data class Ringing(@SerialName("i") override val call: String) : CallSignal()

    /** "I'm in this call." Answers a ring, tells a group that a call is on, and asks for a connection that's missing. */
    @Serializable
    @SerialName("here")
    data class Here(
        @SerialName("i") override val call: String,
        @SerialName("g") val tag: String,
        @SerialName("c") val group: String? = null,
        @SerialName("v") val video: Boolean = false,
        @SerialName("at") val at: Long,
    ) : CallSignal()

    @Serializable
    @SerialName("gone")
    data class Gone(
        @SerialName("i") override val call: String,
        @SerialName("g") val tag: String? = null,
        @SerialName("r") val reason: Reason = Reason.LEFT,
    ) : CallSignal()

    /** A session description, deflated. [to] is the tag of the stay it answers to. */
    @Serializable
    @SerialName("sdp")
    data class Sdp(
        @SerialName("i") override val call: String,
        @SerialName("g") val tag: String,
        @SerialName("to") val to: String? = null,
        @SerialName("o") val offer: Boolean,
        /** Counts connection attempts between two people; an answer carries the round of its offer. */
        @SerialName("n") val round: Int,
        @SerialName("d") val data: Bytes,
    ) : CallSignal()

    /** Several candidates at once: relays only take a handful of events per second. */
    @Serializable
    @SerialName("ice")
    data class Ice(
        @SerialName("i") override val call: String,
        @SerialName("g") val tag: String,
        @SerialName("n") val round: Int,
        @SerialName("l") val candidates: List<IceW>,
    ) : CallSignal()

    @Serializable
    enum class Reason { LEFT, DECLINED, BUSY, FULL }
}

@Serializable
data class IceW(
    @SerialName("m") val mid: String?,
    @SerialName("l") val line: Int,
    @SerialName("c") val sdp: String,
)

/** Session descriptions are long and repetitive; deflated they fit the envelope's 4 KB padding step. */
object SdpCodec {
    private const val MAX = 256 * 1024

    fun pack(sdp: String): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION)
        try {
            d.setInput(sdp.toByteArray())
            d.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!d.finished()) out.write(buf, 0, d.deflate(buf))
            return out.toByteArray()
        } finally {
            d.end()
        }
    }

    /** Refuses anything that isn't deflate or that blows up past [MAX]. */
    fun unpack(data: ByteArray): String {
        val i = Inflater()
        try {
            i.setInput(data)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!i.finished()) {
                val n = try { i.inflate(buf) } catch (e: java.util.zip.DataFormatException) { throw ProtocolException("Broken session description") }
                if (n == 0 && (i.needsInput() || i.needsDictionary())) throw ProtocolException("Broken session description")
                out.write(buf, 0, n)
                if (out.size() > MAX) throw ProtocolException("Session description too long")
            }
            return out.toByteArray().decodeToString()
        } finally {
            i.end()
        }
    }
}
