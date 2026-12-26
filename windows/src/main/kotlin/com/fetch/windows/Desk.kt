package com.fetch.windows

import com.fetch.core.common.bytesOnceFree
import com.fetch.core.common.takePlaceOf
import com.fetch.core.data.Notifier
import com.fetch.core.data.PlannedEvent
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What belongs to the window and not to any one account. */
@Serializable
data class DeskState(
    val accounts: List<String> = emptyList(),
    val current: String? = null,
    val x: Int? = null, val y: Int? = null, val width: Int = 1180, val height: Int = 760, val maximized: Boolean = false,
    /** The list of chats, and who is in the open one. Both can be closed, down to the chat alone. */
    val left: Boolean = true, val leftWidth: Int = 312,
    val right: Boolean = true, val rightWidth: Int = 272,
)

/** All accounts on this computer. Each of them stays connected, whichever is on screen. */
class Desk(val home: File, private val notifier: (String) -> Notifier, private val remind: (String, PlannedEvent, Long, Boolean) -> Unit = { _, _, _, _ -> }) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val file = File(home, "desk.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _state = MutableStateFlow(read())
    val state: StateFlow<DeskState> = _state.asStateFlow()

    private val _accounts = MutableStateFlow<List<Account>>(emptyList())
    val accounts: StateFlow<List<Account>> = _accounts.asStateFlow()
    private val _current = MutableStateFlow<Account?>(null)
    val current: StateFlow<Account?> = _current.asStateFlow()

    /** Everything unread in all accounts together. */
    val waiting: StateFlow<Int> = _accounts.flatMapLatest { all -> combine(all.map { it.waiting }) { it.sum() } }.stateIn(scope, SharingStarted.Eagerly, 0)

    /** The name of an account whose phone let go of this computer, until the user has read it. */
    val farewell = MutableStateFlow<String?>(null)

    /** Whether the window is in front. Only the account in it is being looked at. */
    private val inFront = MutableStateFlow(false)
    private var front by inFront::value
    /** Whether anybody may be watching what moves. */
    val watched: Flow<Boolean> = watched(inFront)
    val isFront: Boolean get() = front

    /** Whether the user is in any of Fetch's windows, a call's included. Only leaving all of them can lock the account. */
    private var near = false

    init {
        Computer.open(home)
        // Should the list get lost, the accounts themselves are still there.
        val ids = _state.value.accounts.ifEmpty { File(home, "accounts").list()?.toList().orEmpty() }.filter { File(folder(it), "vault.key").exists() }.ifEmpty { listOf(newId()) }
        _accounts.value = ids.map(::open)
        pick(_accounts.value.firstOrNull { it.id == _state.value.current } ?: _accounts.value.first())
        @OptIn(FlowPreview::class)
        scope.launch { _state.drop(1).debounce(300).collect { write(it) } }
    }

    private fun folder(id: String) = File(home, "accounts/$id")
    private fun newId() = UUID.randomUUID().toString().take(8)
    private fun open(id: String): Account = Account(id, folder(id), notifier(id)) { e, now, hide -> remind(id, e, now, hide) }.also { a ->
        // One mouth and two ears: whoever talks in one account is busy in all others.
        a.parts.calls.elsewhere = { _accounts.value.any { it.id != id && it.parts.calls.busy } }
        a.start()
        a.scope.launch {
            a.parts.guest.gone.first { it }
            val name = a.parts.identity.identity.value?.profile?.displayName.orEmpty()
            // On its own: erasing ends the account this runs in.
            scope.launch(Dispatchers.IO) { runCatching { a.parts.backup.wipeEverything() }; farewell.value = name; reopen(a) }
        }
    }


    private fun pick(a: Account) {
        val before = _current.value
        if (before !== a) {
            before?.takeIf { it in _accounts.value }?.let { if (front) it.shown(false); if (near) it.near(false) }
            _current.value = a
            if (front) a.shown(true)
            if (near) a.near(true)
        }
        _state.update { s -> s.copy(accounts = _accounts.value.map { it.id }, current = a.id) }
    }

    fun change(f: (DeskState) -> DeskState) = _state.update(f)

    fun front(on: Boolean) {
        if (front == on) return
        front = on
        _current.value?.shown(on)
    }

    fun near(on: Boolean) {
        if (near == on) return
        near = on
        _current.value?.near(on)
    }

    fun select(id: String) {
        val to = _accounts.value.firstOrNull { it.id == id } ?: return
        val from = _current.value
        pick(to)
        // One that was never finished leaves nothing behind.
        if (from != null && from !== to && !from.parts.identity.hasIdentity) drop(from)
    }

    /** A new, still empty account. Its first screen offers what it can become. */
    fun add(): Account {
        _accounts.value.firstOrNull { !it.parts.identity.hasIdentity }?.let { pick(it); return it }
        val a = open(newId())
        _accounts.update { it + a }
        pick(a)
        return a
    }

    /** After everything in an account was replaced or erased. An erased one goes away, unless it is the only one. */
    suspend fun reopen(a: Account) = withContext(Dispatchers.IO + NonCancellable) {
        val others = _accounts.value - a
        if (!a.parts.identity.hasIdentity && others.isNotEmpty()) { pick(others.first()); drop(a); return@withContext }
        a.leave()
        a.close()
        val again = open(a.id)
        _accounts.update { all -> all.map { if (it === a) again else it } }
        if (_current.value === a) { _current.value = again; if (front) again.shown(true); if (near) again.near(true) }
    }

    private fun drop(a: Account) {
        _accounts.update { it - a }
        _state.update { s -> s.copy(accounts = _accounts.value.map { it.id }) }
        scope.launch(Dispatchers.IO) {
            a.leave()
            a.close()
            // A file that an antivirus is reading right now can't be deleted yet.
            var tries = 0
            while (!a.folder.deleteRecursively() && tries++ < 30) delay(1_000)
        }
    }

    fun close() {
        write(_state.value)
        _accounts.value.forEach { it.close() }
    }

    private fun read(): DeskState = runCatching { json.decodeFromString(DeskState.serializer(), file.bytesOnceFree()!!.decodeToString()) }.getOrDefault(DeskState())

    @Synchronized
    private fun write(s: DeskState) {
        runCatching {
            home.mkdirs()
            val next = File(home, "desk.json.new")
            next.writeText(json.encodeToString(DeskState.serializer(), s))
            next.takePlaceOf(file)
        }
    }

    companion object {
        /** Trials keep away from the real accounts with `-Dfetch.home`. */
        fun home(): File = System.getProperty("fetch.home")?.let(::File) ?: File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "Fetch")
    }
}
