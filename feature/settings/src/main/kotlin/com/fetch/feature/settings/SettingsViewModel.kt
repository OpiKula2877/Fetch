package com.fetch.feature.settings

import com.fetch.core.model.ProfileLook
import com.fetch.core.designsystem.Banner
import com.fetch.core.designsystem.Motion
import com.fetch.core.call.CallManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fetch.core.data.BackupManager
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.LocalIdentity
import com.fetch.core.data.LibraryRepository
import com.fetch.core.data.StoryRepository
import com.fetch.core.data.UpdateRepository
import com.fetch.core.protocol.StreakW
import com.fetch.core.protocol.Streaks
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.Flow
import com.fetch.core.model.UpdateState
import com.fetch.core.data.LockRepository
import com.fetch.core.database.ClipEntity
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
    private val library: LibraryRepository,
    private val updates: UpdateRepository,
    private val stories: StoryRepository,
) : ViewModel() {
    /** Our days with a photo. */
    val run: StateFlow<StreakW?> = identity.identity.flatMapLatest { it?.let { me -> stories.run(me.id) } ?: flowOf(null) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    fun current(s: StreakW): Int = stories.today().let { Streaks.current(s, it.number, it.hour) }

    val settings: StateFlow<AppSettings> = store.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val me: StateFlow<LocalIdentity?> = identity.identity
    val relays: StateFlow<List<RelayStatus>> = engine.relayStatus
    /** The account lives on a phone, and this is its copy on a computer. */
    val linked: Boolean get() = identity.linked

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

    // ── updates ──

    val update: StateFlow<UpdateState> = updates.state
    val version: String get() = updates.installed
    fun askAgain() = updates.ask()
    fun install() { updates.install() }
    fun later() = updates.askLater()
    val asked: Flow<UpdateState?> = updates.shown
    fun lookForUpdate(byHand: Boolean) = viewModelScope.launch {
        val busy = update.value is UpdateState.Loading || update.value is UpdateState.Installing
        if (!busy && (byHand || store.current().checkUpdates && update.value !is UpdateState.Ready)) updates.check(now = true)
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

    /** The picked picture, large enough to zoom into. */
    suspend fun openBanner(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        runCatching { read(uri)?.let { decode(it, 1_400) } }.getOrNull().also { if (it == null) _toast.send("Couldn't read that picture") }
    }

    /** Cuts [part] (in parts of the picture) out as a banner small enough for one relay message. */
    suspend fun cutBanner(src: Bitmap, part: RectF): ByteArray? = withContext(Dispatchers.Default) {
        runCatching {
            val area = Rect((part.left * src.width).toInt(), (part.top * src.height).toInt(), (part.right * src.width).toInt(), (part.bottom * src.height).toInt())
            for (width in intArrayOf(960, 800, 640, 480)) for (quality in intArrayOf(80, 65, 50)) {
                // Never larger than what is there, unless even the smallest size is.
                if (width > area.width() * 1.2f && width > 480) continue
                val out = Bitmap.createBitmap(width, (width / Banner.RATIO).toInt(), Bitmap.Config.ARGB_8888)
                Canvas(out).drawBitmap(src, area, Rect(0, 0, out.width, out.height), Paint(Paint.FILTER_BITMAP_FLAG))
                @Suppress("DEPRECATION")
                val bytes = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.WEBP, quality, it) }.toByteArray()
                if (bytes.size <= Motion.MAX_BYTES) return@runCatching bytes
            }
            null
        }.getOrNull().also { if (it == null) _toast.send("Couldn't use that picture") }
    }

    fun saveTemplate(uri: Uri) = viewModelScope.launch {
        val ok = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.openOutputStream(uri)!!.use { bannerTemplate().compress(Bitmap.CompressFormat.PNG, 100, it) } }.getOrDefault(false)
        }
        _toast.send(if (ok) "Template saved. Paint over it and pick it as your banner." else "Couldn't save there")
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

    // ── sounds ──

    val clips: StateFlow<List<ClipEntity>> = library.clips.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    suspend fun readSound(uri: Uri) = library.readSound(uri)
    suspend fun addSound(name: String, samples: ShortArray, rate: Int) { library.keepSound(name, samples, rate) }
    suspend fun samples(data: ByteArray) = library.samples(data)
    fun tell(text: String) { _toast.trySend(text) }
    fun renameSound(id: String, name: String) = viewModelScope.launch { library.renameClip(id, name) }
    fun dropSound(id: String) = viewModelScope.launch {
        library.dropClip(id)
        store.update { if (it.entrance == id) it.copy(entrance = "") else it }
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
