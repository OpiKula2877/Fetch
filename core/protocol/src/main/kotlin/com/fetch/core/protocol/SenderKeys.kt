package com.fetch.core.protocol

import com.fetch.core.crypto.DecryptionException
import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.Kdf
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.concat
import com.fetch.core.crypto.hexToBytes
import com.fetch.core.crypto.toHex
import kotlinx.serialization.Serializable

/**
 * Sender-key chain for P2P groups. Each member owns one chain per group and hands
 * the current chain key to every other member over their pairwise ratchet. A
 * message is encrypted once and signed with the chain's Ed25519 key so other
 * members can't forge it even though they hold the chain key.
 */
@Serializable
data class SenderChain(
    val chainId: String,
    val chainKey: Bytes,
    val iteration: Int,
    val signPublic: Bytes,
    val signPrivate: Bytes? = null,
    /** iteration -> message key, for late or reordered messages. */
    val skipped: Map<Int, Bytes> = emptyMap(),
    /** The first message this can open. What came before waits for an earlier key. */
    val start: Int = 0,
) {
    override fun equals(other: Any?) = other is SenderChain && other.chainId == chainId && other.iteration == iteration
    override fun hashCode() = chainId.hashCode() * 31 + iteration
}

object SenderKeys {
    private const val MAX_SKIP = 2000

    fun newChain(): SenderChain {
        val sign = Ed25519.generate()
        return SenderChain(Rand.bytes(16).toHex(), Rand.bytes(32), 0, sign.public, sign.private)
    }

    fun distribution(groupId: String, chain: SenderChain) =
        Body.SenderKeyDistribution(groupId, chain.chainId, chain.chainKey, chain.iteration, chain.signPublic)

    fun fromDistribution(d: Body.SenderKeyDistribution) =
        SenderChain(d.chainId, d.chainKey, d.iteration, d.signPublic, start = d.iteration)

    /**
     * The same key can come twice, from different places in the chain and in any order: once with the group, and again
     * because somebody asked for it. Nothing that either of them opens may be lost.
     */
    fun take(held: SenderChain?, d: Body.SenderKeyDistribution): SenderChain {
        val fresh = fromDistribution(d)
        if (held == null || held.chainId != d.chainId || !held.signPublic.contentEquals(d.signPublic)) return fresh
        if (d.iteration >= held.iteration) return if (d.iteration - held.iteration > MAX_SKIP) fresh.copy(skipped = held.skipped) else held
        if (held.iteration - d.iteration > MAX_SKIP) return fresh
        var ck = d.chainKey
        val skipped = held.skipped.toMutableMap()
        for (i in d.iteration until held.iteration) {
            val (next, mk) = DoubleRatchet.kdfChain(ck)
            skipped[i] = mk
            ck = next
        }
        return held.copy(skipped = skipped, start = minOf(held.start, d.iteration))
    }

    fun encrypt(groupId: String, chain: SenderChain, plaintext: ByteArray): Pair<SenderChain, Frame.GroupMessage> {
        val signKey = chain.signPrivate ?: throw IllegalStateException("Not our chain")
        val (nextCk, mk) = DoubleRatchet.kdfChain(chain.chainKey)
        val ad = ad(groupId, chain.chainId, chain.iteration)
        val ct = DoubleRatchet.seal(mk, plaintext, ad)
        val sig = Ed25519.sign(signKey, concat(ad, ct))
        return chain.copy(chainKey = nextCk, iteration = chain.iteration + 1) to
            Frame.GroupMessage(groupId, chain.chainId, chain.iteration, ct, sig)
    }

    fun decrypt(chain: SenderChain, msg: Frame.GroupMessage): Pair<SenderChain, ByteArray> {
        val ad = ad(msg.groupId, msg.chainId, msg.iteration)
        if (!Ed25519.verify(chain.signPublic, concat(ad, msg.ciphertext), msg.signature)) {
            throw DecryptionException("Bad group message signature")
        }
        chain.skipped[msg.iteration]?.let { mk ->
            return chain.copy(skipped = chain.skipped - msg.iteration) to DoubleRatchet.open(mk, msg.ciphertext, ad)
        }
        if (msg.iteration < chain.iteration) throw DecryptionException("Duplicate or expired group message")
        if (msg.iteration - chain.iteration > MAX_SKIP) throw DecryptionException("Too far ahead")
        var ck = chain.chainKey
        val skipped = chain.skipped.toMutableMap()
        for (i in chain.iteration until msg.iteration) {
            val (next, mk) = DoubleRatchet.kdfChain(ck)
            skipped[i] = mk
            ck = next
        }
        val (next, mk) = DoubleRatchet.kdfChain(ck)
        val pt = DoubleRatchet.open(mk, msg.ciphertext, ad)
        while (skipped.size > MAX_SKIP) skipped.remove(skipped.keys.min())
        return chain.copy(chainKey = next, iteration = msg.iteration + 1, skipped = skipped) to pt
    }

    private fun ad(groupId: String, chainId: String, iteration: Int) =
        "fetch-group-v1|$groupId|$chainId|$iteration".toByteArray()
}

object GroupSigning {
    fun sign(group: GroupW, signPrivate: ByteArray): GroupW {
        val unsigned = group.copy(signature = null)
        return unsigned.copy(signature = Ed25519.sign(signPrivate, bytes(unsigned)))
    }

    fun verify(group: GroupW): Boolean {
        val sig = group.signature ?: return false
        return Ed25519.verify(group.signedBy.hexToBytes(), bytes(group.copy(signature = null)), sig)
    }

    /** True if [candidate] should replace [current] (higher epoch, tie → lower signer key). */
    fun supersedes(candidate: GroupW, current: GroupW?): Boolean = when {
        current == null -> true
        candidate.epoch != current.epoch -> candidate.epoch > current.epoch
        else -> candidate.signedBy < current.signedBy
    }

    /** Only owners and admins of the *current* group may publish a new state. */
    fun signerAllowed(candidate: GroupW, current: GroupW?): Boolean {
        if (current == null) {
            // First time we see this group: trust the signer if the snapshot itself makes them owner or admin.
            return candidate.members.any { it.identity.sign == candidate.signedBy && (it.role == "owner" || it.role == "admin") }
        }
        val role = current.members.firstOrNull { it.identity.sign == candidate.signedBy }?.role
        return role == "owner" || role == "admin"
    }

    private fun bytes(g: GroupW) = WireJson.encodeToString(GroupW.serializer(), g).toByteArray()
}
