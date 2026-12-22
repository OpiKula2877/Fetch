package com.fetch.core.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.b64
import com.fetch.core.crypto.unb64
import com.fetch.core.database.DatabaseKeyProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Small encrypted key/value store. Values are AES-256-GCM encrypted with a key that never
 * leaves Android Keystore, so a copied app-data folder is useless on another device.
 */
@Singleton
class KeyVault @Inject constructor(@ApplicationContext context: Context) : DatabaseKeyProvider {
    private val prefs = context.getSharedPreferences("fetch_vault", Context.MODE_PRIVATE)

    @Synchronized
    fun put(name: String, value: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, masterKey())
        val ct = cipher.doFinal(value)
        check(prefs.edit().putString(name, (cipher.iv + ct).b64()).commit()) { "Couldn't save $name" }
    }

    @Synchronized
    fun get(name: String): ByteArray? {
        val raw = prefs.getString(name, null)?.unb64() ?: return null
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(128, raw, 0, 12))
        return cipher.doFinal(raw, 12, raw.size - 12)
    }

    fun putString(name: String, value: String) = put(name, value.toByteArray())
    fun getString(name: String): String? = get(name)?.decodeToString()

    fun contains(name: String) = prefs.contains(name)

    fun remove(name: String) {
        prefs.edit().remove(name).commit()
    }

    /** Every stored entry, still encrypted by Keystore, decrypted for a backup. */
    fun exportAll(): Map<String, ByteArray> = prefs.all.keys.mapNotNull { k -> get(k)?.let { k to it } }.toMap()

    fun importAll(entries: Map<String, ByteArray>) {
        entries.forEach { (k, v) -> put(k, v) }
    }

    @Synchronized
    fun wipe() {
        prefs.edit().clear().commit()
        runCatching { keyStore().deleteEntry(ALIAS) }
    }

    @Synchronized
    override fun databaseKey(): ByteArray =
        get(DB_KEY) ?: Rand.bytes(32).also { put(DB_KEY, it) }

    private fun masterKey(): SecretKey {
        val ks = keyStore()
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    companion object {
        private const val ALIAS = "fetch_master_v1"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        const val DB_KEY = "db_key"
    }
}
