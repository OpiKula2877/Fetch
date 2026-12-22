package com.fetch.core.crypto

import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter

class DecryptionException(message: String) : Exception(message)

/**
 * XChaCha20-Poly1305 (draft-irtf-cfrg-xchacha-03): HChaCha20 derives a subkey from the
 * first 16 nonce bytes, then IETF ChaCha20-Poly1305 runs with nonce = 0x00000000 ‖ nonce[16..24].
 * The 24-byte nonce is large enough to be chosen at random for every message.
 */
object XChaCha20Poly1305 {
    const val KEY_SIZE = 32
    const val NONCE_SIZE = 24
    const val TAG_SIZE = 16

    fun encrypt(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, aad: ByteArray = EMPTY): ByteArray {
        val cipher = cipher(true, key, nonce, aad)
        val out = ByteArray(cipher.getOutputSize(plaintext.size))
        val n = cipher.processBytes(plaintext, 0, plaintext.size, out, 0)
        cipher.doFinal(out, n)
        return out
    }

    fun decrypt(key: ByteArray, nonce: ByteArray, ciphertext: ByteArray, aad: ByteArray = EMPTY): ByteArray {
        if (ciphertext.size < TAG_SIZE) throw DecryptionException("Ciphertext too short")
        val cipher = cipher(false, key, nonce, aad)
        val out = ByteArray(cipher.getOutputSize(ciphertext.size))
        return try {
            val n = cipher.processBytes(ciphertext, 0, ciphertext.size, out, 0)
            cipher.doFinal(out, n)
            out
        } catch (e: org.bouncycastle.crypto.InvalidCipherTextException) {
            throw DecryptionException("Message authentication failed")
        }
    }

    /** Random nonce ‖ ciphertext. */
    fun seal(key: ByteArray, plaintext: ByteArray, aad: ByteArray = EMPTY): ByteArray {
        val nonce = Rand.bytes(NONCE_SIZE)
        return nonce + encrypt(key, nonce, plaintext, aad)
    }

    fun open(key: ByteArray, sealed: ByteArray, aad: ByteArray = EMPTY): ByteArray {
        if (sealed.size < NONCE_SIZE + TAG_SIZE) throw DecryptionException("Sealed box too short")
        return decrypt(key, sealed.copyOfRange(0, NONCE_SIZE), sealed.copyOfRange(NONCE_SIZE, sealed.size), aad)
    }

    private fun cipher(forEncryption: Boolean, key: ByteArray, nonce: ByteArray, aad: ByteArray): ChaCha20Poly1305 {
        require(key.size == KEY_SIZE) { "Key must be 32 bytes" }
        require(nonce.size == NONCE_SIZE) { "Nonce must be 24 bytes" }
        val subKey = hChaCha20(key, nonce.copyOfRange(0, 16))
        val ietfNonce = ByteArray(12)
        nonce.copyInto(ietfNonce, 4, 16, 24)
        val cipher = ChaCha20Poly1305()
        cipher.init(forEncryption, AEADParameters(KeyParameter(subKey), TAG_SIZE * 8, ietfNonce, aad))
        subKey.wipe()
        return cipher
    }

    fun hChaCha20(key: ByteArray, nonce16: ByteArray): ByteArray {
        val s = IntArray(16)
        s[0] = 0x61707865; s[1] = 0x3320646e; s[2] = 0x79622d32; s[3] = 0x6b206574
        for (i in 0 until 8) s[4 + i] = le32(key, i * 4)
        for (i in 0 until 4) s[12 + i] = le32(nonce16, i * 4)
        repeat(10) {
            qr(s, 0, 4, 8, 12); qr(s, 1, 5, 9, 13); qr(s, 2, 6, 10, 14); qr(s, 3, 7, 11, 15)
            qr(s, 0, 5, 10, 15); qr(s, 1, 6, 11, 12); qr(s, 2, 7, 8, 13); qr(s, 3, 4, 9, 14)
        }
        val out = ByteArray(32)
        intArrayOf(0, 1, 2, 3, 12, 13, 14, 15).forEachIndexed { i, idx -> putLe32(out, i * 4, s[idx]) }
        return out
    }

    private fun qr(s: IntArray, a: Int, b: Int, c: Int, d: Int) {
        s[a] += s[b]; s[d] = Integer.rotateLeft(s[d] xor s[a], 16)
        s[c] += s[d]; s[b] = Integer.rotateLeft(s[b] xor s[c], 12)
        s[a] += s[b]; s[d] = Integer.rotateLeft(s[d] xor s[a], 8)
        s[c] += s[d]; s[b] = Integer.rotateLeft(s[b] xor s[c], 7)
    }

    private fun le32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or
            ((b[o + 2].toInt() and 0xff) shl 16) or ((b[o + 3].toInt() and 0xff) shl 24)

    private fun putLe32(b: ByteArray, o: Int, v: Int) {
        b[o] = v.toByte(); b[o + 1] = (v ushr 8).toByte(); b[o + 2] = (v ushr 16).toByte(); b[o + 3] = (v ushr 24).toByte()
    }

    private val EMPTY = ByteArray(0)
}
