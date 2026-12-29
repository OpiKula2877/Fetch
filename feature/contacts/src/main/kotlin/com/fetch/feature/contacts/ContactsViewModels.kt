package com.fetch.feature.contacts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fetch.core.data.ChatRepository
import com.fetch.core.data.ConversationDetail
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.LocalIdentity
import com.fetch.core.data.StoryRepository
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.protocol.StreakW
import com.fetch.core.protocol.Streaks
import com.fetch.core.model.Contact
import com.fetch.core.model.ContactState
import com.fetch.core.model.GroupMember
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

private fun <T> kotlinx.coroutines.flow.Flow<T>.state(vm: ViewModel, initial: T) =
    stateIn(vm.viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

data class ContactsLists(
    val incoming: List<Contact> = emptyList(),
    val outgoing: List<Contact> = emptyList(),
    val accepted: List<Contact> = emptyList(),
    val blocked: List<Contact> = emptyList(),
    val loaded: Boolean = false,
)

@HiltViewModel
class ContactsViewModel @Inject constructor(
    chats: ChatRepository,
    private val engine: MessagingEngine,
) : ViewModel() {
    val lists: StateFlow<ContactsLists> = chats.contacts().map { all ->
        ContactsLists(
            incoming = all.filter { it.state == ContactState.INCOMING_REQUEST }.sortedByDescending { it.addedAt },
            outgoing = all.filter { it.state == ContactState.OUTGOING_REQUEST }.sortedByDescending { it.addedAt },
            accepted = all.filter { it.state == ContactState.ACCEPTED }.sortedBy { it.displayName.lowercase() },
            blocked = all.filter { it.state == ContactState.BLOCKED },
            loaded = true,
        )
    }.state(this, ContactsLists())

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    /** Those on screen need no notification. One that has only just come gets its own a moment after it is in the list. */
    fun sawRequests() { lists.value.incoming.map { it.id }.let { ids -> if (ids.isNotEmpty()) viewModelScope.launch { delay(300); engine.sawRequests(ids) } } }
    fun accept(id: String) = act { engine.acceptContact(id) }
    fun decline(id: String) = act { engine.declineContact(id) }
    fun block(id: String) = act { engine.blockContact(id) }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }.onFailure { _messages.send(it.message ?: "Something went wrong") }
        }
    }
}

data class AddContactState(
    val code: String = "",
    val password: String = "",
    val sending: Boolean = false,
    val error: String? = null,
    val sent: Boolean = false,
)

@HiltViewModel
class AddContactViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val engine: MessagingEngine,
) : ViewModel() {
    private val _state = MutableStateFlow(AddContactState())
    val state = _state.asStateFlow()

    init {
        savedState.get<String>("scan")?.let(::applyScan)
    }

    fun setCode(v: String) {
        // Pasting a full QR payload fills both fields at once.
        if (v.contains('#')) applyScan(v) else _state.update { it.copy(code = v.trim(), error = null) }
    }

    fun setPassword(v: String) = _state.update { it.copy(password = v.lowercase().filter { ch -> ch.isLetterOrDigit() || ch == '-' }, error = null) }

    fun applyScan(payload: String) = _state.update {
        it.copy(code = payload.substringBefore('#').trim(), password = payload.substringAfter('#', "").trim().ifEmpty { it.password }, error = null)
    }

    fun send() {
        val s = _state.value
        if (s.code.isBlank()) return _state.update { it.copy(error = "Paste or scan their code") }
        _state.update { it.copy(sending = true, error = null) }
        viewModelScope.launch {
            val r = runCatching { withContext(Dispatchers.Default) { engine.sendContactRequest(s.code, s.password) } }
            _state.update {
                if (r.isSuccess) it.copy(sending = false, sent = true)
                else it.copy(sending = false, error = friendly(r.exceptionOrNull()))
            }
        }
    }

    private fun friendly(e: Throwable?): String = when {
        e == null -> "Something went wrong"
        e is IllegalArgumentException -> "That code doesn't look right. Check it and try again."
        else -> e.message ?: "Something went wrong"
    }
}

@HiltViewModel
class MyCodeViewModel @Inject constructor(private val identity: IdentityRepository) : ViewModel() {
    val me: StateFlow<LocalIdentity?> = identity.identity
    fun regenerate() {
        viewModelScope.launch(Dispatchers.Default) { identity.regeneratePassword(); identity.passwordKey() }
    }
}

@HiltViewModel
class ContactDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val chats: ChatRepository,
    private val engine: MessagingEngine,
    private val stories: StoryRepository,
) : ViewModel() {
    private val id: String = checkNotNull(savedState["contactId"])
    /** Their days with a photo. Null if they never took part. */
    val run: StateFlow<StreakW?> = stories.run(id).state(this, null)
    fun current(s: StreakW): Int = stories.today().let { Streaks.current(s, it.number, it.hour) }
    val contact: StateFlow<Contact?> = chats.contact(id).state(this, null)
    private val _opened = Channel<String>(Channel.BUFFERED)
    val opened = _opened.receiveAsFlow()

    fun setNickname(name: String) = viewModelScope.launch { chats.setNickname(id, name) }
    fun setVerified(v: Boolean) = viewModelScope.launch { engine.setVerified(id, v) }
    fun block() = viewModelScope.launch { engine.blockContact(id) }
    fun accept() = viewModelScope.launch { runCatching { engine.acceptContact(id) } }
    fun message() = viewModelScope.launch { runCatching { engine.openDirect(id) }.onSuccess { _opened.send(it) } }
}

data class PickState(
    val contacts: List<Contact> = emptyList(),
    val selected: Set<String> = emptySet(),
    val title: String = "",
    val busy: Boolean = false,
    val error: String? = null,
)

/** Picking people: for a new chat, a new group, or adding to an existing group. */
@HiltViewModel
class PickContactsViewModel @Inject constructor(
    savedState: SavedStateHandle,
    chats: ChatRepository,
    private val engine: MessagingEngine,
) : ViewModel() {
    val groupId: String? = savedState["groupId"]
    private val local = MutableStateFlow(PickState())
    private val existing = if (groupId != null) chats.members(groupId).map { m -> m.map { it.id }.toSet() } else kotlinx.coroutines.flow.flowOf(emptySet())
    val state: StateFlow<PickState> = combine(local, chats.contacts(), existing) { l, all, ex ->
        l.copy(contacts = all.filter { it.state == ContactState.ACCEPTED && it.id !in ex }.sortedBy { it.displayName.lowercase() })
    }.state(this, PickState())

    private val _done = Channel<String>(Channel.BUFFERED)
    val done = _done.receiveAsFlow()

    fun toggle(id: String) = local.update { s -> s.copy(selected = if (id in s.selected) s.selected - id else s.selected + id, error = null) }
    fun setTitle(t: String) = local.update { it.copy(title = t.take(64), error = null) }

    fun openDirect(id: String) = run { engine.openDirect(id) }

    fun createGroup() = run {
        val s = local.value
        engine.createGroup(s.title, s.selected.toList())
    }

    fun addToGroup() = run {
        val g = groupId ?: error("no group")
        engine.addMembers(g, local.value.selected.toList())
        g
    }

    private fun run(block: suspend () -> String) {
        local.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { local.update { s -> s.copy(busy = false) }; _done.send(it) }
                .onFailure { e -> local.update { s -> s.copy(busy = false, error = e.message ?: "Something went wrong") } }
        }
    }
}

@HiltViewModel
class GroupInfoViewModel @Inject constructor(
    savedState: SavedStateHandle,
    chats: ChatRepository,
    private val engine: MessagingEngine,
    identity: IdentityRepository,
) : ViewModel() {
    val groupId: String = checkNotNull(savedState["groupId"])
    val myId: String = identity.identity.value?.id ?: ""
    val detail: StateFlow<ConversationDetail?> = chats.conversation(groupId).state(this, null)
    val members: StateFlow<List<GroupMember>> = chats.members(groupId).state(this, emptyList())
    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    fun rename(t: String) = act { engine.renameGroup(groupId, t) }
    fun remove(id: String) = act { engine.removeMember(groupId, id) }
    fun setAdmin(id: String, admin: Boolean) = act { engine.setAdmin(groupId, id, admin) }
    fun leave() = act { engine.leaveGroup(groupId) }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch { runCatching { block() }.onFailure { _messages.send(it.message ?: "Something went wrong") } }
    }
}
