package com.fetch.windows

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.SAVED_STATE_REGISTRY_OWNER_KEY
import androidx.lifecycle.viewmodel.CreationExtras
import com.fetch.core.data.Notifier
import com.fetch.core.data.PlannedEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.reflect.KClass

/** One account on this computer, with its own folder, keys and connection. It works whether or not it is on screen. */
class Account(val id: String, val folder: File, notifier: Notifier, private val remind: (PlannedEvent, Long, Boolean) -> Unit = { _, _, _ -> }) {
    val context = Context(folder)
    val parts: AccountParts = DaggerAccountParts.factory().make(context, notifier)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val models = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T =
            parts.models.make(if (extras[SAVED_STATE_REGISTRY_OWNER_KEY] != null) extras.createSavedStateHandle() else SavedStateHandle()).all.getValue(modelClass.java).get() as T
    }

    /** For screens outside of the navigation, which can't get their arguments from it. */
    fun models(arguments: Map<String, Any?>) = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T =
            parts.models.make(SavedStateHandle(arguments)).all.getValue(modelClass.java).get() as T
    }

    /** Keeps what was open in this account while another one is on screen. */
    val screens = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }

    /** Everything that waits to be read here, for the switcher and the taskbar. */
    val waiting: StateFlow<Int> = combine(parts.chats.conversations(), parts.servers.attention, parts.calls.unseen) { chats, servers, calls ->
        chats.count { it.unread > 0 && !it.muted } + servers + calls
    }.stateIn(scope, SharingStarted.Eagerly, 0)

    private val remembered = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)
    private val reminding = Mutex()

    /** Connects as soon as there is somebody to connect as, and sees to everything that has its time. */
    fun start() {
        val p = parts
        // Before anything else: from then on a linked account knows that it is one.
        p.guest
        // It fetches the pictures of stories as they come.
        p.stories
        scope.launch { p.identity.identity.map { it != null }.distinctUntilChanged().collect { if (it) { p.engine.start(); p.files.start(); p.host.start(); p.guest.start() } } }
        scope.launch {
            p.servers.nextBotRun.drop(1).distinctUntilChanged().collectLatest { at ->
                if (at == null) return@collectLatest
                until(at)
                p.servers.wakeBots()
            }
        }
        scope.launch {
            p.later.next.collectLatest { at ->
                if (at == null) return@collectLatest
                until(at)
                // On its own: sending changes what is next, which would cancel this block halfway through.
                scope.launch { if (p.identity.hasIdentity) p.later.run() }
            }
        }
        scope.launch { p.stories.watchRun() }
        scope.launch {
            p.events.reminders.collectLatest { all ->
                while (true) {
                    speakUp(all)
                    val next = all.firstOrNull { it.first > System.currentTimeMillis() }?.first ?: return@collectLatest
                    until(next + 200)
                }
            }
        }
    }

    /** Waits by the clock on the wall, in short steps: a computer that slept wakes up late, not never. */
    private suspend fun until(at: Long) {
        while (true) {
            val left = at - System.currentTimeMillis()
            if (left <= 0) return
            delay(left.coerceAtMost(30_000))
        }
    }

    /** Speaks up once about everything that came due since the last look, unless it is long over. */
    private suspend fun speakUp(all: List<Pair<Long, PlannedEvent>>) = reminding.withLock {
        val s = parts.settings.current()
        val now = System.currentTimeMillis()
        val since = remembered.getLong("seen", now)
        remembered.edit().putLong("seen", now).apply()
        if (!s.notificationsEnabled) return@withLock
        all.filter { it.first in (since + 1)..now && it.second.event.at > now - 2 * 3_600_000 }.distinctBy { it.second.messageId }
            .forEach { (_, e) -> remind(e, now, !s.notificationPreview) }
    }

    /** Fetch's window came to the front with this account in it, or went away. */
    fun shown(on: Boolean) {
        val p = parts
        p.engine.setForeground(on)
        if (on) scope.launch {
            if (p.identity.hasIdentity) runCatching { p.engine.broadcastPresence(foreground = true) }
        } else {
            scope.launch { if (p.identity.hasIdentity) runCatching { p.engine.broadcastPresence(foreground = false) } }
        }
    }

    /** The user came to any of Fetch's windows, or left all of them. A call has a window of its own, and going there is not leaving. */
    fun near(on: Boolean) {
        val lock = parts.lock
        if (on) scope.launch { lock.onForeground(parts.settings.current().appLockDelaySeconds) } else lock.backgroundedAt = System.currentTimeMillis()
    }

    /** Whether the window shows it right now, and whether it should let go because the account is about to close. */
    val onScreen = MutableStateFlow(false)
    val leaving = MutableStateFlow(false)

    /** Closing it under a screen that is still drawn would take the window down with it. */
    suspend fun leave() {
        leaving.value = true
        withTimeoutOrNull(3_000) { onScreen.first { !it } }
    }

    fun close() {
        runCatching { screens.viewModelStore.clear() }
        scope.cancel()
        runCatching { parts.guest.close() }
        runCatching { parts.host.close() }
        runCatching { parts.engine.stop() }
        runCatching { parts.database.close() }
        context.close()
    }
}
