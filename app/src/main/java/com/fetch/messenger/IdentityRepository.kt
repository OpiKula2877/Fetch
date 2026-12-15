package com.fetch.messenger

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair as NostrKeyPair

data class LocalIdentity(
    val publicCode: String,
    val username: String,
    val bio: String,
    val photoUri: String?
)

class IdentityRepository(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun loadOrCreateIdentity(): LocalIdentity {
        val savedPublicKey = preferences.getString(KEY_PUBLIC, null)
        val savedEncryptedPrivateKey = preferences.getString(KEY_PRIVATE_ENCRYPTED, null)

        val publicKeyBytes = when {
            savedPublicKey != null && savedEncryptedPrivateKey != null -> {
                val publicBytes = decode(savedPublicKey)
                val privateBytes = decryptPrivateKey(decode(savedEncryptedPrivateKey))
                KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(publicBytes))
                KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(privateBytes))
                publicBytes
            }
            savedPublicKey == null && savedEncryptedPrivateKey == null -> createAndStoreIdentity()
            else -> error("Saved identity data is incomplete. Your identity was not changed.")
        }

        return LocalIdentity(
            publicCode = makePublicCode(publicKeyBytes),
            username = preferences.getString(KEY_USERNAME, DEFAULT_USERNAME) ?: DEFAULT_USERNAME,
            bio = preferences.getString(KEY_BIO, "") ?: "",
            photoUri = preferences.getString(KEY_PHOTO_URI, null)
        )
    }

    fun saveProfile(username: String, bio: String, photoUri: String?) {
        check(username.isNotBlank()) { "Username cannot be empty." }
        check(
            preferences.edit()
                .putString(KEY_USERNAME, username)
                .putString(KEY_BIO, bio)
                .putString(KEY_PHOTO_URI, photoUri)
                .commit()
        ) { "Profile could not be saved." }
    }

    fun openProfileImage(uri: Uri): ImageBitmap? = runCatching {
        appContext.contentResolver.openInputStream(uri)?.use { stream ->
            val options = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeStream(stream, null, options)?.asImageBitmap()
        }
    }.getOrNull()

    fun loadOrCreateNostrKeyPair(): NostrKeyPair {
        val savedKey = preferences.getString(KEY_NOSTR_PRIVATE_ENCRYPTED, null)
        if (savedKey != null) {
            return NostrKeyPair(decryptPrivateKey(decode(savedKey)))
        }

        val keyPair = NostrKeyPair()
        val privateKey = requireNotNull(keyPair.privKey) { "Relay identity key could not be generated." }
        check(
            preferences.edit()
                .putString(KEY_NOSTR_PRIVATE_ENCRYPTED, encode(encryptPrivateKey(privateKey)))
                .commit()
        ) { "Relay identity could not be saved." }
        return keyPair
    }

    fun hasContactPassword(): Boolean =
        preferences.contains(KEY_CONTACT_SALT) && preferences.contains(KEY_CONTACT_VERIFIER_ENCRYPTED)

    fun setContactPassword(password: String): String {
        require(password.length >= 8) { "Use at least 8 characters for your contact password." }
        val salt = ByteArray(PASSWORD_SALT_BYTES).also(SecureRandom()::nextBytes)
        val verifier = derivePasswordVerifier(password, salt)
        val encodedSalt = encode(salt)
        check(
            preferences.edit()
                .putString(KEY_CONTACT_SALT, encodedSalt)
                .putString(KEY_CONTACT_VERIFIER_ENCRYPTED, encode(encryptPrivateKey(verifier)))
                .commit()
        ) { "Contact password could not be saved." }
        return encodedSalt
    }

    fun contactPasswordSalt(): String? = preferences.getString(KEY_CONTACT_SALT, null)

    fun identityPublicKeyBase64(): String =
        preferences.getString(KEY_PUBLIC, null) ?: error("Identity public key is missing.")

    fun encryptLocalData(data: ByteArray): ByteArray = encryptPrivateKey(data)

    fun decryptLocalData(data: ByteArray): ByteArray = decryptPrivateKey(data)

    fun publicCodeForIdentityKey(publicKeyBase64: String): String =
        makePublicCode(decode(publicKeyBase64)).replace(" ", "")

    fun signDirectoryBinding(code: String, nostrPublicKey: String, salt: String): String {
        val encryptedPrivateKey = preferences.getString(KEY_PRIVATE_ENCRYPTED, null)
            ?: error("Identity private key is missing.")
        val privateKey = KeyFactory.getInstance("EC").generatePrivate(
            PKCS8EncodedKeySpec(decryptPrivateKey(decode(encryptedPrivateKey)))
        )
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(privateKey)
        signature.update(directoryBindingPayload(code, nostrPublicKey, salt))
        return encode(signature.sign())
    }

    fun verifyDirectoryBinding(
        identityPublicKeyBase64: String,
        code: String,
        nostrPublicKey: String,
        salt: String,
        bindingSignature: String
    ): Boolean = runCatching {
        if (publicCodeForIdentityKey(identityPublicKeyBase64) != code) return false
        val publicKey = KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(decode(identityPublicKeyBase64))
        )
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(publicKey)
        verifier.update(directoryBindingPayload(code, nostrPublicKey, salt))
        verifier.verify(decode(bindingSignature))
    }.getOrDefault(false)

    fun verifyContactProof(
        salt: String,
        proof: String,
        requestId: String,
        senderCode: String,
        recipientCode: String
    ): Boolean = runCatching {
        if (salt != contactPasswordSalt()) return false
        val encryptedVerifier = preferences.getString(KEY_CONTACT_VERIFIER_ENCRYPTED, null) ?: return false
        val verifier = decryptPrivateKey(decode(encryptedVerifier))
        try {
            val suppliedProof = decode(proof)
            MessageDigest.isEqual(
                createPasswordProof(verifier, proofPayload(requestId, senderCode, recipientCode)),
                suppliedProof
            )
        } finally {
            verifier.fill(0)
        }
    }.getOrDefault(false)

    fun makeContactProof(
        password: String,
        salt: String,
        requestId: String,
        senderCode: String,
        recipientCode: String
    ): String {
        val verifier = derivePasswordVerifier(password, decode(salt))
        val proof = createPasswordProof(verifier, proofPayload(requestId, senderCode, recipientCode))
        verifier.fill(0)
        return encode(proof)
    }

    private fun createAndStoreIdentity(): ByteArray {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val keyPair = generator.generateKeyPair()
        val encryptedPrivateKey = encryptPrivateKey(keyPair.private.encoded)
        check(
            preferences.edit()
                .putString(KEY_PUBLIC, encode(keyPair.public.encoded))
                .putString(KEY_PRIVATE_ENCRYPTED, encode(encryptedPrivateKey))
                .putString(KEY_USERNAME, DEFAULT_USERNAME)
                .putString(KEY_BIO, "")
                .commit()
        ) { "Identity could not be saved." }
        return keyPair.public.encoded
    }

    private fun encryptPrivateKey(privateKey: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateStorageKey())
        return cipher.iv + cipher.doFinal(privateKey)
    }

    private fun decryptPrivateKey(encryptedPrivateKey: ByteArray): ByteArray {
        require(encryptedPrivateKey.size > GCM_IV_BYTES) { "Saved identity data is invalid." }
        val iv = encryptedPrivateKey.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = encryptedPrivateKey.copyOfRange(GCM_IV_BYTES, encryptedPrivateKey.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateStorageKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun getOrCreateStorageKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return it }

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        keyGenerator.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return keyGenerator.generateKey()
    }

    private fun makePublicCode(publicKey: ByteArray): String {
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(publicKey).copyOf(CODE_BYTES)
        val rawCode = encodeBase32(fingerprint)
        return rawCode.chunked(CODE_GROUP_SIZE).joinToString(" ")
    }

    private fun decode(value: String): ByteArray = Base64.decode(value, Base64.NO_WRAP)

    private fun encode(value: ByteArray): String = Base64.encodeToString(value, Base64.NO_WRAP)

    private fun derivePasswordVerifier(password: String, salt: ByteArray): ByteArray {
        val passwordSpec = PBEKeySpec(password.toCharArray(), salt, PASSWORD_KDF_ITERATIONS, PASSWORD_VERIFIER_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(passwordSpec).encoded
        } finally {
            passwordSpec.clearPassword()
        }
    }

    private fun createPasswordProof(verifier: ByteArray, payload: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(verifier, "HmacSHA256"))
        return mac.doFinal(payload)
    }

    private fun proofPayload(requestId: String, senderCode: String, recipientCode: String): ByteArray =
        "fetch-contact-v1|$requestId|$senderCode|$recipientCode".toByteArray(Charsets.UTF_8)

    private fun directoryBindingPayload(code: String, nostrPublicKey: String, salt: String): ByteArray =
        "fetch-nostr-binding-v1|$code|$nostrPublicKey|$salt".toByteArray(Charsets.UTF_8)

    private fun encodeBase32(value: ByteArray): String {
        val output = StringBuilder((value.size * 8 + 4) / 5)
        var buffer = 0
        var bitsInBuffer = 0
        for (byte in value) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xff)
            bitsInBuffer += 8
            while (bitsInBuffer >= 5) {
                bitsInBuffer -= 5
                output.append(BASE32_ALPHABET[(buffer shr bitsInBuffer) and 31])
            }
        }
        return output.toString()
    }

    private companion object {
        const val PREFERENCES_NAME = "fetch_identity"
        const val KEY_PUBLIC = "public_key"
        const val KEY_PRIVATE_ENCRYPTED = "private_key_encrypted"
        const val KEY_USERNAME = "username"
        const val KEY_BIO = "bio"
        const val KEY_PHOTO_URI = "photo_uri"
        const val KEY_NOSTR_PRIVATE_ENCRYPTED = "nostr_private_key_encrypted"
        const val KEY_CONTACT_SALT = "contact_password_salt"
        const val KEY_CONTACT_VERIFIER_ENCRYPTED = "contact_password_verifier_encrypted"
        const val DEFAULT_USERNAME = "New User"
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val KEYSTORE_ALIAS = "fetch.profile.encryption.key"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val CODE_BYTES = 15
        const val CODE_GROUP_SIZE = 4
        const val PASSWORD_SALT_BYTES = 16
        const val PASSWORD_KDF_ITERATIONS = 310_000
        const val PASSWORD_VERIFIER_BITS = 256
        const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    }
}
