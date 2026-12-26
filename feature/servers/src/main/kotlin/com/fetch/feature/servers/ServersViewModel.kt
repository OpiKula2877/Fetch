package com.fetch.feature.servers

import com.fetch.core.datastore.SettingsStore
import com.fetch.core.call.CallManager
import kotlinx.coroutines.flow.combine
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fetch.core.data.ChatRepository
import com.fetch.core.data.EventRepository
import com.fetch.core.data.LibraryRepository
import com.fetch.core.data.PlannedEvent
import com.fetch.core.data.ServerRepository
import com.fetch.core.database.ClipEntity
import com.fetch.core.data.ServerSummary
import com.fetch.core.data.ServerView
import com.fetch.core.data.engine.Mask
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.model.Message
import com.fetch.core.model.MessageKind
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.BotRuleW
import com.fetch.core.protocol.RoomKind
import com.fetch.core.protocol.RoomW
import com.fetch.core.protocol.ServerOp
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/** Runs actions and turns their failures into one-line messages. */
abstract class ActionViewModel(other: Flow<String>) : ViewModel() {
    private val _messages = Channel<String>(Channel.BUFFERED)
    /** Shown by whichever screen is in front; what the host refused arrives here too. */
    val messages: Flow<String> = merge(_messages.receiveAsFlow(), other)

    protected fun say(text: String) { _messages.trySend(text) }

    protected fun act(done: String? = null, block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { block() } }
                .onSuccess { if (done != null) say(done) }
                .onFailure { say(it.message ?: "Something went wrong") }
        }
    }

    protected fun <T> Flow<T>.state(initial: T): StateFlow<T> = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)
}

@HiltViewModel
class ServersViewModel @Inject constructor(private val servers: ServerRepository) : ActionViewModel(servers.errors) {
    /** Null while loading. */
    val list: StateFlow<List<ServerSummary>?> = servers.servers().map<List<ServerSummary>, List<ServerSummary>?> { it }.state(null)

    fun forget(id: String) = act { servers.forget(id) }
    fun pause(id: String, off: Boolean) = act(if (off) "The server is off" else "The server is on") { servers.pause(id, off) }
    fun stand(id: String, on: Boolean) = act(if (on) "You're hosting now" else "You stopped hosting") { servers.stand(id, on) }
}

data class CreateState(val name: String = "", val accent: Long = 0, val icon: ByteArray? = null, val busy: Boolean = false, val error: String? = null, val created: String? = null, val mask: Mask? = null)

@HiltViewModel
class CreateServerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val servers: ServerRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(CreateState())
    val state: StateFlow<CreateState> = _state.asStateFlow()

    fun setName(v: String) = _state.update { it.copy(name = v.take(48), error = null) }
    fun setAccent(v: Long) = _state.update { it.copy(accent = v) }
    fun setMask(m: Mask?) = _state.update { it.copy(mask = m, error = null) }
    fun setIcon(uri: Uri) { viewModelScope.launch { val bytes = context.read(uri); _state.update { it.copy(icon = bytes) } } }

    fun create() {
        val s = _state.value
        if (s.name.isBlank() || s.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val id = servers.create(s.name, s.accent, s.mask)
                    if (s.icon != null) runCatching { servers.setPicture(id, "icon", s.icon) }
                    id
                }
            }.onSuccess { id -> _state.update { it.copy(busy = false, created = id) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.message) } }
        }
    }
}

data class JoinState(val code: String = "", val busy: Boolean = false, val error: String? = null, /** Set once the request is on its way. */ val serverId: String? = null, val mask: Mask? = null)

@HiltViewModel
class JoinServerViewModel @Inject constructor(private val servers: ServerRepository) : ViewModel() {
    private val _state = MutableStateFlow(JoinState())
    val state: StateFlow<JoinState> = _state.asStateFlow()

    /** What the host said about the request, while the screen is still open. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val answer: StateFlow<ServerView?> = _state.map { it.serverId }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(null) else servers.server(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setMask(m: Mask?) = _state.update { it.copy(mask = m, error = null) }
    fun setCode(v: String) = _state.update { it.copy(code = v, error = null) }

    /** Back to the code field after a "no". */
    fun again() { _state.value = JoinState() }

    fun join() {
        val s = _state.value
        if (s.code.isBlank() || s.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { servers.join(s.code, s.mask) } }
                .onSuccess { id -> _state.update { it.copy(busy = false, serverId = id) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.message ?: "That code doesn't work") } }
        }
    }
}

data class Sitting(val id: String, val speaking: Boolean, val muted: Boolean)

@HiltViewModel
class ServerViewModel @Inject constructor(
    saved: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val servers: ServerRepository,
    private val chats: ChatRepository,
    calls: CallManager,
    settings: SettingsStore,
    private val library: LibraryRepository,
    events: EventRepository,
) : ActionViewModel(servers.errors) {
    /** Off: servers keep the app's own colours. */
    val looks: StateFlow<Boolean> = settings.settings.map { it.serverLooks }.state(true)
    val serverId: String = checkNotNull(saved["serverId"])
    val planned: StateFlow<List<PlannedEvent>> = events.onServer(serverId).state(emptyList())
    /** Voice room -> who sits in it. For the room we are in ourselves we also know who speaks. */
    val voice: StateFlow<Map<String, List<Sitting>>> = combine(calls.ongoing, calls.state) { all, mine ->
        all.filterKeys { it.startsWith("srv:$serverId:") }.mapValues { (conv, o) ->
            val here = mine?.takeIf { it.conversationId == conv && it.live }
            o.people.keys.map { id ->
                val p = here?.people?.firstOrNull { it.id == id }
                val me = here != null && p == null && here.people.none { it.id == id }
                Sitting(id, if (me) here!!.speaking else p?.speaking == true, if (me) !here!!.me.mic else p?.media?.mic == false)
            }
        }
    }.state(emptyMap())
    val view: StateFlow<ServerView?> = servers.server(serverId).state(null)

    /** Code just made, shown big until dismissed. */
    private val _freshCode = MutableStateFlow<String?>(null)
    val freshCode: StateFlow<String?> = _freshCode.asStateFlow()

    init { act { servers.refresh(serverId) } }

    fun seen() = servers.seen(serverId)

    fun run(op: ServerOp, done: String? = null) = act(done) { servers.admin(serverId, op) }

    fun leave(close: Boolean, onDone: () -> Unit) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { servers.admin(serverId, if (close) ServerOp.Close else ServerOp.Leave) } }
                .onSuccess { onDone() }.onFailure { say(it.message ?: "Something went wrong") }
        }
    }

    fun forget(onDone: () -> Unit) { viewModelScope.launch { withContext(Dispatchers.IO) { servers.forget(serverId) }; onDone() } }

    fun invite(maxUses: Int, validMs: Long) = act { _freshCode.value = servers.invite(serverId, maxUses, validMs) }
    fun showCode(code: String?) { _freshCode.value = code }

    fun setMask(mask: Mask?) = act("Done") { servers.setMask(serverId, mask) }
    fun pause(off: Boolean) = act { servers.pause(serverId, off) }
    fun stand(on: Boolean) = act { servers.stand(serverId, on) }
    fun setNotify(level: String) = act { servers.setNotify(serverId, level) }
    fun muteRoom(conversationId: String, muted: Boolean) = act { chats.setMuted(conversationId, muted) }

    val clips: StateFlow<List<ClipEntity>> = library.clips.state(emptyList())
    fun setSound(name: String, data: ByteArray?) = act { servers.setSound(serverId, name, data) }
    fun keepSound(name: String, data: ByteArray) = act("Saved to your sounds") { library.keepClip(name, "audio/mp4", data, library.samples(data)?.durationMs ?: 0, LibraryRepository.SERVER) }
    suspend fun samples(data: ByteArray) = library.samples(data)

    fun setPicture(key: String, uri: Uri?) = act {
        servers.setPicture(serverId, key, uri?.let { context.read(it) ?: throw IllegalStateException("Couldn't read that picture") })
    }

    fun createBot(name: String, color: Long, rules: List<BotRuleW>, onDone: () -> Unit) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { servers.createBot(serverId, name, color, rules) } }
                .onSuccess { onDone() }.onFailure { say(it.message ?: "Something went wrong") }
        }
    }

    /** What was written in a room lately, pinned messages first: to pick the one people should react to. */
    fun recent(roomId: String): Flow<List<Message>> = chats.timeline("srv:$serverId:$roomId", 60)
        .map { l -> l.filter { it.kind != MessageKind.SYSTEM && !it.deleted }.sortedWith(compareByDescending<Message> { it.pinned }.thenByDescending { it.createdAt }) }

    fun newId(): String = MessagingEngine.newId()
}

@HiltViewModel
class ForumViewModel @Inject constructor(
    saved: SavedStateHandle,
    private val servers: ServerRepository,
    private val chats: ChatRepository,
    private val engine: MessagingEngine,
    settings: SettingsStore,
) : ActionViewModel(servers.errors) {
    val looks: StateFlow<Boolean> = settings.settings.map { it.serverLooks }.state(true)
    val conversationId: String = checkNotNull(saved["conversationId"])
    val room = servers.room(conversationId).state(null)

    /** Pinned posts first, then whatever was answered last. */
    val posts: StateFlow<List<Message>?> = chats.timeline(conversationId, 500).map<List<Message>, List<Message>?> { list ->
        list.filter { it.kind != MessageKind.SYSTEM && (!it.deleted || it.threadCount > 0) }
            .sortedWith(compareByDescending<Message> { it.pinned }.thenByDescending { it.lastReplyAt ?: it.createdAt })
    }.state(null)

    fun visible(on: Boolean) {
        engine.activeConversation = if (on) conversationId else engine.activeConversation.takeIf { it != conversationId }
        if (on) act { engine.markRead(conversationId) }
    }

    fun post(title: String, text: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { servers.post(conversationId, Body.Text(text.trim(), title = title.trim())) } }
                .onSuccess(onDone).onFailure { say(it.message ?: "Couldn't post") }
        }
    }
}

/** A picked file, as long as it is a sane size for a picture. */
internal suspend fun Context.read(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
    runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() }?.takeIf { it.size < 25_000_000 } }.getOrNull()
}

internal fun RoomKind.label() = when (this) {
    RoomKind.TEXT -> "Text"
    RoomKind.VOICE -> "Voice"
    RoomKind.FORUM -> "Forum"
}

internal fun newRoom(id: String, position: Int) = RoomW(id, "", RoomKind.TEXT, position = position)
