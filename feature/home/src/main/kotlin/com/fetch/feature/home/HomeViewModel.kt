package com.fetch.feature.home

import com.fetch.core.call.CallManager
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fetch.core.data.ChatRepository
import com.fetch.core.data.FoundMessage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.LocalIdentity
import com.fetch.core.data.LockRepository
import com.fetch.core.data.ServerRepository
import com.fetch.core.data.ServerStatus
import com.fetch.core.data.ServerSummary
import com.fetch.core.data.UpdateRepository
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.ConnectionMode
import com.fetch.core.model.ContactState
import com.fetch.core.model.Conversation
import com.fetch.core.model.PresenceStatus
import com.fetch.core.model.RelayState
import com.fetch.core.model.Release
import com.fetch.core.model.UpdateState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class RelaySummary(val connected: Int, val total: Int)

data class HomeState(
    val conversations: List<Conversation> = emptyList(),
    val loaded: Boolean = false,
    val requests: Int = 0,
    val unreadChats: Int = 0,
)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val chats: ChatRepository,
    private val engine: MessagingEngine,
    private val identity: IdentityRepository,
    private val lock: LockRepository,
    private val settings: SettingsStore,
    private val serverList: ServerRepository,
    calls: CallManager,
    private val updates: UpdateRepository,
) : ViewModel() {
    private fun <T> Flow<T>.state(initial: T) = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    val me: StateFlow<LocalIdentity?> = identity.identity

    val state: StateFlow<HomeState> = combine(chats.conversations(), engine.typing, chats.contacts()) { list, typing, contacts ->
        val withTyping = list.map { c -> typing[c.id]?.takeIf { it.isNotEmpty() }?.let { c.copy(typing = it) } ?: c }
        HomeState(
            conversations = withTyping.sortedWith(compareByDescending<Conversation> { it.pinned }.thenByDescending { it.lastMessageAt }),
            loaded = true,
            requests = contacts.count { it.state == ContactState.INCOMING_REQUEST },
            unreadChats = list.count { it.unread > 0 && !it.muted },
        )
    }.state(HomeState())

    /** A newer version, unless it was left for later. */
    val update: StateFlow<UpdateState> = combine(updates.state, updates.later) { s, later -> if (s is UpdateState.Ready && s.release.version == later || s is UpdateState.Failed && (s.release == null || s.release?.version == later)) UpdateState.Current() else s }.state(UpdateState.Current())
    fun later(r: Release) = updates.leaveForLater(r.version)
    fun askAgain() = updates.ask()
    fun install(r: Release) { viewModelScope.launch { updates.install(r) } }

    /** Servers we're on, for the strip at the left of a computer. */
    val servers: StateFlow<List<ServerSummary>> = serverList.servers().map { l -> l.filter { it.status == ServerStatus.ACTIVE } }.state(emptyList())
    val serverAttention: StateFlow<Int> = serverList.attention.state(0)
    val missedCalls: StateFlow<Int> = calls.unseen.state(0)

    val relays: StateFlow<RelaySummary> = engine.relayStatus.map { s ->
        RelaySummary(s.count { it.state == RelayState.CONNECTED }, s.size)
    }.state(RelaySummary(0, 0))

    val hasPin: Boolean get() = lock.hasPin

    private val _batteryHint = MutableStateFlow(false)
    val batteryHint: StateFlow<Boolean> = combine(_batteryHint, settings.settings) { show, s -> show && s.connectionMode == ConnectionMode.ALWAYS_ON }
        .state(false)

    fun refreshBatteryHint() {
        _batteryHint.value = putToSleep(context)
    }

    fun dismissBatteryHint() { _batteryHint.value = false }

    fun setPinned(id: String, pinned: Boolean) = viewModelScope.launch { chats.setPinned(id, pinned) }
    fun removeServer(id: String, onProblem: (String) -> Unit, onDone: () -> Unit = {}) = viewModelScope.launch {
        runCatching { withContext(Dispatchers.IO) { serverList.forget(id) } }.onSuccess { onDone() }.onFailure { onProblem(it.message ?: "Something went wrong") }
    }
    fun pauseServer(id: String, off: Boolean, onProblem: (String) -> Unit) = viewModelScope.launch {
        runCatching { withContext(Dispatchers.IO) { serverList.pause(id, off) } }.onFailure { onProblem(it.message ?: "Something went wrong") }
    }
    fun setMuted(id: String, muted: Boolean) = viewModelScope.launch { chats.setMuted(id, muted) }
    fun delete(id: String) = viewModelScope.launch { chats.deleteConversation(id) }

    fun setStatus(status: PresenceStatus) = viewModelScope.launch(Dispatchers.Default) {
        identity.setStatus(status)
        runCatching { engine.broadcastPresence(foreground = true) }
    }

    private val query = MutableStateFlow("")
    /** Messages found for what is typed into the search field. */
    val found: StateFlow<List<FoundMessage>> = query.debounce(200).mapLatest { chats.search(it).take(60) }.state(emptyList())
    fun search(text: String) { query.value = text }

    suspend fun openSaved(): String = engine.openSaved()

    fun lockNow() = lock.lock()
}
