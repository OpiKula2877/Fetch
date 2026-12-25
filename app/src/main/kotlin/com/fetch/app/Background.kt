package com.fetch.app

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.fetch.core.call.CallManager
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.ServerRepository
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.model.ConnectionMode
import com.fetch.core.model.RelayState
import com.fetch.core.protocol.Releases
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Keeps the relay connection alive while the app is in the background, so messages
 * arrive without any push server. The notification shows live relay health.
 */
@AndroidEntryPoint
class MessagingService : LifecycleService() {
    @Inject lateinit var engine: MessagingEngine
    @Inject lateinit var notifier: AndroidNotifier
    @Inject lateinit var servers: ServerRepository

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, build(0, 0, 0), type) }
            .onFailure { stopSelf(); return START_NOT_STICKY }
        engine.start()
        lifecycleScope.launch {
            // How many of them rest right now is nothing to redraw a notification for.
            combine(engine.relayStatus, servers.hosted) { s, hosted -> Triple(s.count { it.state == RelayState.CONNECTED }.coerceAtMost(1), s.size, hosted) }
                .distinctUntilChanged()
                .collect { (up, total, hosted) -> notifier.manager.notify(NOTIFICATION_ID, build(up, total, hosted)) }
        }
        return START_STICKY
    }

    private fun build(up: Int, total: Int, hosted: Int): Notification =
        NotificationCompat.Builder(this, AndroidNotifier.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_fetch)
            .setContentTitle(if (up > 0) "Connected" else "Connecting…")
            .setContentText(
                when {
                    total == 0 -> "Opening sealed inbox"
                    hosted > 0 -> "Hosting $hosted ${if (hosted == 1) "server" else "servers"}"
                    else -> "Listening for sealed messages"
                },
            )
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(notifier.openApp(null))
            .build()

    companion object {
        const val NOTIFICATION_ID = 1
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WorkerEntryPoint {
    fun engine(): MessagingEngine
    fun calls(): CallManager
    fun identity(): IdentityRepository
}

/** Economy mode: wake up every ~15 minutes, collect what's waiting, flush the outbox, sleep. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = coroutineScope {
        val ep = EntryPointAccessors.fromApplication(applicationContext, WorkerEntryPoint::class.java)
        if (!ep.identity().hasIdentity) return@coroutineScope Result.success()
        val engine = ep.engine()
        engine.start()
        withTimeoutOrNull(20_000) { engine.connected.first { it } }
        // The phone is awake and online anyway. Most of the time this finds the last look fresh enough and asks nobody.
        // A newer version is loaded meanwhile. That may take longer than the messages do.
        val look = (applicationContext as? FetchApp)?.let { launch { it.lookForUpdate(Releases.IN_BACKGROUND) } }
        delay(15_000)
        val foreground = androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        // Somebody may have called just while we looked.
        ep.calls().state.first { it == null }
        if (!foreground && (applicationContext as? FetchApp)?.connectionMode() == ConnectionMode.ECONOMY) engine.stop()
        // Android gives a worker ten minutes. What is missing then is loaded next time.
        withTimeoutOrNull(8 * 60_000L) { look?.join() }
        look?.cancel()
        Result.success()
    }

    companion object {
        private const val NAME = "fetch-sync"
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).build(),
            )
        }
        fun cancel(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }
}

/** Brings the connection back after a reboot or an update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // FetchApp.onCreate applies the connection mode, which starts the service or schedules sync.
        (context.applicationContext as? FetchApp)?.onIdentityReady()
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) (context.applicationContext as? FetchApp)?.onUpdated()
    }
}

/**
 * Sleeping phones stop their timers. An alarm wakes this one when something is due: a bot on a server
 * it hosts, a message written for later. A message set for nine comes at nine.
 */
object WakeAlarm {
    enum class Kind { BOT, LATER, EVENT, TEND, MOMENT }

    /** Long enough to reconnect after a deep sleep and hand the message to the relays. */
    const val AWAKE = 30_000L

    /** The phone may put this one off and wake for several apps at once. */
    const val TEND_EVERY = 15 * 60_000L

    fun set(context: Context, kind: Kind, at: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(
            context, kind.ordinal, Intent(context, WakeReceiver::class.java).setAction(kind.name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (at == null) return alarms.cancel(intent)
        if (kind != Kind.TEND && (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms())) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
    }

    fun stayAwake(context: Context) {
        context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fetch:wake").acquire(AWAKE)
    }
}

class WakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val kind = WakeAlarm.Kind.entries.firstOrNull { it.name == intent.action } ?: return
        // That one lets the phone sleep again as soon as it is done.
        if (kind != WakeAlarm.Kind.TEND) WakeAlarm.stayAwake(context)
        (context.applicationContext as? FetchApp)?.onAlarm(kind)
    }
}
