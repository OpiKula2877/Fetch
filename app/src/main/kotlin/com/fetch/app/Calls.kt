package com.fetch.app

import com.fetch.core.designsystem.tintOrNull
import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Rational
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.fetch.core.designsystem.BelowClock
import com.fetch.core.designsystem.putClockAway
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fetch.core.call.CallKind
import com.fetch.core.call.CallManager
import com.fetch.core.call.CallPhase
import com.fetch.core.call.CallRecord
import com.fetch.core.call.CallState
import com.fetch.core.data.IdentityRepository
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.designsystem.FetchTheme
import com.fetch.core.model.PresenceStatus
import com.fetch.feature.calls.CallScreen
import com.fetch.feature.calls.CallViewModel
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Ringtone and buzz for an incoming call, the way the phone is set: loud, only buzzing, or silent. */
class Ringer(private val context: Context) {
    private var player: MediaPlayer? = null
    private val vibrator = context.getSystemService(Vibrator::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    fun start() {
        stop()
        val mode = context.getSystemService(AudioManager::class.java).ringerMode
        if (mode == AudioManager.RINGER_MODE_SILENT) return
        @Suppress("DEPRECATION")
        vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 900), 0), attributes)
        if (mode != AudioManager.RINGER_MODE_NORMAL) return
        val uri = RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE) ?: return
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(attributes)
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
        }.getOrNull()
    }

    fun stop() {
        vibrator?.cancel()
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
    }
}

/** Shows calls outside the app's own screens: rings, puts up notifications and runs the call's service. */
@Singleton
class CallPresenter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val calls: CallManager,
    private val notifier: AndroidNotifier,
    private val settings: SettingsStore,
    private val identity: IdentityRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val ringer = Ringer(context)

    fun start() {
        scope.launch { calls.state.distinctUntilChangedBy { it?.call to it?.phase }.collect(::present) }
        scope.launch { calls.missed.collect(::missed) }
    }

    private val inForeground get() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private suspend fun present(s: CallState?) {
        if (s?.phase != CallPhase.INCOMING) {
            ringer.stop()
            notifier.manager.cancel(RINGING_ID)
        }
        when (s?.phase) {
            CallPhase.INCOMING -> ring(s)
            CallPhase.OUTGOING, CallPhase.CONNECTING, CallPhase.ACTIVE ->
                runCatching { ContextCompat.startForegroundService(context, Intent(context, CallService::class.java)) }
            CallPhase.ENDED, null -> context.stopService(Intent(context, CallService::class.java))
        }
    }

    private suspend fun ring(s: CallState) {
        val quiet = identity.identity.value?.profile?.status == PresenceStatus.DND
        if (inForeground) {
            if (!quiet) ringer.start()
            context.startActivity(CallActivity.intent(context))
            return
        }
        val channel = notifier.manager.getNotificationChannel(AndroidNotifier.CHANNEL_CALLS)
        val allowed = settings.current().notificationsEnabled && notifier.manager.areNotificationsEnabled() && channel?.importance != NotificationManager.IMPORTANCE_NONE
        // Without a notification there would be no way to answer, so it stays quiet and becomes a missed call.
        if (!allowed) return
        if (!quiet) ringer.start()
        notifier.manager.notify(RINGING_ID, incoming(s))
    }

    private fun incoming(s: CallState): Notification {
        val open = PendingIntent.getActivity(context, 21, CallActivity.intent(context), FLAGS)
        val answer = PendingIntent.getActivity(context, 22, CallActivity.intent(context).setAction(CallActivity.ANSWER), FLAGS)
        val decline = PendingIntent.getBroadcast(context, 23, Intent(context, CallActionReceiver::class.java).setAction(CallActionReceiver.DECLINE), FLAGS)
        return base(s, AndroidNotifier.CHANNEL_CALLS)
            .setContentText(
                when { s.kind == CallKind.GROUP -> "Group call · ${s.title}"; s.video -> "Incoming video call"; else -> "Incoming voice call" },
            )
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(person(s), decline, answer).setIsVideo(s.video))
            .build()
    }

    fun ongoing(s: CallState?): Notification {
        val open = PendingIntent.getActivity(context, 21, CallActivity.intent(context), FLAGS)
        val leave = PendingIntent.getBroadcast(context, 24, Intent(context, CallActionReceiver::class.java).setAction(CallActionReceiver.HANG_UP), FLAGS)
        val b = base(s, AndroidNotifier.CHANNEL_IN_CALL)
            .setContentText(if (s?.me?.screen == true) "You're sharing your screen" else if (s?.phase == CallPhase.ACTIVE) "In a call" else "Calling…")
            .setContentIntent(open)
            .setSilent(true)
        s?.connectedAt?.let { b.setWhen(it).setUsesChronometer(true).setShowWhen(true) }
        if (s != null) b.setStyle(NotificationCompat.CallStyle.forOngoingCall(person(s), leave))
        return b.build()
    }

    private fun base(s: CallState?, channel: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_stat_fetch)
        .setContentTitle(s?.let { if (it.phase == CallPhase.INCOMING) it.caller?.name ?: it.title else it.title } ?: "Fetch")
        .setCategory(NotificationCompat.CATEGORY_CALL)
        .setOngoing(true)

    private fun person(s: CallState): Person {
        val incoming = s.phase == CallPhase.INCOMING
        val picture = (if (incoming) s.caller?.avatar else s.avatar ?: s.people.singleOrNull()?.avatar)
            ?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
        return Person.Builder().setName((if (incoming) s.caller?.name else null) ?: s.title).setImportant(true)
            .apply { if (picture != null) setIcon(IconCompat.createWithBitmap(notifier.circle(picture))) }.build()
    }

    private suspend fun missed(r: CallRecord) {
        if (!settings.current().notificationsEnabled) return
        val n = NotificationCompat.Builder(context, AndroidNotifier.CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat_fetch)
            .setContentTitle(if (r.video) "Missed video call" else "Missed call")
            .setContentText(r.callerName.ifEmpty { "Someone" } + " called you")
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setWhen(r.startedAt).setShowWhen(true)
            .setContentIntent(notifier.openApp(r.conversationId))
            .setAutoCancel(true)
        // Tagged per chat, so opening the chat clears it.
        notifier.post(MISSED, r.conversationId.hashCode(), AndroidNotifier.CHATS, n)
    }

    companion object {
        const val RINGING_ID = 2
        const val ONGOING_ID = 3
        const val MISSED = "missed"
        private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    }
}

/** Decline and hang up, straight from the notification. */
@AndroidEntryPoint
class CallActionReceiver : BroadcastReceiver() {
    @Inject lateinit var calls: CallManager

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            runCatching { if (intent.action == DECLINE) calls.decline() else calls.hangUp() }
            pending.finish()
        }
    }

    companion object {
        const val DECLINE = "com.fetch.app.DECLINE"
        const val HANG_UP = "com.fetch.app.HANG_UP"
    }
}

/** Keeps microphone, camera and screen sharing alive while the call isn't on the screen. */
@AndroidEntryPoint
class CallService : LifecycleService() {
    @Inject lateinit var calls: CallManager
    @Inject lateinit var presenter: CallPresenter
    private var following = false
    /** Set once Android has let us share the screen; the type may not be claimed before. */
    private var sharing = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val permission = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_SCREEN, Intent::class.java) }
        if (permission != null) sharing = true
        val state = calls.state.value
        val up = claim(state)
        if (!calls.busy) { stopSelf(); return START_NOT_STICKY }
        if (permission != null) lifecycleScope.launch { if (up) calls.startScreen(permission) else sharing = false }
        if (!following) {
            following = true
            lifecycleScope.launch {
                calls.state.distinctUntilChangedBy { listOf(it?.phase, it?.me, it?.title) }.collect {
                    if (it == null || it.phase == CallPhase.ENDED) return@collect
                    if (it.me.screen) sharing = true else if (sharing && permission == null) sharing = false
                    claim(it)
                }
            }
        }
        return START_NOT_STICKY
    }

    /** Tells Android what we use right now. True if it agreed. */
    private fun claim(s: CallState?): Boolean {
        fun may(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
        var type = 0
        if (Build.VERSION.SDK_INT >= 30) {
            if (may(Manifest.permission.RECORD_AUDIO)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (s?.me?.camera == true && may(Manifest.permission.CAMERA)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }
        if (Build.VERSION.SDK_INT >= 29 && sharing) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        return runCatching { ServiceCompat.startForeground(this, CallPresenter.ONGOING_ID, presenter.ongoing(s), type) }
            .onFailure { android.util.Log.w("FetchCalls", "foreground service refused: ${it.message}") }.isSuccess
    }

    companion object {
        private const val EXTRA_SCREEN = "screen"
        /** [permission] is what the system's own dialog returned. */
        fun share(context: Context, permission: Intent) =
            ContextCompat.startForegroundService(context, Intent(context, CallService::class.java).putExtra(EXTRA_SCREEN, permission))
    }
}

/** The call's own window. It can lie over the lock screen and shrink into a floating picture. */
@AndroidEntryPoint
class CallActivity : FragmentActivity() {
    @Inject lateinit var settings: SettingsStore
    private val vm: CallViewModel by viewModels()
    private val small = mutableStateOf(false)

    private val askScreen = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) CallService.share(this, data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(AndroidColor.TRANSPARENT), SystemBarStyle.dark(AndroidColor.TRANSPARENT))
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.putClockAway()
        setContent {
            val s by settings.settings.collectAsStateWithLifecycle(initialValue = null)
            val now = s ?: return@setContent
            FetchTheme(Color(now.accent), now.accent2.tintOrNull(), now.tone, now.textScale / 100f, now.motion) {
                BelowClock { CallScreen(vm, small.value, onMinimize = ::minimize, onShareScreen = ::shareScreen) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.CREATED) {
                vm.state.first { it == null }
                finishAndRemoveTask()
            }
        }
        lifecycleScope.launch { vm.state.collect { if (Build.VERSION.SDK_INT >= 31 && it != null) setPictureInPictureParams(shape(it)) } }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (intent?.action != ANSWER) return
        val video = vm.state.value?.video == true
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            vm.accept(video && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
        } // otherwise the ringing screen is up and its button asks for the permission
    }

    private fun shareScreen() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val ask = if (Build.VERSION.SDK_INT >= 34) manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) else manager.createScreenCaptureIntent()
        askScreen.launch(ask)
    }

    private fun hasPicture(s: CallState) = s.live && (s.people.any { it.media.camera || it.media.screen })

    private fun shape(s: CallState): PictureInPictureParams = PictureInPictureParams.Builder().setAspectRatio(Rational(9, 16))
        .apply { if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(hasPicture(s)) }.build()

    private fun float(): Boolean {
        val s = vm.state.value ?: return false
        if (!hasPicture(s) || !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        return runCatching { enterPictureInPictureMode(shape(s)) }.getOrDefault(false)
    }

    /** Back to the chats: a call with a picture keeps floating, any other lives on in the bar on top. */
    private fun minimize() {
        val floating = float()
        startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        if (!floating) finish()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31) float()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        small.value = isInPictureInPictureMode
    }

    companion object {
        const val ANSWER = "com.fetch.app.ANSWER"
        fun intent(context: Context): Intent = Intent(context, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
