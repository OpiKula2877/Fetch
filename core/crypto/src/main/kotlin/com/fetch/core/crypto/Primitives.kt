package com.fetch.core.crypto

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

/** A raw keypair. [private] must be wiped by the owner when no longer needed. */
class KeyPair(val private: ByteArray, val public: ByteArray)

object X25519 {
    fun generate(): KeyPair {
        val priv = X25519PrivateKeyParameters(Rand.secureRandom)
        return KeyPair(priv.encoded, priv.generatePublicKey().encoded)
    }

    fun publicFrom(private: ByteArray): ByteArray =
        X25519PrivateKeyParameters(private, 0).generatePublicKey().encoded

    /** Diffie-Hellman. Throws if the peer key is a low-order point (all-zero shared secret). */
    fun dh(private: ByteArray, peerPublic: ByteArray): ByteArray {
        require(peerPublic.size == 32) { "X25519 public key must be 32 bytes" }
        val agreement = X25519Agreement()
        agreement.init(X25519PrivateKeyParameters(private, 0))
        val out = ByteArray(agreement.agreementSize)
        agreement.calculateAgreement(X25519PublicKeyParameters(peerPublic, 0), out, 0)
        return out
    }
}

object Ed25519 {
    fun generate(): KeyPair {
        val priv = Ed25519PrivateKeyParameters(Rand.secureRandom)
        return KeyPair(priv.encoded, priv.generatePublicKey().encoded)
    }

    fun publicFrom(private: ByteArray): ByteArray =
        Ed25519PrivateKeyParameters(private, 0).generatePublicKey().encoded

    fun sign(private: ByteArray, message: ByteArray): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(private, 0))
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    fun verify(public: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (public.size != 32 || signature.size != 64) return false
        return runCatching {
            val verifier = Ed25519Signer()
            verifier.init(false, Ed25519PublicKeyParameters(public, 0))
            verifier.update(message, 0, message.size)
            verifier.verifySignature(signature)
        }.getOrDefault(false)
    }
}

object Kdf {
    fun hkdf(ikm: ByteArray, salt: ByteArray?, info: String, length: Int): ByteArray {
        val gen = HKDFBytesGenerator(SHA256Digest())
        gen.init(HKDFParameters(ikm, salt, info.toByteArray()))
        return ByteArray(length).also { gen.generateBytes(it, 0, length) }
    }

    fun hmacSha256(key: ByteArray, vararg data: ByteArray): ByteArray {
        val mac = HMac(SHA256Digest())
        mac.init(KeyParameter(key))
        data.forEach { mac.update(it, 0, it.size) }
        return ByteArray(mac.macSize).also { mac.doFinal(it, 0) }
    }

    /**
     * Argon2id password hashing. Defaults are tuned for phones: ~32 MiB, 3 passes.
     * Used for the contact password proof, the app-lock PIN and backup encryption.
     */
    fun argon2id(
        password: ByteArray,
        salt: ByteArray,
        length: Int = 32,
        memoryKiB: Int = 32 * 1024,
        iterations: Int = 3,
    ): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt)
            .withMemoryAsKB(memoryKiB)
            .withIterations(iterations)
            .withParallelism(1)
            .build()
        val gen = Argon2BytesGenerator()
        gen.init(params)
        return ByteArray(length).also { gen.generateBytes(password, it) }
    }
}
