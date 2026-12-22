package com.fetch.core.crypto

import org.bouncycastle.crypto.ec.CustomNamedCurves
import org.bouncycastle.math.ec.ECPoint
import java.math.BigInteger

/**
 * BIP-340 Schnorr signatures over secp256k1. Used only for the outer Nostr event
 * (relay layer); content security comes from the X25519/Ed25519 layer.
 */
object Schnorr {
    private val curve = CustomNamedCurves.getByName("secp256k1")
    private val G: ECPoint = curve.g
    private val n: BigInteger = curve.n
    private val p: BigInteger = curve.curve.field.characteristic

    fun generatePrivateKey(): ByteArray {
        while (true) {
            val k = Rand.bytes(32)
            val d = BigInteger(1, k)
            if (d.signum() > 0 && d < n) return k
        }
    }

    /** 32-byte x-only public key. */
    fun publicKey(secret: ByteArray): ByteArray {
        val d = BigInteger(1, secret)
        require(d.signum() > 0 && d < n) { "Invalid secret key" }
        return bytes32(G.multiply(d).normalize().affineXCoord.toBigInteger())
    }

    fun sign(secret: ByteArray, message: ByteArray, auxRand: ByteArray = Rand.bytes(32)): ByteArray {
        require(message.size == 32) { "Message must be a 32-byte hash" }
        val d0 = BigInteger(1, secret)
        require(d0.signum() > 0 && d0 < n) { "Invalid secret key" }
        val P = G.multiply(d0).normalize()
        val d = if (P.affineYCoord.toBigInteger().testBit(0)) n.subtract(d0) else d0
        val px = bytes32(P.affineXCoord.toBigInteger())
        val t = bytes32(d).xor(taggedHash("BIP0340/aux", auxRand))
        val k0 = BigInteger(1, taggedHash("BIP0340/nonce", t, px, message)).mod(n)
        require(k0.signum() != 0) { "Nonce derivation failed" }
        val R = G.multiply(k0).normalize()
        val k = if (R.affineYCoord.toBigInteger().testBit(0)) n.subtract(k0) else k0
        val rx = bytes32(R.affineXCoord.toBigInteger())
        val e = BigInteger(1, taggedHash("BIP0340/challenge", rx, px, message)).mod(n)
        val s = k.add(e.multiply(d)).mod(n)
        return rx + bytes32(s)
    }

    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || message.size != 32 || signature.size != 64) return false
        return runCatching {
            val P = liftX(BigInteger(1, publicKey)) ?: return false
            val r = BigInteger(1, signature.copyOfRange(0, 32))
            val s = BigInteger(1, signature.copyOfRange(32, 64))
            if (r >= p || s >= n) return false
            val e = BigInteger(1, taggedHash("BIP0340/challenge", signature.copyOfRange(0, 32), publicKey, message)).mod(n)
            val R = G.multiply(s).add(P.multiply(n.subtract(e))).normalize()
            !R.isInfinity && !R.affineYCoord.toBigInteger().testBit(0) && R.affineXCoord.toBigInteger() == r
        }.getOrDefault(false)
    }

    private fun liftX(x: BigInteger): ECPoint? {
        if (x >= p) return null
        val c = x.modPow(BigInteger.valueOf(3), p).add(BigInteger.valueOf(7)).mod(p)
        val y = c.modPow(p.add(BigInteger.ONE).divide(BigInteger.valueOf(4)), p)
        if (y.modPow(BigInteger.TWO, p) != c) return null
        val yy = if (y.testBit(0)) p.subtract(y) else y
        return curve.curve.createPoint(x, yy)
    }

    fun taggedHash(tag: String, vararg data: ByteArray): ByteArray {
        val t = sha256(tag.toByteArray())
        return sha256(t, t, *data)
    }

    private fun bytes32(v: BigInteger): ByteArray {
        val raw = v.toByteArray()
        return when {
            raw.size == 32 -> raw
            raw.size > 32 -> raw.copyOfRange(raw.size - 32, raw.size)
            else -> ByteArray(32 - raw.size) + raw
        }
    }

    private fun ByteArray.xor(o: ByteArray) = ByteArray(size) { (this[it].toInt() xor o[it].toInt()).toByte() }
}
