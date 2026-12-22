package com.fetch.core.protocol

import com.fetch.core.crypto.Base32
import com.fetch.core.crypto.Kdf
import com.fetch.core.crypto.X25519
import com.fetch.core.crypto.concat
import com.fetch.core.crypto.ctEquals
import com.fetch.core.crypto.hexToBytes
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import java.util.zip.CRC32

/**
 * `fetch:` + base32(inbox ‖ dh ‖ sign ‖ crc32[0..2]). Shareable as text or QR.
 * A QR may append `#` + the one-time password.
 */
object ContactCode {
    private const val PREFIX = "fetch:"

    fun encode(id: IdentityW): String {
        val raw = concat(id.inbox.hexToBytes(), id.dh.hexToBytes(), id.sign.hexToBytes())
        return PREFIX + Base32.encode(raw + crc(raw))
    }

    /** Groups the code in blocks of 4 for display. */
    fun pretty(code: String): String = PREFIX + code.removePrefix(PREFIX).chunked(4).joinToString(" ")

    fun decode(text: String): IdentityW {
        val cleaned = text.trim().substringBefore('#').removePrefix(PREFIX).removePrefix(PREFIX.uppercase())
            .replace(" ", "").replace("-", "")
        val raw = runCatching { Base32.decode(cleaned) }.getOrElse { throw ProtocolException("That code isn't valid") }
        if (raw.size != 98) throw ProtocolException("That code is incomplete")
        val body = raw.copyOfRange(0, 96)
        if (!crc(body).ctEquals(raw.copyOfRange(96, 98))) throw ProtocolException("That code has a typo")
        return IdentityW(
            sign = body.copyOfRange(64, 96).toHex(),
            dh = body.copyOfRange(32, 64).toHex(),
            inbox = body.copyOfRange(0, 32).toHex(),
        )
    }

    /** Password embedded after `#` in a QR payload, if any. */
    fun passwordFrom(text: String): String? = text.substringAfter('#', "").ifBlank { null }

    private fun crc(b: ByteArray): ByteArray {
        val c = CRC32().apply { update(b) }.value
        return byteArrayOf((c ushr 8).toByte(), c.toByte())
    }
}

object SafetyCode {
    /**
     * 20 base32 characters derived from both identities, the same on both phones.
     * Displayed as `XXXX XXXX XXXX XXXX XXXX`.
     */
    fun compute(a: IdentityW, b: IdentityW): String {
        val pa = a.sign + a.dh
        val pb = b.sign + b.dh
        val (first, second) = if (pa < pb) pa to pb else pb to pa
        val digest = sha256("fetch-safety-v1".toByteArray(), first.hexToBytes(), second.hexToBytes())
        return Base32.encode(digest).take(20)
    }

    fun pretty(code: String) = code.chunked(4).joinToString(" ")
}

object ContactProof {
    /**
     * The requester proves knowledge of the recipient's contact password without revealing it:
     * HMAC(Argon2id(password, salt = recipient.sign), requester.sign ‖ ek ‖ ts).
     * Argon2id makes offline guessing from a captured request expensive.
     */
    fun create(password: String, recipient: IdentityW, requester: IdentityW, ephemeral: String, ts: Long): String {
        val k = passwordKey(password, recipient)
        return Kdf.hmacSha256(k, message(requester, ephemeral, ts)).toHex()
    }

    fun verify(passwordKey: ByteArray, requester: IdentityW, ephemeral: String, ts: Long, proof: String): Boolean {
        val expected = Kdf.hmacSha256(passwordKey, message(requester, ephemeral, ts))
        return runCatching { expected.ctEquals(proof.hexToBytes()) }.getOrDefault(false)
    }

    fun passwordKey(password: String, me: IdentityW): ByteArray =
        Kdf.argon2id(password.normalize().toByteArray(), sha256(me.sign.hexToBytes()).copyOf(16))

    /** Passwords are read aloud and retyped: case, spaces and dashes never matter. */
    private fun String.normalize() = lowercase().filter { it.isLetterOrDigit() }

    private fun message(requester: IdentityW, ek: String, ts: Long) =
        "fetch-contact-proof-v1|${requester.sign}|${requester.dh}|${requester.inbox}|$ek|$ts".toByteArray()
}

/**
 * X3DH-lite. Both sides contribute a static DH key (IK) and an ephemeral key (EK);
 * three DH outputs give initial forward secrecy and a fresh root on every re-add.
 */
object SessionSetup {
    /** Called by the side that accepted the request (it generated [myEphemeralPrivate] for the accept). */
    fun rootForAccepter(
        myIdentityPrivate: ByteArray,
        myEphemeralPrivate: ByteArray,
        theirIdentity: ByteArray,
        theirEphemeral: ByteArray,
    ): ByteArray = derive(
        X25519.dh(myIdentityPrivate, theirEphemeral),
        X25519.dh(myEphemeralPrivate, theirIdentity),
        X25519.dh(myEphemeralPrivate, theirEphemeral),
    )

    /** Called by the side that sent the request. */
    fun rootForRequester(
        myIdentityPrivate: ByteArray,
        myEphemeralPrivate: ByteArray,
        theirIdentity: ByteArray,
        theirEphemeral: ByteArray,
    ): ByteArray = derive(
        X25519.dh(myEphemeralPrivate, theirIdentity),
        X25519.dh(myIdentityPrivate, theirEphemeral),
        X25519.dh(myEphemeralPrivate, theirEphemeral),
    )

    private fun derive(a: ByteArray, b: ByteArray, c: ByteArray) =
        Kdf.hkdf(concat(a, b, c), ByteArray(32), "fetch-root-v1", 32)

    /** Associated data bound into every ratchet message: requester sign key ‖ accepter sign key. */
    fun associatedData(requester: IdentityW, accepter: IdentityW): ByteArray =
        concat(requester.sign.hexToBytes(), accepter.sign.hexToBytes())
}
