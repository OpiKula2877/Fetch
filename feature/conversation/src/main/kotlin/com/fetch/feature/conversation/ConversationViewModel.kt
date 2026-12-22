package com.fetch.feature.conversation

import com.fetch.core.call.CallManager
import kotlinx.coroutines.flow.combine
import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fetch.core.data.ChatRepository
import com.fetch.core.data.ConversationDetail
import com.fetch.core.data.MediaRepository
import com.fetch.core.data.RoomView
import com.fetch.core.data.ServerRepository
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.AppSettings
import com.fetch.core.model.Message
import com.fetch.core.model.MessageKind
import com.fetch.core.protocol.Body
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class ComposerState(
    val text: String = "",
    val replyTo: Message? = null,
    val editing: Message? = null,
    /** Bumped whenever the text is set from outside the field (draft, edit, send), never by typing. */
    val textVersion: Int = 0,
)

@OptIn(FlowPreview::class)
@HiltViewModel
class ConversationViewModel @Inject constructor(
    savedState: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val chats: ChatRepository,
    private val engine: MessagingEngine,
    private val media: MediaRepository,
    private val servers: ServerRepository,
    calls: CallManager,
    settings: SettingsStore,
) : ViewModel() {
    val conversationId: String = checkNotNull(savedState["conversationId"])
    /** Set when this screen shows a thread rather than the main timeline. */
    val threadRootId: String? = savedState["threadRootId"]
    /** A room on a server, as opposed to a private chat or a peer-to-peer group. */
    val isRoom: Boolean = conversationId.startsWith("srv:")

    private fun <T> Flow<T>.state(initial: T) = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    val detail: StateFlow<ConversationDetail?> = chats.conversation(conversationId).state(null)
    val messages: StateFlow<List<Message>?> =
        (if (threadRootId != null) chats.thread(conversationId, threadRootId) else chats.timeline(conversationId)).state(null)
    val room: StateFlow<RoomView?> = (if (isRoom) servers.room(conversationId) else flowOf(null)).state(null)
    val pinned: StateFlow<List<Message>> = (if (isRoom) chats.pinned(conversationId) else flowOf(emptyList())).state(emptyList())
    val settings: StateFlow<AppSettings> = settings.settings.state(AppSettings())
    /** A group call going on here that we aren't in: how many people, and whether it is a video call. */
    val ongoing: StateFlow<Pair<Int, Boolean>?> = combine(calls.ongoing, calls.state) { all, mine ->
        all[conversationId]?.takeIf { !isRoom && !conversationId.startsWith("dm:") && mine?.conversationId != conversationId }?.let { it.people.size to it.video }
    }.state(null)

    private val _composer = MutableStateFlow(ComposerState())
    val composer: StateFlow<ComposerState> = _composer.asStateFlow()

    private val _errors = Channel<String>(Channel.BUFFERED)
    val errors: Flow<String> = if (isRoom) merge(_errors.receiveAsFlow(), servers.errors) else _errors.receiveAsFlow()

    private var typingJob: Job? = null

    init {
        // Restore and keep the draft (main timeline only).
        if (threadRootId == null) {
            viewModelScope.launch {
                val d = chats.conversation(conversationId).filterNotNull().first()
                if (_composer.value.text.isEmpty() && !d.draft.isNullOrEmpty()) _composer.update { it.copy(text = d.draft.orEmpty(), textVersion = it.textVersion + 1) }
                _composer.drop(1).debounce(600).distinctUntilChanged { a, b -> a.text == b.text }.collect { s ->
                    if (s.editing == null) chats.setDraft(conversationId, s.text)
                }
            }
        }
        // Mark as read whenever new messages land while the screen is open.
        viewModelScope.launch {
            messages.filterNotNull().distinctUntilChanged { a, b -> a.firstOrNull()?.id == b.firstOrNull()?.id }.collect {
                if (engine.activeConversation == conversationId) runCatching { engine.markRead(conversationId) }
            }
        }
    }

    fun onVisible(visible: Boolean) {
        engine.activeConversation = if (visible) conversationId else engine.activeConversation.takeIf { it != conversationId }
        if (visible) viewModelScope.launch { runCatching { engine.markRead(conversationId) } }
    }

    fun setText(t: String) {
        _composer.update { it.copy(text = t) }
        if (_composer.value.editing != null) return
        if (t.isNotBlank()) {
            viewModelScope.launch { runCatching { engine.setTyping(conversationId, true) } }
            typingJob?.cancel()
            typingJob = viewModelScope.launch {
                delay(4_000)
                runCatching { engine.setTyping(conversationId, false) }
            }
        }
    }

    fun reply(m: Message) = _composer.update { it.copy(replyTo = m, editing = null) }
    fun edit(m: Message) = _composer.update { it.copy(editing = m, replyTo = null, text = m.body, textVersion = it.textVersion + 1) }
    fun cancelContext() = _composer.update {
        if (it.editing != null) ComposerState(textVersion = it.textVersion + 1) else it.copy(replyTo = null)
    }

    fun send() {
        val s = _composer.value
        val text = s.text.trim()
        if (text.isEmpty()) return
        _composer.update { ComposerState(textVersion = it.textVersion + 1) }
        typingJob?.cancel()
        launchCatching {
            if (s.editing != null) {
                engine.editMessage(s.editing.id, text)
            } else {
                engine.sendText(conversationId, text, replyTo = s.replyTo?.id, threadRoot = threadRootId)
                engine.setTyping(conversationId, false)
            }
        }
    }

    fun sendVoice(file: File, durationMs: Long, waveform: List<Int>) {
        val reply = _composer.value.replyTo?.id
        _composer.update { it.copy(replyTo = null) }
        launchCatching { media.sendVoice(conversationId, file, durationMs, waveform, reply, threadRootId) }
    }

    fun sendImage(uri: Uri) {
        val s = _composer.value
        _composer.update { ComposerState(textVersion = it.textVersion + 1) }
        launchCatching { media.sendImage(conversationId, uri, s.text, s.replyTo?.id, threadRootId) }
    }

    fun newRecordingFile(): File = media.newRecordingFile()

    suspend fun attachment(m: Message): File? = runCatching { media.fetch(m.id) }.getOrNull()

    fun react(m: Message, emoji: String) = launchCatching { engine.toggleReaction(m.id, emoji) }
    fun retry(m: Message) = launchCatching { engine.retry(m.id) }
    fun deleteForEveryone(m: Message) = launchCatching { engine.deleteForEveryone(m.id) }
    fun deleteForMe(m: Message) = launchCatching { engine.deleteForMe(m.id) }
    fun setDisappearing(seconds: Long) = launchCatching { engine.setDisappearing(conversationId, seconds) }
    fun setMuted(muted: Boolean) = launchCatching { chats.setMuted(conversationId, muted) }
    fun screenshot() = launchCatching { engine.screenshotTaken(conversationId) }

    fun setBackground(value: String?) = launchCatching { chats.setBackground(conversationId, value) }

    fun setBackgroundImage(uri: Uri) = launchCatching {
        val file = File(context.filesDir, "backgrounds").apply { mkdirs() }.let { File(it, "$conversationId.jpg".replace(':', '_')) }
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
        }
        chats.setBackground(conversationId, "image:${file.absolutePath}?v=${System.currentTimeMillis()}")
    }

    fun insert(text: String) = _composer.update {
        val gap = if (it.text.isEmpty() || it.text.endsWith(' ')) "" else " "
        it.copy(text = it.text + gap + text, textVersion = it.textVersion + 1)
    }

    fun poll(body: Body.Poll) = launchCatching { servers.post(conversationId, body) }
    fun sticker(name: String) = launchCatching { servers.post(conversationId, Body.Sticker(name, threadRootId)) }
    fun vote(m: Message, options: List<Int>) = launchCatching { servers.post(conversationId, Body.Vote(m.id, options.sorted())) }
    fun pin(m: Message, on: Boolean) = launchCatching { servers.post(conversationId, Body.Pin(m.id, on)) }

    fun canEdit(m: Message) = m.mine && !m.deleted && m.kind == MessageKind.TEXT

    private fun launchCatching(block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }.onFailure { _errors.send(it.message ?: "Something went wrong") }
        }
    }

    override fun onCleared() {
        if (engine.activeConversation == conversationId) engine.activeConversation = null
    }
}
