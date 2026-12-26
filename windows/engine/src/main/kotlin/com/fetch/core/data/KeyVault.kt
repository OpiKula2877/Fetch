package com.fetch.core.data

import android.content.Context
import com.fetch.core.common.bytesOnceFree
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.b64
import com.fetch.core.crypto.unb64
import com.fetch.core.database.DatabaseKeyProvider
import com.sun.jna.platform.win32.Crypt32Util
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Small encrypted key/value store. Values are AES-256-GCM encrypted with a key only Windows can unlock, and only for
 * the person signed in, so a copied folder is useless on another computer or to another user of this one.
 */
@Singleton
class KeyVault @Inject constructor(@ApplicationContext context: Context) : DatabaseKeyProvider {
    private val prefs = context.getSharedPreferences("fetch_vault", Context.MODE_PRIVATE)
    private val keyFile = File(context.root, "vault.key")
    private var key: SecretKeySpec? = null

    @Synchronized
    fun put(name: String, value: ByteArray) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, masterKey())
        cipher.updateAAD(name.toByteArray())
        val ct = cipher.doFinal(value)
        check(prefs.edit().putString(name, (cipher.iv + ct).b64()).commit()) { "Couldn't save $name" }
    }

    @Synchronized
    fun get(name: String): ByteArray? {
        val raw = prefs.getString(name, null)?.unb64() ?: return null
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(128, raw, 0, 12))
        cipher.updateAAD(name.toByteArray())
        return cipher.doFinal(raw, 12, raw.size - 12)
    }

    fun putString(name: String, value: String) = put(name, value.toByteArray())
    fun getString(name: String): String? = get(name)?.decodeToString()

    fun contains(name: String) = prefs.contains(name)

    fun remove(name: String) {
        prefs.edit().remove(name).commit()
    }

    /** Every stored entry, decrypted for a backup. */
    fun exportAll(): Map<String, ByteArray> = prefs.all.keys.mapNotNull { k -> get(k)?.let { k to it } }.toMap()

    fun importAll(entries: Map<String, ByteArray>) {
        entries.forEach { (k, v) -> put(k, v) }
    }

    @Synchronized
    fun wipe() {
        prefs.edit().clear().commit()
        keyFile.delete()
        key = null
    }

    @Synchronized
    override fun databaseKey(): ByteArray =
        get(DB_KEY) ?: Rand.bytes(32).also { put(DB_KEY, it) }

    private fun masterKey(): SecretKeySpec = key ?: run {
        val raw = keyFile.bytesOnceFree()?.let { Crypt32Util.cryptUnprotectData(it, 0) } ?: run {
            // Without the key everything stored is lost for good, so a new one is only made when nothing is.
            check(prefs.all.isEmpty()) { "The key of this account is missing" }
            Rand.bytes(32).also { keyFile.parentFile.mkdirs(); keyFile.writeBytes(Crypt32Util.cryptProtectData(it, 0)) }
        }
        SecretKeySpec(raw, "AES").also { key = it }
    }

    companion object {
        private const val TRANSFORM = "AES/GCM/NoPadding"
        const val DB_KEY = "db_key"
    }
}
