package com.fetch.feature.home

import com.fetch.core.call.CallManager
import android.content.Context
import android.os.PowerManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fetch.core.data.ChatRepository
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.LocalIdentity
import com.fetch.core.data.LockRepository
import com.fetch.core.data.ServerRepository
import com.fetch.core.data.ServerStatus
import com.fetch.core.data.ServerSummary
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.ConnectionMode
import com.fetch.core.model.ContactState
import com.fetch.core.model.Conversation
import com.fetch.core.model.PresenceStatus
import com.fetch.core.model.RelayState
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
import javax.inject.Inject

data class RelaySummary(val connected: Int, val total: Int)

data class HomeState(
    val conversations: List<Conversation> = emptyList(),
    val loaded: Boolean = false,
    val requests: Int = 0,
    val unreadChats: Int = 0,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val chats: ChatRepository,
    private val engine: MessagingEngine,
    private val identity: IdentityRepository,
    private val lock: LockRepository,
    private val settings: SettingsStore,
    servers: ServerRepository,
    calls: CallManager,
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

    /** Servers we're on, for the rail. */
    val servers: StateFlow<List<ServerSummary>> = servers.servers().map { l -> l.filter { it.status == ServerStatus.ACTIVE } }.state(emptyList())
    val serverAttention: StateFlow<Int> = servers.attention.state(0)
    val missedCalls: StateFlow<Int> = calls.unseen.state(0)

    val relays: StateFlow<RelaySummary> = engine.relayStatus.map { s ->
        RelaySummary(s.count { it.state == RelayState.CONNECTED }, s.size)
    }.state(RelaySummary(0, 0))

    val hasPin: Boolean get() = lock.hasPin

    private val _batteryHint = MutableStateFlow(false)
    val batteryHint: StateFlow<Boolean> = combine(_batteryHint, settings.settings) { show, s -> show && s.connectionMode == ConnectionMode.ALWAYS_ON }
        .state(false)

    fun refreshBatteryHint() {
        val pm = context.getSystemService(PowerManager::class.java)
        _batteryHint.value = pm != null && !pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun dismissBatteryHint() { _batteryHint.value = false }

    fun setPinned(id: String, pinned: Boolean) = viewModelScope.launch { chats.setPinned(id, pinned) }
    fun setMuted(id: String, muted: Boolean) = viewModelScope.launch { chats.setMuted(id, muted) }
    fun delete(id: String) = viewModelScope.launch { chats.deleteConversation(id) }

    fun setStatus(status: PresenceStatus) = viewModelScope.launch(Dispatchers.Default) {
        identity.setStatus(status)
        runCatching { engine.broadcastPresence(foreground = true) }
    }

    fun lockNow() = lock.lock()
}
