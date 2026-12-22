package com.fetch.app

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.fetch.core.call.CallManager
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.LockRepository
import com.fetch.core.data.ServerRepository
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.ConnectionMode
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
    @Inject lateinit var callPresenter: CallPresenter

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The intro plays once per process start; recreating the activity doesn't replay it. */
    var introPlayed = false

    override fun onCreate() {
        super.onCreate()
        notifier.createChannels()
        callPresenter.start()
        scope.launch {
            // Start (or restart) the connection whenever an identity exists and the mode changes.
            kotlinx.coroutines.flow.combine(
                identity.identity.map { it != null }.distinctUntilChanged(),
                settings.settings.map { it.connectionMode }.distinctUntilChanged(),
                servers.hosted,
            ) { has, mode, hosted -> has to effective(mode, hosted) }.distinctUntilChanged().collect { (has, mode) ->
                if (has) {
                    engine.start()
                    applyConnectionMode(mode)
                }
            }
        }
        // Null right after a start only means nothing is known yet: an alarm set earlier stays.
        scope.launch { servers.nextBotRun.drop(1).distinctUntilChanged().collect { BotAlarm.set(this@FetchApp, it) } }
        com.fetch.core.data.engine.EngineTrace.enabled = BuildConfig.DEBUG
        if (BuildConfig.DEBUG) scope.launch {
            engine.relayStatus.collect { st ->
                android.util.Log.d("FetchRelays", st.joinToString { "${it.url.removePrefix("wss://")}=${it.state}${it.lastError?.let { e -> "($e)" } ?: ""}" })
            }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                engine.setForeground(true)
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

    /** The alarm for a bot went off. If the process was gone, starting it already brings the connection back. */
    fun onBotAlarm() {
        onIdentityReady()
        scope.launch { servers.wakeBots() }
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
                runCatching { ContextCompat.startForegroundService(this, Intent(this, MessagingService::class.java)) }
            }
            ConnectionMode.ECONOMY -> {
                stopService(Intent(this, MessagingService::class.java))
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
