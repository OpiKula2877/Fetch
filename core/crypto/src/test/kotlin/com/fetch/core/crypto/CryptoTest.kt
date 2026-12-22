package com.fetch.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoTest {

    @Test
    fun hchacha20_matchesDraftVector() {
        val key = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f".hexToBytes()
        val nonce = "000000090000004a0000000031415927".hexToBytes()
        assertEquals(
            "82413b4227b27bfed30e42508a877d73a0f9e4d58a74a853c12ec41326d3ecdc",
            XChaCha20Poly1305.hChaCha20(key, nonce).toHex(),
        )
    }

    @Test
    fun xchacha20poly1305_matchesDraftVector() {
        val pt = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it."
            .toByteArray()
        val aad = "50515253c0c1c2c3c4c5c6c7".hexToBytes()
        val key = "808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f".hexToBytes()
        val nonce = "404142434445464748494a4b4c4d4e4f5051525354555657".hexToBytes()
        val expected = "bd6d179d3e83d43b9576579493c0e939572a1700252bfaccbed2902c21396cbb" +
            "731c7f1b0b4aa6440bf3a82f4eda7e39ae64c6708c54c216cb96b72e1213b452" +
            "2f8c9ba40db5d945b11b69b982c1bb9e3f3fac2bc369488f76b2383565d3fff9" +
            "21f9664c97637da9768812f615c68b13b52e" + "c0875924c1c7987947deafd8780acf49"
        val ct = XChaCha20Poly1305.encrypt(key, nonce, pt, aad)
        assertEquals(expected, ct.toHex())
        assertArrayEquals(pt, XChaCha20Poly1305.decrypt(key, nonce, ct, aad))
    }

    @Test
    fun xchacha_rejectsTamperedCiphertext() {
        val key = Rand.bytes(32)
        val sealed = XChaCha20Poly1305.seal(key, "hello".toByteArray())
        sealed[sealed.size - 1] = (sealed.last().toInt() xor 1).toByte()
        assertThrows(DecryptionException::class.java) { XChaCha20Poly1305.open(key, sealed) }
    }

    @Test
    fun x25519_bothSidesAgree() {
        val a = X25519.generate()
        val b = X25519.generate()
        assertArrayEquals(X25519.dh(a.private, b.public), X25519.dh(b.private, a.public))
    }

    @Test
    fun x25519_rfc7748Vector() {
        val alicePriv = "77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a".hexToBytes()
        val bobPub = "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f".hexToBytes()
        assertEquals(
            "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742",
            X25519.dh(alicePriv, bobPub).toHex(),
        )
    }

    @Test
    fun ed25519_signAndVerify() {
        val kp = Ed25519.generate()
        val sig = Ed25519.sign(kp.private, "msg".toByteArray())
        assertTrue(Ed25519.verify(kp.public, "msg".toByteArray(), sig))
        assertFalse(Ed25519.verify(kp.public, "msh".toByteArray(), sig))
    }

    @Test
    fun schnorr_bip340Vector0() {
        val sk = "0000000000000000000000000000000000000000000000000000000000000003".hexToBytes()
        val pk = Schnorr.publicKey(sk)
        assertEquals("f9308a019258c31049344f85f89d5229b531c845836f99b08601f113bce036f9", pk.toHex())
        val sig = Schnorr.sign(sk, ByteArray(32), ByteArray(32))
        assertEquals(
            "e907831f80848d1069a5371b402410364bdf1c5f8307b0084c55f1ce2dca8215" +
                "25f66a4a85ea8b71e482a74f382d2ce5ebeee8fdb2172f477df4900d310536c0",
            sig.toHex(),
        )
        assertTrue(Schnorr.verify(pk, ByteArray(32), sig))
    }

    @Test
    fun schnorr_bip340Vector1() {
        val sk = "b7e151628aed2a6abf7158809cf4f3c762e7160f38b4da56a784d9045190cfef".hexToBytes()
        val aux = "0000000000000000000000000000000000000000000000000000000000000001".hexToBytes()
        val msg = "243f6a8885a308d313198a2e03707344a4093822299f31d0082efa98ec4e6c89".hexToBytes()
        val pk = Schnorr.publicKey(sk)
        assertEquals("dff1d77f2a671c5f36183726db2341be58feae1da2deced843240f7b502ba659", pk.toHex())
        val sig = Schnorr.sign(sk, msg, aux)
        assertTrue(Schnorr.verify(pk, msg, sig))
        assertFalse(Schnorr.verify(pk, sha256(msg), sig))
    }

    @Test
    fun base32_roundTrip() {
        repeat(50) {
            val data = Rand.bytes(Rand.int(80))
            assertArrayEquals(data, Base32.decode(Base32.encode(data)))
        }
    }

    @Test
    fun argon2id_isDeterministicAndSaltSensitive() {
        val salt = ByteArray(16) { 1 }
        val a = Kdf.argon2id("pass".toByteArray(), salt, memoryKiB = 1024, iterations = 1)
        val b = Kdf.argon2id("pass".toByteArray(), salt, memoryKiB = 1024, iterations = 1)
        val c = Kdf.argon2id("pass".toByteArray(), ByteArray(16) { 2 }, memoryKiB = 1024, iterations = 1)
        assertArrayEquals(a, b)
        assertFalse(a.contentEquals(c))
    }
}
