package com.fetch.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.fetch.core.call.CallManager
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.LockRepository
import com.fetch.core.data.ChatRepository
import com.fetch.core.data.EventRepository
import com.fetch.core.data.PlannedEvent
import com.fetch.core.data.UpdateRepository
import com.fetch.core.data.ScheduleRepository
import com.fetch.core.data.ServerRepository
import com.fetch.core.data.StoryRepository
import kotlinx.coroutines.flow.collectLatest
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.UpdateState
import com.fetch.core.model.ConnectionMode
import com.fetch.core.model.Conversation
import com.fetch.core.model.ConversationType
import com.fetch.core.protocol.Releases
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.system.exitProcess

@HiltAndroidApp
class FetchApp : Application() {
    @Inject lateinit var engine: MessagingEngine
    @Inject lateinit var identity: IdentityRepository
    @Inject lateinit var lock: LockRepository
    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var notifier: AndroidNotifier

    /** Holds the server engine; without it rooms wouldn't exist. */
    @Inject lateinit var servers: ServerRepository

    @Inject lateinit var calls: CallManager
    @Inject lateinit var files: com.fetch.core.call.FileShare
    @Inject lateinit var computers: com.fetch.core.link.LinkHost
    @Inject lateinit var later: ScheduleRepository
    @Inject lateinit var callPresenter: CallPresenter
    @Inject lateinit var events: EventRepository
    @Inject lateinit var chats: ChatRepository
    @Inject lateinit var updates: UpdateRepository

    /** Fetches the pictures of stories as they come. */
    @Inject lateinit var stories: StoryRepository
    @Inject lateinit var sharePeople: SharePeople

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The intro plays once per process start; recreating the activity doesn't replay it. */
    var introPlayed = false

    override fun onCreate() {
        super.onCreate()
        notifier.createChannels()
        callPresenter.start()
        computers.name = android.provider.Settings.Global.getString(contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: android.os.Build.MODEL
        scope.launch {
            // Start (or restart) the connection whenever an identity exists and the mode changes.
            kotlinx.coroutines.flow.combine(
                identity.identity.map { it != null }.distinctUntilChanged(),
                settings.settings.map { it.connectionMode }.distinctUntilChanged(),
                servers.hosted,
            ) { has, mode, hosted -> has to effective(mode, hosted) }.distinctUntilChanged().collect { (has, mode) ->
                if (has) {
                    engine.start()
                    files.start()
                    computers.start()
                    applyConnectionMode(mode)
                }
            }
        }
        engine.saves = true
        scope.launch { servers.hosted.collect { engine.hosting.value = it > 0 } }
        scope.launch { calls.state.map { it != null }.distinctUntilChanged().collect { engine.talking.value = it } }
        runCatching {
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = engine.network(network.toString())
                override fun onLost(network: Network) = engine.network(null)
            })
        }
        // Null right after a start only means nothing is known yet: an alarm set earlier stays.
        scope.launch { servers.nextBotRun.drop(1).distinctUntilChanged().collect { WakeAlarm.set(this@FetchApp, WakeAlarm.Kind.BOT, it) } }
        scope.launch {
            later.next.collectLatest { at ->
                WakeAlarm.set(this@FetchApp, WakeAlarm.Kind.LATER, at)
                if (at == null) return@collectLatest
                kotlinx.coroutines.delay((at - System.currentTimeMillis()).coerceAtLeast(0))
                // On its own: sending changes what is next, which would cancel this block halfway through.
                scope.launch { sendLater() }
            }
        }
        // Trial builds can be pointed at a test server; released ones only ever ask GitHub.
        if (BuildConfig.DEBUG) java.io.File(filesDir, "update-feed").takeIf { it.exists() }?.readText()?.trim()?.let { updates.feed = "$it/latest"; updates.home = "$it/" }
        scope.launch {
            identity.identity.first { it != null }
            // This timer stands still while the phone sleeps, so it never wakes the phone just to ask.
            while (true) { lookForUpdate(Releases.IN_BACKGROUND); kotlinx.coroutines.delay(3_600_000) }
        }
        scope.launch { updates.shown.collect(::askAboutUpdate) }
        // A look without a connection finds nothing out, so it is made up for as soon as there is one.
        scope.launch { engine.connected.collect { if (it) lookForUpdate(Releases.IN_BACKGROUND) } }
        scope.launch {
            events.reminders.collectLatest { all ->
                while (true) {
                    remind(all)
                    val next = all.firstOrNull { it.first > System.currentTimeMillis() }?.first
                    WakeAlarm.set(this@FetchApp, WakeAlarm.Kind.EVENT, next)
                    if (next == null) return@collectLatest
                    kotlinx.coroutines.delay((next - System.currentTimeMillis()).coerceAtLeast(0) + 200)
                }
            }
        }
        // The days are counted by the clock of the media server; the alarm goes by the one of the phone.
        scope.launch { stories.watchRun { at -> WakeAlarm.set(this@FetchApp, WakeAlarm.Kind.MOMENT, at?.let { it - stories.time() + System.currentTimeMillis() }) } }
        scope.launch {
            kotlinx.coroutines.flow.combine(chats.conversations(), settings.settings) { list, s -> list to (s.notificationPreview && !s.appLockEnabled) }.collectLatest { (list, open) ->
                // Many changes come at once; one drawing is enough.
                kotlinx.coroutines.delay(400)
                drawWidget(list, open)
            }
        }
        scope.launch { sharePeople.keep() }
        // The number on the icon goes by the notifications, so none may outlive its messages.
        scope.launch {
            kotlinx.coroutines.flow.combine(chats.conversations().map { l -> l.map { it.id to it.unread } }, servers.attention) { list, rooms -> list to rooms }.distinctUntilChanged().collectLatest {
                kotlinx.coroutines.delay(400)
                notifier.tidy(chats::waits)
            }
        }
        scope.launch {
            chats.contacts().map { l -> l.filter { it.state == com.fetch.core.model.ContactState.INCOMING_REQUEST }.mapTo(HashSet()) { it.id } }.distinctUntilChanged().collect { notifier.tidyRequests(it) }
        }
        scope.launch { calls.unseen.collect { if (it == 0) notifier.cancelMissed() } }
        com.fetch.core.data.engine.EngineTrace.enabled = BuildConfig.DEBUG
        if (BuildConfig.DEBUG) scope.launch {
            engine.relayStatus.collect { st ->
                android.util.Log.d("FetchRelays", st.joinToString { "${it.url.removePrefix("wss://")}=${it.state}${it.lastError?.let { e -> "($e)" } ?: ""}" })
            }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                engine.setForeground(true)
                notifier.cancelUpdate()
                if (identity.hasIdentity) scope.launch { lookForUpdate(Releases.WHEN_OPENED) }
                scope.launch {
                    val s = settings.current()
                    lock.onForeground(s.appLockDelaySeconds)
                    if (identity.hasIdentity) {
                        engine.start()
                        runCatching { engine.broadcastPresence(foreground = true) }
                    }
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                lock.backgroundedAt = System.currentTimeMillis()
                engine.setForeground(false)
                sharePeople.again()
                scope.launch {
                    if (!identity.hasIdentity) return@launch
                    runCatching { engine.broadcastPresence(foreground = false) }
                    if (connectionMode() == ConnectionMode.ECONOMY) {
                        kotlinx.coroutines.delay(5_000) // let the presence and receipts leave first
                        // A call needs the connection for its signals. It is closed once the call is over.
                        calls.state.first { it == null }
                        if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) engine.stop()
                    }
                }
            }
        })
    }

    /** Something is due. If the process was gone, starting it already brings the connection back. */
    fun onAlarm(kind: WakeAlarm.Kind) {
        if (kind == WakeAlarm.Kind.TEND) return tend()
        onIdentityReady()
        scope.launch {
            when (kind) {
                WakeAlarm.Kind.TEND -> Unit
                WakeAlarm.Kind.BOT -> servers.wakeBots()
                WakeAlarm.Kind.LATER -> sendLater()
                WakeAlarm.Kind.EVENT -> remind(events.reminders.first())
                WakeAlarm.Kind.MOMENT -> stories.remind()
            }
        }
    }

    /** Every now and then the phone looks whether the connections still stand, and stays awake only as long as that takes. */
    private fun tend() {
        val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fetch:tend").apply { acquire(WakeAlarm.AWAKE) }
        scope.launch {
            try {
                if (!identity.hasIdentity || connectionMode() == ConnectionMode.ECONOMY) return@launch
                WakeAlarm.set(this@FetchApp, WakeAlarm.Kind.TEND, System.currentTimeMillis() + WakeAlarm.TEND_EVERY)
                engine.start()
                engine.tend()
            } finally { runCatching { awake.release() } }
        }
    }

    private val remembered by lazy { getSharedPreferences("reminders", MODE_PRIVATE) }
    private val reminding = Mutex()

    /** Speaks up once about everything that came due since the last look, unless it is long over. */
    private suspend fun remind(all: List<Pair<Long, PlannedEvent>>) = reminding.withLock {
        val s = settings.current()
        val now = System.currentTimeMillis()
        val since = remembered.getLong("seen", now)
        remembered.edit().putLong("seen", now).apply()
        if (!s.notificationsEnabled) return@withLock
        all.filter { it.first in (since + 1)..now && it.second.event.at > now - 2 * 3_600_000 }.distinctBy { it.second.messageId }
            .forEach { (_, e) -> notifier.event(e, now, secret = !s.notificationPreview) }
    }

    /** Looks for a newer version unless the last look is fresh, and loads it. Nobody hears of it before it is ready. */
    suspend fun lookForUpdate(atLeast: Long) = updates.check(now = false, atLeast)

    /** The question about an update that lies here ready. Inside the app a card asks, outside a notification. */
    private suspend fun askAboutUpdate(s: UpdateState?) {
        val r = (s as? UpdateState.Ready)?.release ?: return
        if (!updates.untold(r) || !settings.current().notificationsEnabled || !notifier.manager.areNotificationsEnabled()) return
        if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        updates.told(r)
        notifier.available()
    }

    /** A new version has just taken over. The old one was on screen a moment ago, so say where it went. */
    fun onUpdated() {
        // Opened straight from the installer: there is nothing left to say.
        if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        notifier.updated(updates.installed)
    }

    fun refreshWidget() {
        scope.launch { val s = settings.current(); drawWidget(chats.conversations().first(), s.notificationPreview && !s.appLockEnabled) }
    }

    private fun drawWidget(list: List<Conversation>, open: Boolean) {
        if (!ChatsWidget.placed(this)) return
        ChatsWidget.draw(this, notifier, list.filterNot { it.muted }.sumOf { it.unread }, if (open) list.filter { it.type != ConversationType.SELF }.take(5) else null)
    }

    private suspend fun sendLater() {
        if (!identity.hasIdentity) return
        engine.start()
        later.run()
        // In economy mode nothing else would keep the connection until the message has left.
        kotlinx.coroutines.delay(WakeAlarm.AWAKE - 5_000)
        if (connectionMode() == ConnectionMode.ECONOMY && calls.state.value == null && !ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) engine.stop()
    }

    /** Called once an identity exists (after onboarding or restore). */
    fun onIdentityReady() {
        if (!identity.hasIdentity) return
        scope.launch { applyConnectionMode(connectionMode()) }
    }

    /** What the user picked, except that a phone hosting a server has to stay online for its members. */
    suspend fun connectionMode(): ConnectionMode = effective(settings.current().connectionMode, servers.hosted.first())

    private fun effective(mode: ConnectionMode, hosted: Int) = if (hosted > 0) ConnectionMode.ALWAYS_ON else mode

    private fun applyConnectionMode(mode: ConnectionMode) {
        when (mode) {
            ConnectionMode.ALWAYS_ON -> {
                SyncWorker.cancel(this)
                WakeAlarm.set(this, WakeAlarm.Kind.TEND, System.currentTimeMillis() + WakeAlarm.TEND_EVERY)
                runCatching { ContextCompat.startForegroundService(this, Intent(this, MessagingService::class.java)) }
            }
            ConnectionMode.ECONOMY -> {
                stopService(Intent(this, MessagingService::class.java))
                WakeAlarm.set(this, WakeAlarm.Kind.TEND, null)
                SyncWorker.schedule(this)
            }
        }
    }

    companion object {
        /** Restarts the whole process, used after a restore or a wipe so every singleton starts clean. */
        fun restart(context: Context) {
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
            val restart = Intent.makeRestartActivityTask(launch.component)
            context.startActivity(restart)
            exitProcess(0)
        }
    }
}
