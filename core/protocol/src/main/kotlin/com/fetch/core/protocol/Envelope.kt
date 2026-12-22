package com.fetch.core.protocol

import com.fetch.core.crypto.DecryptionException
import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.Kdf
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.X25519
import com.fetch.core.crypto.XChaCha20Poly1305
import com.fetch.core.crypto.b64
import com.fetch.core.crypto.concat
import com.fetch.core.crypto.hexToBytes
import com.fetch.core.crypto.toHex
import com.fetch.core.crypto.unb64

/** Private keys of the local user. */
class LocalKeys(
    val signPrivate: ByteArray,
    val dhPrivate: ByteArray,
    val inboxPrivate: ByteArray,
    val identity: IdentityW,
)

class ProtocolException(message: String) : Exception(message)

data class OpenedFrame(val from: IdentityW, val timestamp: Long, val frame: Frame)

/**
 * Sealed-sender envelope. A fresh X25519 key per envelope encrypts a signed frame
 * to the recipient's static DH key. Relays see only the recipient's inbox tag and
 * random bytes; the sender is revealed only after decryption.
 */
object Envelope {
    private const val VERSION: Byte = 1

    fun seal(keys: LocalKeys, recipientDh: String, frame: Frame, now: Long): String {
        val body = WireJson.encodeToString(Frame.serializer(), frame)
        val toSign = signingInput(keys.identity, recipientDh, now, body)
        val signed = SignedFrame(keys.identity, recipientDh, now, body, Ed25519.sign(keys.signPrivate, toSign))
        val plaintext = WireJson.encodeToString(SignedFrame.serializer(), signed).toByteArray()

        val eph = X25519.generate()
        val rDh = recipientDh.hexToBytes()
        val key = envelopeKey(X25519.dh(eph.private, rDh), eph.public, rDh)
        val nonce = Rand.bytes(XChaCha20Poly1305.NONCE_SIZE)
        val ct = XChaCha20Poly1305.encrypt(key, nonce, pad(plaintext), byteArrayOf(VERSION))
        return concat(byteArrayOf(VERSION), eph.public, nonce, ct).b64()
    }

    fun open(keys: LocalKeys, content: String): OpenedFrame {
        val raw = runCatching { content.unb64() }.getOrElse { throw ProtocolException("Not base64") }
        if (raw.size < 1 + 32 + 24 + 16 || raw[0] != VERSION) throw ProtocolException("Unknown envelope version")
        val ephPub = raw.copyOfRange(1, 33)
        val nonce = raw.copyOfRange(33, 57)
        val myDh = keys.identity.dh.hexToBytes()
        val key = envelopeKey(X25519.dh(keys.dhPrivate, ephPub), ephPub, myDh)
        val plaintext = try {
            unpad(XChaCha20Poly1305.decrypt(key, nonce, raw.copyOfRange(57, raw.size), byteArrayOf(VERSION)))
        } catch (e: DecryptionException) {
            throw ProtocolException("Envelope not for us")
        }
        val signed = WireJson.decodeFromString(SignedFrame.serializer(), plaintext.decodeToString())
        if (signed.to != keys.identity.dh) throw ProtocolException("Frame was addressed to someone else")
        val ok = Ed25519.verify(
            signed.from.sign.hexToBytes(),
            signingInput(signed.from, signed.to, signed.timestamp, signed.body),
            signed.signature,
        )
        if (!ok) throw ProtocolException("Bad frame signature")
        return OpenedFrame(signed.from, signed.timestamp, WireJson.decodeFromString(Frame.serializer(), signed.body))
    }

    private fun signingInput(from: IdentityW, to: String, ts: Long, body: String) =
        "fetch-frame-v1|${from.sign}|${from.dh}|${from.inbox}|$to|$ts|$body".toByteArray()

    private fun envelopeKey(shared: ByteArray, ephPub: ByteArray, recipientDh: ByteArray) =
        Kdf.hkdf(shared, concat(ephPub, recipientDh), "fetch-envelope-v1", 32)

    /** Pads to the next bucket so ciphertext length leaks less about content length. */
    internal fun pad(data: ByteArray): ByteArray {
        val total = data.size + 4
        val bucket = when {
            total <= 256 -> 256
            total <= 1024 -> 1024
            total <= 4096 -> 4096
            else -> ((total + 4095) / 4096) * 4096
        }
        val out = ByteArray(bucket)
        out[0] = (data.size ushr 24).toByte(); out[1] = (data.size ushr 16).toByte()
        out[2] = (data.size ushr 8).toByte(); out[3] = data.size.toByte()
        data.copyInto(out, 4)
        return out
    }

    internal fun unpad(data: ByteArray): ByteArray {
        if (data.size < 4) throw ProtocolException("Bad padding")
        val len = ((data[0].toInt() and 0xff) shl 24) or ((data[1].toInt() and 0xff) shl 16) or
            ((data[2].toInt() and 0xff) shl 8) or (data[3].toInt() and 0xff)
        if (len < 0 || len > data.size - 4) throw ProtocolException("Bad padding")
        return data.copyOfRange(4, 4 + len)
    }
}

fun ByteArray.hex(): String = toHex()
