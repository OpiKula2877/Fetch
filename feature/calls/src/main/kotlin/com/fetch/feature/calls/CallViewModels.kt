package com.fetch.feature.calls

import kotlinx.coroutines.flow.MutableStateFlow
import com.fetch.core.model.AppSettings
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.designsystem.Device
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fetch.core.call.CallHistoryItem
import com.fetch.core.call.CallKind
import com.fetch.core.call.CallManager
import com.fetch.core.call.Heard
import com.fetch.core.call.CallState
import com.fetch.core.call.PeerVideo
import com.fetch.core.data.ChatRepository
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.LibraryRepository
import com.fetch.core.data.ServerRepository
import com.fetch.core.database.ClipEntity
import com.fetch.core.model.Profile
import kotlinx.coroutines.flow.map
import com.fetch.core.model.Conversation
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.webrtc.VideoTrack
import javax.inject.Inject

fun Context.may(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/** The call on the screen, and every button on it. */
@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class CallViewModel @Inject constructor(val calls: CallManager, identity: IdentityRepository, private val library: LibraryRepository, servers: ServerRepository, settings: SettingsStore) : ViewModel() {
    val look: StateFlow<AppSettings?> = settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val wanted = MutableStateFlow<Boolean?>(null)
    /** Whether the controls are unfolded. They always are, unless the settings want them in one button. Then a new call starts the way those say. */
    val open: StateFlow<Boolean> = combine(wanted, look) { w, s -> if (s?.callFold != true) true else w ?: s.callOpen ?: Device.PC }.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    fun setOpen(on: Boolean) { wanted.value = on }

    val clips: StateFlow<List<ClipEntity>> = library.clips.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    /** Name and sounds of the server whose voice room we are in. */
    val serverSounds: StateFlow<Pair<String, Map<String, ByteArray>>?> = calls.state.map { it?.takeIf { s -> s.kind == CallKind.ROOM }?.conversationId }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(null) else servers.room(id).map { r -> r?.let { it.server.name to it.server.sounds } } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    /** What was played last, for a moment. */
    val heard: StateFlow<Heard?> = calls.board.heard.transformLatest { emit(it); delay(2_600); emit(null) }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    suspend fun readSound(uri: Uri) = library.readSound(uri)
    suspend fun addSound(name: String, samples: ShortArray, rate: Int) { library.keepSound(name, samples, rate) }

    /** Our own name and picture, for our own square. */
    val self: StateFlow<Profile?> = identity.identity.map { it?.profile }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val state: StateFlow<CallState?> = calls.state
    val videos: StateFlow<Map<String, PeerVideo>> = calls.videos.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val localCamera: StateFlow<VideoTrack?> = calls.localCamera.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val frontCamera: StateFlow<Boolean> = calls.frontCamera.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val routes = calls.audio.routes

    private val own = Channel<String>(Channel.BUFFERED)
    /** Answers to this window's own buttons. */
    val replies = own.receiveAsFlow()
    val messages = merge(replies, calls.problems)

    private fun act(block: suspend () -> Unit) = viewModelScope.launch { runCatching { block() }.onFailure { own.send(it.message ?: "That didn't work") } }

    fun say(text: String) { own.trySend(text) }
    fun start(conversationId: String, video: Boolean, then: () -> Unit) = act { calls.start(conversationId, video); then() }
    fun accept(camera: Boolean) = act { calls.accept(camera) }
    fun decline() = act { calls.decline() }
    fun hangUp() = act { calls.hangUp() }
    fun setMic(on: Boolean) = act { calls.setMic(on) }
    fun setCamera(on: Boolean) = act { calls.setCamera(on) }
    fun stopScreen() = act { calls.stopScreen() }
    fun flip() = calls.flipCamera()
}

data class OngoingCall(val conversation: Conversation, val people: Int, val video: Boolean, val mine: Boolean)

@HiltViewModel
class CallsViewModel @Inject constructor(private val calls: CallManager, chats: ChatRepository) : ViewModel() {
    val history: StateFlow<List<CallHistoryItem>?> = calls.history.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    /** Group calls one could walk into right now. */
    val ongoing: StateFlow<List<OngoingCall>> = combine(calls.ongoing, chats.conversations(), calls.state) { on, list, mine ->
        list.mapNotNull { c -> on[c.id]?.takeIf { !c.id.startsWith("dm:") }?.let { OngoingCall(c, it.people.size, it.video, mine?.conversationId == c.id && mine.live) } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun seen() = viewModelScope.launch { calls.markSeen() }
    fun forget(id: String) = viewModelScope.launch { calls.forget(id) }
    fun clear() = viewModelScope.launch { calls.clearHistory() }
}

/**
 * Starts a call from anywhere: asks for the microphone (and camera) first, then calls, then shows the call.
 * A video call without the camera permission still works, just without our picture.
 */
@Composable
fun rememberCaller(onStarted: () -> Unit, onProblem: (String) -> Unit): (conversationId: String, video: Boolean) -> Unit {
    val vm: CallViewModel = hiltViewModel()
    val context = LocalContext.current
    var waiting by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.replies.collect(onProblem) }
    fun go(conversation: String, video: Boolean) {
        if (!context.may(Manifest.permission.RECORD_AUDIO)) return onProblem("Fetch needs the microphone for calls. You can allow it in ${Device.SYSTEM}'s settings.")
        vm.start(conversation, video && context.may(Manifest.permission.CAMERA), onStarted)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        waiting?.let { (id, video) -> waiting = null; go(id, video) }
    }
    return { conversation, video ->
        val missing = listOfNotNull(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA.takeIf { video }).filterNot(context::may)
        if (missing.isEmpty()) go(conversation, video) else { waiting = conversation to video; ask.launch(missing.toTypedArray()) }
    }
}
