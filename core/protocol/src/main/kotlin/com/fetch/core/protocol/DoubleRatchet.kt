package com.fetch.core.protocol

import com.fetch.core.crypto.DecryptionException
import com.fetch.core.crypto.Kdf
import com.fetch.core.crypto.X25519
import com.fetch.core.crypto.XChaCha20Poly1305
import com.fetch.core.crypto.concat
import com.fetch.core.crypto.hexToBytes
import com.fetch.core.crypto.toHex
import kotlinx.serialization.Serializable

/**
 * Double Ratchet (Signal spec, rev. 1) with X25519, HKDF-SHA256 root KDF,
 * HMAC-SHA256 chain KDF and XChaCha20-Poly1305. State is immutable: every
 * operation returns a new state, so a failed decrypt leaves the stored state untouched.
 */
@Serializable
data class RatchetState(
    val dhsPrivate: Bytes,
    val dhsPublic: Bytes,
    val dhr: Bytes? = null,
    val rootKey: Bytes,
    val sendChain: Bytes? = null,
    val recvChain: Bytes? = null,
    val ns: Int = 0,
    val nr: Int = 0,
    val pn: Int = 0,
    /** "dhHex:n" -> message key. */
    val skipped: Map<String, Bytes> = emptyMap(),
    val ad: Bytes,
) {
    val canSend: Boolean get() = sendChain != null

    override fun equals(other: Any?) = other is RatchetState && other.rootKey.contentEquals(rootKey) &&
        other.ns == ns && other.nr == nr && other.dhsPublic.contentEquals(dhsPublic)
    override fun hashCode() = rootKey.contentHashCode()
}

class RatchetMessage(val header: RatchetHeader, val ciphertext: ByteArray)

object DoubleRatchet {
    const val MAX_SKIP = 1000
    private const val MAX_STORED_SKIPPED = 2000

    /** The side that knows the peer's ratchet key and sends first (the requester). */
    fun initSender(sharedKey: ByteArray, peerRatchetPublic: ByteArray, ad: ByteArray): RatchetState {
        val dhs = X25519.generate()
        val (rk, cks) = kdfRoot(sharedKey, X25519.dh(dhs.private, peerRatchetPublic))
        return RatchetState(dhs.private, dhs.public, peerRatchetPublic, rk, cks, null, ad = ad)
    }

    /** The side whose key pair the peer used (the accepter, with its ephemeral key). */
    fun initReceiver(sharedKey: ByteArray, myRatchetPrivate: ByteArray, myRatchetPublic: ByteArray, ad: ByteArray): RatchetState =
        RatchetState(myRatchetPrivate, myRatchetPublic, null, sharedKey, null, null, ad = ad)

    fun encrypt(state: RatchetState, plaintext: ByteArray): Pair<RatchetState, RatchetMessage> {
        val ck = state.sendChain ?: throw IllegalStateException("Session can't send until the peer's first message arrives")
        val (nextCk, mk) = kdfChain(ck)
        val header = RatchetHeader(state.dhsPublic.toHex(), state.pn, state.ns)
        val ct = seal(mk, plaintext, headerAd(state.ad, header))
        return state.copy(sendChain = nextCk, ns = state.ns + 1) to RatchetMessage(header, ct)
    }

    fun decrypt(state: RatchetState, msg: RatchetMessage): Pair<RatchetState, ByteArray> {
        val h = msg.header
        val skippedKey = "${h.dh}:${h.number}"
        state.skipped[skippedKey]?.let { mk ->
            val pt = open(mk, msg.ciphertext, headerAd(state.ad, h))
            return state.copy(skipped = state.skipped - skippedKey) to pt
        }
        var s = state
        val headerDh = h.dh.hexToBytes()
        if (s.dhr == null || !headerDh.contentEquals(s.dhr)) {
            s = skip(s, h.previousCount)
            s = dhRatchet(s, headerDh)
        }
        s = skip(s, h.number)
        val (nextCk, mk) = kdfChain(s.recvChain!!)
        val pt = open(mk, msg.ciphertext, headerAd(s.ad, h))
        return s.copy(recvChain = nextCk, nr = s.nr + 1) to pt
    }

    private fun skip(state: RatchetState, until: Int): RatchetState {
        val ck0 = state.recvChain ?: return state
        if (until - state.nr > MAX_SKIP) throw DecryptionException("Too many skipped messages")
        var ck = ck0
        var nr = state.nr
        val skipped = state.skipped.toMutableMap()
        val dhHex = state.dhr!!.toHex()
        while (nr < until) {
            val (next, mk) = kdfChain(ck)
            skipped["$dhHex:$nr"] = mk
            ck = next
            nr++
        }
        while (skipped.size > MAX_STORED_SKIPPED) skipped.remove(skipped.keys.first())
        return state.copy(recvChain = ck, nr = nr, skipped = skipped)
    }

    private fun dhRatchet(state: RatchetState, headerDh: ByteArray): RatchetState {
        val (rk1, ckr) = kdfRoot(state.rootKey, X25519.dh(state.dhsPrivate, headerDh))
        val newDhs = X25519.generate()
        val (rk2, cks) = kdfRoot(rk1, X25519.dh(newDhs.private, headerDh))
        return state.copy(
            pn = state.ns, ns = 0, nr = 0, dhr = headerDh,
            rootKey = rk2, recvChain = ckr, sendChain = cks,
            dhsPrivate = newDhs.private, dhsPublic = newDhs.public,
        )
    }

    internal fun kdfRoot(rk: ByteArray, dhOut: ByteArray): Pair<ByteArray, ByteArray> {
        val out = Kdf.hkdf(dhOut, rk, "fetch-ratchet-v1", 64)
        return out.copyOfRange(0, 32) to out.copyOfRange(32, 64)
    }

    internal fun kdfChain(ck: ByteArray): Pair<ByteArray, ByteArray> =
        Kdf.hmacSha256(ck, byteArrayOf(0x02)) to Kdf.hmacSha256(ck, byteArrayOf(0x01))

    private fun headerAd(ad: ByteArray, h: RatchetHeader) =
        concat(ad, "${h.dh}|${h.previousCount}|${h.number}".toByteArray())

    internal fun seal(mk: ByteArray, pt: ByteArray, ad: ByteArray): ByteArray {
        val keys = Kdf.hkdf(mk, ByteArray(32), "fetch-msg-v1", 56)
        return XChaCha20Poly1305.encrypt(keys.copyOfRange(0, 32), keys.copyOfRange(32, 56), pt, ad)
    }

    internal fun open(mk: ByteArray, ct: ByteArray, ad: ByteArray): ByteArray {
        val keys = Kdf.hkdf(mk, ByteArray(32), "fetch-msg-v1", 56)
        return XChaCha20Poly1305.decrypt(keys.copyOfRange(0, 32), keys.copyOfRange(32, 56), ct, ad)
    }
}
