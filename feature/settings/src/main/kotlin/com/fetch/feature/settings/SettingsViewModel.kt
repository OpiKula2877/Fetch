package com.fetch.feature.settings

import com.fetch.core.model.ProfileLook
import com.fetch.core.designsystem.Motion
import com.fetch.core.call.CallManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fetch.core.data.BackupManager
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.LocalIdentity
import com.fetch.core.data.LockRepository
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.AppSettings
import com.fetch.core.model.RelayStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import javax.inject.Inject

data class LockInfo(val hasPin: Boolean, val hasPanic: Boolean, val pinLength: Int)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: SettingsStore,
    private val identity: IdentityRepository,
    private val engine: MessagingEngine,
    private val lock: LockRepository,
    private val backup: BackupManager,
    private val calls: CallManager,
) : ViewModel() {
    val settings: StateFlow<AppSettings> = store.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val me: StateFlow<LocalIdentity?> = identity.identity
    val relays: StateFlow<List<RelayStatus>> = engine.relayStatus

    private val _lock = MutableStateFlow(readLock())
    val lockInfo: StateFlow<LockInfo> = _lock.asStateFlow()

    private val _toast = Channel<String>(Channel.BUFFERED)
    val toast = _toast.receiveAsFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _wiped = Channel<Unit>(Channel.CONFLATED)
    val wiped = _wiped.receiveAsFlow()

    private fun readLock() = LockInfo(lock.hasPin, lock.hasPanicPin, lock.pinLength)

    fun update(transform: (AppSettings) -> AppSettings) = viewModelScope.launch { store.update(transform) }

    fun setPrivacy(transform: (AppSettings) -> AppSettings) = viewModelScope.launch {
        store.update(transform)
        runCatching { engine.broadcastPresence(foreground = true) }
    }

    // ── profile ──

    fun saveProfile(name: String, about: String, pictures: IdentityRepository.Pictures, look: ProfileLook) = viewModelScope.launch {
        val before = me.value?.profile
        val heavy = !before?.banner.contentEquals(pictures.banner) || !before?.motion.contentEquals(pictures.motion)
        runCatching {
            withContext(Dispatchers.Default) { identity.updateProfile(name, about, pictures, look) }
            engine.broadcastProfile(parts = heavy)
        }.onSuccess { _toast.send("Profile updated. Contacts get it next time they're online.") }
            .onFailure { _toast.send(it.message ?: "Couldn't save") }
    }

    /** A picked picture as an avatar, plus its moving version if it is a GIF. */
    class Picked(val still: ByteArray, val motion: ByteArray?)

    suspend fun loadAvatar(uri: Uri): Picked? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = read(uri) ?: return@runCatching null
            val motion = if (bytes.decodeToString(0, 3) == "GIF") Motion.fromGif(bytes) else null
            val src = decode(bytes, 512) ?: return@runCatching null
            val side = minOf(src.width, src.height)
            val crop = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
            val scaled = Bitmap.createScaledBitmap(crop, 256, 256, true)
            Picked(ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray(), motion)
        }.getOrNull().also { if (it == null) _toast.send("Couldn't read that picture") }
    }

    /** A wide crop small enough for one relay message. */
    suspend fun loadBanner(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val src = read(uri)?.let { decode(it, 960) } ?: return@runCatching null
            // As wide as a phone and as high as the profile's top.
            val h = minOf(src.height, (src.width / BANNER_RATIO).toInt())
            val w = minOf(src.width, (h * BANNER_RATIO).toInt())
            val crop = Bitmap.createBitmap(src, (src.width - w) / 2, (src.height - h) / 2, w, h)
            for (width in intArrayOf(800, 640, 480)) for (quality in intArrayOf(75, 60, 45)) {
                val scaled = Bitmap.createScaledBitmap(crop, width, (width / BANNER_RATIO).toInt(), true)
                @Suppress("DEPRECATION")
                val out = ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.WEBP, quality, it) }.toByteArray()
                if (out.size <= Motion.MAX_BYTES) return@runCatching out
            }
            null
        }.getOrNull().also { if (it == null) _toast.send("Couldn't use that picture") }
    }

    private fun read(uri: Uri): ByteArray? = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.takeIf { it.size < 25_000_000 }

    /** Decodes no larger than needed, so a photo from a big camera doesn't fill the memory. */
    private fun decode(bytes: ByteArray, least: Int): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        var sample = 1
        while (minOf(size.outWidth, size.outHeight) / (sample * 2) >= least) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    // ── relays ──

    fun addRelay(url: String) {
        val clean = url.trim().let { if (it.startsWith("wss://") || it.startsWith("ws://")) it else "wss://$it" }.trimEnd('/')
        if (!Regex("^wss?://[a-zA-Z0-9.-]+(:\\d+)?(/.*)?$").matches(clean)) {
            viewModelScope.launch { _toast.send("That doesn't look like a relay address") }
            return
        }
        update { s -> if (clean in s.relays) s else s.copy(relays = s.relays + clean) }
    }

    fun removeRelay(url: String) {
        if (settings.value.relays.size <= 1) {
            viewModelScope.launch { _toast.send("Keep at least one relay") }
            return
        }
        update { it.copy(relays = it.relays - url) }
    }

    fun resetRelays() = update { it.copy(relays = AppSettings.DEFAULT_RELAYS) }

    // ── calls ──

    val turnPassword: StateFlow<String> = calls.turnPassword

    /** An empty address removes the server, and with it the promise to hide our own address. */
    fun saveTurn(url: String, user: String, password: String) {
        if (url.isNotEmpty() && !Regex("^turns?:[a-zA-Z0-9.\\-\\[\\]:]+(\\?transport=(udp|tcp))?$").matches(url)) {
            viewModelScope.launch { _toast.send("A TURN address looks like turn:example.org:3478") }
            return
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) { calls.setTurnPassword(password) }
            store.update { it.copy(turnUrl = url, turnUser = user, hideAddress = it.hideAddress && url.isNotEmpty()) }
            _toast.send(if (url.isEmpty()) "TURN server removed" else "Used from the next call on")
        }
    }

    fun saveStun(text: String) {
        val list = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { if (it.startsWith("stun")) it else "stun:$it" }.distinct()
        if (list.any { !Regex("^stuns?:[a-zA-Z0-9.\\-\\[\\]:]+$").matches(it) }) {
            viewModelScope.launch { _toast.send("A STUN address looks like stun:example.org:3478") }
            return
        }
        update { it.copy(stunServers = list) }
    }

    // ── lock ──

    fun setPin(pin: String, then: (Boolean) -> Unit) = viewModelScope.launch {
        val r = runCatching { withContext(Dispatchers.Default) { lock.setPin(pin) } }
        if (r.isSuccess) store.update { it.copy(appLockEnabled = true) }
        _lock.value = readLock()
        r.exceptionOrNull()?.let { _toast.send(it.message ?: "Couldn't set PIN") }
        then(r.isSuccess)
    }

    fun clearPin() = viewModelScope.launch {
        lock.clearPin()
        store.update { it.copy(appLockEnabled = false, appLockBiometric = false, panicPinEnabled = false) }
        _lock.value = readLock()
    }

    fun setPanicPin(pin: String, then: (Boolean) -> Unit) = viewModelScope.launch {
        val r = runCatching { withContext(Dispatchers.Default) { lock.setPanicPin(pin) } }
        if (r.isSuccess) store.update { it.copy(panicPinEnabled = true) }
        _lock.value = readLock()
        r.exceptionOrNull()?.let { _toast.send(it.message ?: "Couldn't set panic PIN") }
        then(r.isSuccess)
    }

    fun clearPanicPin() = viewModelScope.launch {
        lock.clearPanicPin()
        store.update { it.copy(panicPinEnabled = false) }
        _lock.value = readLock()
    }

    // ── storage ──

    fun exportBackup(uri: Uri, password: String) = viewModelScope.launch {
        _busy.value = true
        val r = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { backup.export(password, it) } ?: error("Can't write there")
        }
        _busy.value = false
        _toast.send(if (r.isSuccess) "Backup saved. Keep the password somewhere safe." else r.exceptionOrNull()?.message ?: "Backup failed")
    }

    fun wipeEverything() = viewModelScope.launch {
        _busy.value = true
        backup.wipeEverything()
        _wiped.send(Unit)
    }
}

private const val BANNER_RATIO = 2.8f
