package com.fetch.core.protocol

import com.fetch.core.crypto.Base32
import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.Kdf
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.Schnorr
import com.fetch.core.crypto.X25519
import com.fetch.core.crypto.XChaCha20Poly1305
import com.fetch.core.crypto.b64
import com.fetch.core.crypto.concat
import com.fetch.core.crypto.ctEquals
import com.fetch.core.crypto.hexToBytes
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import com.fetch.core.crypto.unb64
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

object ServerCrypto {
    fun newInbox() = InboxKeysW(X25519.generate().private, Schnorr.generatePrivateKey())

    fun newServer() = ServerSecretsW(Ed25519.generate().private, newInbox())

    /** Fresh receiving keys; the last few stay readable for messages and invites already on their way. */
    fun rotateInbox(s: ServerSecretsW) = s.copy(current = newInbox(), previous = (listOf(s.current) + s.previous).take(3))

    fun identityOf(serverId: String, k: InboxKeysW) =
        IdentityW(serverId, X25519.publicFrom(k.dh).toHex(), Schnorr.publicKey(k.inbox).toHex())

    /** Keys for opening what members send to the server. [signPrivate] signs what we send back. */
    fun localKeys(from: IdentityW, signPrivate: ByteArray, k: InboxKeysW) = LocalKeys(signPrivate, k.dh, k.inbox, from)

    /**
     * Keys to go by on one server only. They follow from our signing key and the server's id, so a backup
     * brings them back, while nobody without that signing key can tell whose they are.
     */
    fun ownKeys(signPrivate: ByteArray, serverId: String): LocalKeys {
        fun part(what: String) = Kdf.hkdf(signPrivate, serverId.hexToBytes(), "fetch-server-self-v1|$what", 32)
        val sign = part("sign")
        val dh = part("dh")
        val inbox = part("inbox")
        return LocalKeys(sign, dh, inbox, IdentityW(Ed25519.publicFrom(sign).toHex(), X25519.publicFrom(dh).toHex(), Schnorr.publicKey(inbox).toHex()))
    }

    private fun certInput(serverId: String, backup: String) = "fetch-backup-v1|$serverId|$backup".toByteArray()

    fun certify(rootSign: ByteArray, serverId: String, backup: String): ByteArray = Ed25519.sign(rootSign, certInput(serverId, backup))

    /** May [from] speak for the server described by [s]? Only the root key and the certified backup may. */
    fun isHost(s: ServerStateW, from: String): Boolean = from == s.id ||
        (s.backup == from && certified(s.id, from, s.backupCert))

    fun certified(serverId: String, phone: String, cert: ByteArray?): Boolean =
        cert != null && runCatching { Ed25519.verify(serverId.hexToBytes(), certInput(serverId, phone), cert) }.getOrDefault(false)

    /**
     * The tag members subscribe to. It is a real secp256k1 public key derived from the epoch key,
     * so a relay can't tell a server broadcast from anybody's inbox, and it changes with every epoch.
     */
    fun topic(serverKey: ByteArray): String =
        Schnorr.publicKey(Kdf.hkdf(serverKey, null, "fetch-topic-v1", 32)).toHex()

    // Author signatures

    private fun entryInput(serverId: String, roomId: String, opId: String, body: String) =
        "fetch-entry-v1|$serverId|$roomId|$opId|$body".toByteArray()

    fun signEntry(signPrivate: ByteArray, serverId: String, roomId: String, opId: String, body: String): ByteArray =
        Ed25519.sign(signPrivate, entryInput(serverId, roomId, opId, body))

    fun verifyEntry(serverId: String, roomId: String, e: LogEntryW): Boolean =
        e.erased || e.signature?.let { Ed25519.verify(e.author.hexToBytes(), entryInput(serverId, roomId, e.opId, e.body), it) } == true

    // Casts

    private fun castInput(serverId: String, from: String, term: Long, at: Long, body: String) =
        "fetch-cast-v1|$serverId|$from|$term|$at|$body".toByteArray()

    /** Signs, compresses, splits and encrypts a cast. One string per relay event. */
    fun sealCast(serverId: String, serverKey: ByteArray, signPrivate: ByteArray, from: String, term: Long, at: Long, cast: ServerCast): List<String> {
        val body = WireJson.encodeToString(ServerCast.serializer(), cast)
        val frame = CastFrame(from, term, at, body, Ed25519.sign(signPrivate, castInput(serverId, from, term, at, body)))
        val key = Kdf.hkdf(serverKey, null, "fetch-cast-v1", 32)
        return Chunks.split(WireJson.encodeToString(CastFrame.serializer(), frame).toByteArray(), Chunks.CAST_SIZE).map { c ->
            XChaCha20Poly1305.seal(key, Envelope.pad(c.encode()), serverId.toByteArray()).b64()
        }
    }

    fun openCastChunk(serverId: String, serverKey: ByteArray, content: String): Chunk? = runCatching {
        val key = Kdf.hkdf(serverKey, null, "fetch-cast-v1", 32)
        Chunk.decode(Envelope.unpad(XChaCha20Poly1305.open(key, content.unb64(), serverId.toByteArray())))
    }.getOrNull()

    /** Checks the signature and returns the cast with its sender, or null. */
    fun openCast(serverId: String, whole: ByteArray): Pair<CastFrame, ServerCast>? = runCatching {
        val f = WireJson.decodeFromString(CastFrame.serializer(), whole.decodeToString())
        if (!Ed25519.verify(f.from.hexToBytes(), castInput(serverId, f.from, f.term, f.at, f.body), f.signature)) return null
        f to WireJson.decodeFromString(ServerCast.serializer(), f.body)
    }.getOrNull()

    // Private rooms

    fun sealForRoom(roomKey: ByteArray, roomId: String, plaintext: ByteArray): ByteArray =
        XChaCha20Poly1305.seal(roomKey, Envelope.pad(plaintext), "fetch-room-v1|$roomId".toByteArray())

    fun openForRoom(roomKey: ByteArray, roomId: String, data: ByteArray): ByteArray? =
        runCatching { Envelope.unpad(XChaCha20Poly1305.open(roomKey, data, "fetch-room-v1|$roomId".toByteArray())) }.getOrNull()

    fun newKey(): ByteArray = Rand.bytes(32)
}

/** A piece of a larger payload. */
class Chunk(val transfer: String, val index: Int, val total: Int, val data: ByteArray) {
    fun encode(): ByteArray = concat(transfer.hexToBytes(), byteArrayOf((index shr 8).toByte(), index.toByte(), (total shr 8).toByte(), total.toByte()), data)

    companion object {
        fun decode(b: ByteArray): Chunk {
            if (b.size < 12) throw ProtocolException("Short chunk")
            fun u16(i: Int) = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)
            return Chunk(b.copyOfRange(0, 8).toHex(), u16(8), u16(10), b.copyOfRange(12, b.size))
        }
    }
}

/** Deflate, then split: relays commonly refuse events above 64 KB. */
object Chunks {
    /** Fits a cast (one base64 layer) into 64 KB. */
    const val CAST_SIZE = 40_000
    /** Fits an envelope (two base64 layers) into 64 KB. */
    const val DIRECT_SIZE = 30_000
    private const val MAX_PLAIN = 16 * 1024 * 1024

    fun split(payload: ByteArray, size: Int): List<Chunk> {
        val packed = deflate(payload)
        val transfer = Rand.bytes(8).toHex()
        val total = maxOf(1, (packed.size + size - 1) / size)
        return List(total) { i -> Chunk(transfer, i, total, packed.copyOfRange(i * size, minOf(packed.size, (i + 1) * size))) }
    }

    fun deflate(data: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION, true)
        try {
            d.setInput(data); d.finish()
            val out = ByteArrayOutputStream(data.size / 2 + 64)
            val buf = ByteArray(8192)
            while (!d.finished()) out.write(buf, 0, d.deflate(buf))
            return out.toByteArray()
        } finally { d.end() }
    }

    fun inflate(data: ByteArray): ByteArray {
        val i = Inflater(true)
        try {
            i.setInput(data)
            val out = ByteArrayOutputStream(data.size * 3)
            val buf = ByteArray(8192)
            while (!i.finished()) {
                val n = i.inflate(buf)
                if (n == 0 && (i.needsInput() || i.needsDictionary())) throw ProtocolException("Truncated payload")
                out.write(buf, 0, n)
                if (out.size() > MAX_PLAIN) throw ProtocolException("Payload too large")
            }
            return out.toByteArray()
        } finally { i.end() }
    }
}

/** Collects chunks until a payload is whole. Bounded, so junk can't fill memory. */
class Reassembler(private val maxTransfers: Int = 64) {
    private val parts = object : LinkedHashMap<String, Array<ByteArray?>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Array<ByteArray?>>?) = size > maxTransfers
    }

    /** Returns the inflated payload once every piece has arrived. */
    @Synchronized
    fun add(source: String, c: Chunk): ByteArray? {
        if (c.total !in 1..MAX_CHUNKS || c.index !in 0 until c.total) return null
        if (c.total == 1) return runCatching { Chunks.inflate(c.data) }.getOrNull()
        val key = "$source:${c.transfer}:${c.total}"
        val slots = parts.getOrPut(key) { arrayOfNulls(c.total) }
        slots[c.index] = c.data
        if (slots.any { it == null }) return null
        parts.remove(key)
        return runCatching { Chunks.inflate(concat(*slots.requireNoNulls())) }.getOrNull()
    }

    private companion object { const val MAX_CHUNKS = 256 }
}

/** `fetchserver:` + base32(inbox ‖ dh ‖ sign ‖ token(10) ‖ check(2)). */
object InviteCode {
    const val PREFIX = "fetchserver:"
    private const val TOKEN = 10

    data class Decoded(val server: IdentityW, val token: ByteArray)

    fun newToken(): ByteArray = Rand.bytes(TOKEN)

    fun hash(token: ByteArray): String = sha256("fetch-invite-v1".toByteArray(), token).toHex()

    fun encode(server: IdentityW, token: ByteArray): String {
        val raw = concat(server.inbox.hexToBytes(), server.dh.hexToBytes(), server.sign.hexToBytes(), token)
        return PREFIX + Base32.encode(raw + sha256(raw).copyOfRange(0, 2))
    }

    fun decode(text: String): Decoded {
        val clean = text.trim().let { if (it.startsWith(PREFIX, ignoreCase = true)) it.drop(PREFIX.length) else it }
        if (clean.startsWith("fetch:", ignoreCase = true)) throw ProtocolException("That's a contact code, not a server invite")
        val raw = runCatching { Base32.decode(clean) }.getOrElse { throw ProtocolException("That code isn't valid") }
        if (raw.size != 96 + TOKEN + 2) throw ProtocolException("That code is incomplete")
        val body = raw.copyOfRange(0, raw.size - 2)
        if (!sha256(body).copyOfRange(0, 2).ctEquals(raw.copyOfRange(raw.size - 2, raw.size))) throw ProtocolException("That code has a typo")
        return Decoded(
            IdentityW(sign = body.copyOfRange(64, 96).toHex(), dh = body.copyOfRange(32, 64).toHex(), inbox = body.copyOfRange(0, 32).toHex()),
            body.copyOfRange(96, 96 + TOKEN),
        )
    }
}

/**
 * Integrity of a room's log. Entries hash into buckets of 256 and buckets into a root, so a
 * member proves a whole history with one hash and, if it differs, re-downloads only the bad bucket.
 */
object LogHash {
    const val BUCKET = 256

    fun entry(e: LogEntryW): String =
        sha256("${e.seq}|${e.opId}|${e.author}|${e.at}|${e.target.orEmpty()}|${e.kills}|${e.body}".toByteArray()).toHex()

    fun bucketOf(seq: Long): Int = ((seq - 1) / BUCKET).toInt()
    fun range(bucket: Int): LongRange = (bucket.toLong() * BUCKET + 1)..((bucket + 1L) * BUCKET)

    /** [hashes] are entry hashes for seq 1..n, in order and without gaps. */
    fun buckets(hashes: List<String>): List<String> =
        hashes.chunked(BUCKET).map { b -> sha256(b.joinToString("").toByteArray()).toHex() }

    fun root(hashes: List<String>): String = sha256(buckets(hashes).joinToString("").toByteArray()).toHex()

    /** Inclusive gaps in the sorted list of [present] numbers, up to [head]. */
    fun missing(present: List<Long>, head: Long): List<LongRange> {
        val out = mutableListOf<LongRange>()
        var expected = 1L
        for (s in present) {
            if (s > head) break
            if (s > expected) out += expected until s
            if (s >= expected) expected = s + 1
        }
        if (expected <= head) out += expected..head
        return out
    }
}
