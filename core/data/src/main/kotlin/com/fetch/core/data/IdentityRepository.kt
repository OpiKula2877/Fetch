package com.fetch.core.data

import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.Schnorr
import com.fetch.core.crypto.X25519
import com.fetch.core.crypto.toHex
import com.fetch.core.model.PictureFrame
import com.fetch.core.model.PresenceStatus
import com.fetch.core.model.Profile
import com.fetch.core.model.ProfileEffect
import com.fetch.core.model.ProfileLook
import com.fetch.core.model.PublicIdentity
import com.fetch.core.protocol.ContactCode
import com.fetch.core.protocol.ContactProof
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.LocalKeys
import com.fetch.core.protocol.ProfileLookW
import com.fetch.core.protocol.ProfileW
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class LocalIdentity(
    val identity: PublicIdentity,
    val profile: Profile,
    val contactCode: String,
    val contactPassword: String,
) {
    val id: String get() = identity.signKey
}

@Serializable
private data class StoredProfile(val name: String, val about: String = "", val status: String = "ONLINE", val look: ProfileLookW? = null)

fun ProfileLook.wire() = ProfileLookW(
    accent, accent2,
    frame = if (frame == PictureFrame.NONE) "" else frame.name.lowercase(),
    effect = if (effect == ProfileEffect.NONE) "" else effect.name.lowercase(),
)

/** Colours come from other people: whatever they send is made opaque. */
fun ProfileLookW.model(): ProfileLook {
    fun solid(c: Long) = if (c == 0L) 0L else (c and 0xFFFFFF) or 0xFF000000L
    return ProfileLook(
        solid(accent), solid(accent2),
        PictureFrame.entries.firstOrNull { it.name.equals(frame, ignoreCase = true) } ?: PictureFrame.NONE,
        ProfileEffect.entries.firstOrNull { it.name.equals(effect, ignoreCase = true) } ?: ProfileEffect.NONE,
    )
}

/**
 * The user's own identity: three key pairs (Ed25519 sign, X25519 DH, secp256k1 inbox),
 * the profile and the contact password. Everything is kept in [KeyVault].
 */
@Singleton
class IdentityRepository @Inject constructor(private val vault: KeyVault) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _identity = MutableStateFlow(load())
    val identity: StateFlow<LocalIdentity?> = _identity.asStateFlow()

    @Volatile private var cachedKeys: LocalKeys? = null
    @Volatile private var cachedPasswordKey: ByteArray? = null

    val hasIdentity: Boolean get() = vault.contains(SIGN)

    fun create(displayName: String): LocalIdentity {
        require(displayName.isNotBlank()) { "Pick a name" }
        val sign = Ed25519.generate()
        val dh = X25519.generate()
        val inbox = Schnorr.generatePrivateKey()
        vault.put(SIGN, sign.private)
        vault.put(DH, dh.private)
        vault.put(INBOX, inbox)
        saveProfile(StoredProfile(displayName.trim()))
        setContactPassword(generatePassword())
        return reload()!!
    }

    fun keys(): LocalKeys {
        cachedKeys?.let { return it }
        val sign = vault.get(SIGN) ?: error("No identity")
        val dh = vault.get(DH) ?: error("No identity")
        val inbox = vault.get(INBOX) ?: error("No identity")
        val id = IdentityW(Ed25519.publicFrom(sign).toHex(), X25519.publicFrom(dh).toHex(), Schnorr.publicKey(inbox).toHex())
        return LocalKeys(sign, dh, inbox, id).also { cachedKeys = it }
    }

    fun profileW(includeAvatar: Boolean = true): ProfileW {
        val p = _identity.value?.profile ?: error("No identity")
        return ProfileW(p.displayName, p.about, if (includeAvatar) p.avatar else null, p.look.takeIf { !it.plain }?.wire())
    }

    /** Pictures of a profile. Null removes one. */
    class Pictures(val avatar: ByteArray?, val banner: ByteArray? = null, val motion: ByteArray? = null)

    fun updateProfile(name: String, about: String, pictures: Pictures, look: ProfileLook) {
        require(name.isNotBlank()) { "Name can't be empty" }
        val current = readProfile()
        saveProfile(current.copy(name = name.trim(), about = about.trim(), look = look.takeIf { !it.plain }?.wire()))
        listOf(AVATAR to pictures.avatar, BANNER to pictures.banner, MOTION to pictures.motion).forEach { (key, data) ->
            if (data != null) vault.put(key, data) else vault.remove(key)
        }
        reload()
    }

    fun setStatus(status: PresenceStatus) {
        saveProfile(readProfile().copy(status = status.name))
        reload()
    }

    fun setContactPassword(password: String) {
        require(password.length >= 6) { "Use at least 6 characters" }
        vault.putString(PASSWORD, password)
        cachedPasswordKey = null
        reload()
    }

    fun regeneratePassword(): String = generatePassword().also(::setContactPassword)

    /** Argon2id key of our contact password, used to check incoming requests. Cached; it's slow to derive. */
    fun passwordKey(): ByteArray {
        cachedPasswordKey?.let { return it }
        val pw = vault.getString(PASSWORD) ?: error("No password")
        return ContactProof.passwordKey(pw, keys().identity).also { cachedPasswordKey = it }
    }

    fun reload(): LocalIdentity? {
        cachedKeys = null
        return load().also { _identity.value = it }
    }

    fun forget() {
        cachedKeys = null
        cachedPasswordKey = null
        _identity.value = null
    }

    private fun load(): LocalIdentity? {
        if (!vault.contains(SIGN)) return null
        val k = keys()
        val p = readProfile()
        val profile = Profile(
            displayName = p.name,
            about = p.about,
            avatar = vault.get(AVATAR),
            status = runCatching { PresenceStatus.valueOf(p.status) }.getOrDefault(PresenceStatus.ONLINE),
            look = p.look?.model() ?: ProfileLook(),
            banner = vault.get(BANNER),
            motion = vault.get(MOTION),
        )
        return LocalIdentity(
            identity = PublicIdentity(k.identity.sign, k.identity.dh, k.identity.inbox),
            profile = profile,
            contactCode = ContactCode.encode(k.identity),
            contactPassword = vault.getString(PASSWORD).orEmpty(),
        )
    }

    private fun readProfile(): StoredProfile =
        vault.getString(PROFILE)?.let { runCatching { json.decodeFromString(StoredProfile.serializer(), it) }.getOrNull() }
            ?: StoredProfile("Anonymous")

    private fun saveProfile(p: StoredProfile) = vault.putString(PROFILE, json.encodeToString(StoredProfile.serializer(), p))

    companion object {
        private const val SIGN = "k_sign"
        private const val DH = "k_dh"
        private const val INBOX = "k_inbox"
        private const val PROFILE = "profile"
        private const val AVATAR = "avatar"
        private const val BANNER = "banner"
        private const val MOTION = "motion"
        private const val PASSWORD = "contact_password"

        /** 4 groups of 4 from an unambiguous alphabet: easy to read aloud, ~80 bits. */
        fun generatePassword(): String {
            val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
            return (0 until 4).joinToString("-") { (0 until 4).map { alphabet[Rand.int(alphabet.length)] }.joinToString("") }
        }
    }
}
