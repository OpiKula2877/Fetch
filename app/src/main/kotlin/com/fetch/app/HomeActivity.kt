package com.fetch.app

import com.fetch.core.designsystem.SceneHost
import com.fetch.core.designsystem.tintOrNull
import androidx.compose.runtime.LaunchedEffect
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.clearAndSetSemantics
import android.os.Build
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import com.fetch.core.call.CallManager
import com.fetch.core.call.CallPhase
import com.fetch.feature.calls.CallBar
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.ServerRepository
import com.fetch.core.data.Wanted
import com.fetch.core.protocol.RoomKind
import kotlinx.coroutines.flow.first
import com.fetch.core.data.LockRepository
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchTheme
import com.fetch.core.designsystem.Grain
import com.fetch.core.designsystem.BelowClock
import com.fetch.core.designsystem.LocalLocked
import com.fetch.core.designsystem.belowCamera
import com.fetch.core.designsystem.putClockAway
import com.fetch.core.designsystem.scanlines
import com.fetch.core.model.AppSettings
import com.fetch.feature.conversation.Incoming
import com.fetch.feature.conversation.ShareSheet
import com.fetch.feature.conversation.Shared
import com.fetch.feature.conversation.Target
import com.fetch.feature.intro.IntroScreen
import com.fetch.feature.lock.LockScreen
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class HomeActivity : FragmentActivity() {
    @Inject lateinit var settingsStore: SettingsStore
    @Inject lateinit var identity: IdentityRepository
    @Inject lateinit var lock: LockRepository
    @Inject lateinit var calls: CallManager
    @Inject lateinit var servers: ServerRepository
    @Inject lateinit var stories: com.fetch.core.data.StoryRepository

    @Inject lateinit var notifier: AndroidNotifier
    @Inject lateinit var incoming: Incoming
    @Inject lateinit var sharePeople: SharePeople

    /** Where a tapped notification leads. */
    private val pendingConversation = MutableStateFlow<ChatGoal?>(null)
    private val pendingServer = MutableStateFlow<String?>(null)
    private val pendingUpdate = MutableStateFlow(false)
    private val pendingRequests = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // Only for a fresh start: a recreated activity still carries the old intent.
        if (savedInstanceState == null) { stories.wanted.value = null; intent?.let(::follow) }
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { incoming.problems.collect(::say) } }
        val app = application as FetchApp
        window.putClockAway()
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        if (!app.introPlayed) {
            // The intro owns the whole screen from its very first frame.
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        setContent {
            val settings by settingsStore.settings.collectAsStateWithLifecycle(initialValue = null)
            val locked by lock.locked.collectAsStateWithLifecycle()
            val me by identity.identity.collectAsStateWithLifecycle()
            // Animations switched off for the whole phone are off here too.
            val animated = remember { android.animation.ValueAnimator.areAnimatorsEnabled() }
            var introDone by rememberSaveable { mutableStateOf(app.introPlayed) }
            var previewIntro by remember { mutableStateOf(false) }
            LaunchedEffect(introDone) { if (introDone) { bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT; bars.show(WindowInsetsCompat.Type.navigationBars()) } }
            val saving = savesPower()
            val s = settings ?: return@setContent
            FetchTheme(Color(s.accent), s.accent2.tintOrNull(), s.tone, s.textScale / 100f, s.motion && animated) {
                val covered = (locked && me != null) || !introDone
                BelowClock { SceneHost(s.scene, s.sceneStrength, s.sceneSpeed, s.sceneTinted, s.plate, running = animated && !covered && !saving, Modifier.fillMaxSize().background(Color.Black)) {
                    // Behind the lock nothing may be read out: TalkBack and other accessibility services
                    // would otherwise see the chats under the lock screen.
                    Box(if (covered) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) {
                    val call by calls.state.collectAsStateWithLifecycle()
                    val calling = me != null && call?.let { it.phase != CallPhase.ENDED } == true
                    Column(Modifier.fillMaxSize()) {
                    // The bar stands where the status bar's space was, so the screens below must not leave it again.
                    AnimatedVisibility(calling) { CallBar(onOpen = ::openCall, Modifier.background(Fetch.colors.bg).belowCamera()) }
                    Box(Modifier.weight(1f).then(if (calling) Modifier.consumeWindowInsets(WindowInsets.statusBars.union(WindowInsets.displayCutout.only(WindowInsetsSides.Top))) else Modifier)) {
                    CompositionLocalProvider(LocalLocked provides (locked && me != null)) {
                    FetchNavHost(
                        hasIdentity = me != null,
                        pendingConversation = pendingConversation,
                        pendingServer = pendingServer,
                        pendingUpdate = pendingUpdate,
                        pendingRequests = pendingRequests,
                        pendingStory = stories.wanted,
                        isForum = ::isForum,
                        onIdentityReady = app::onIdentityReady,
                        onRestart = { FetchApp.restart(this@HomeActivity) },
                        onPreviewIntro = { previewIntro = true },
                        onOpenCall = ::openCall,
                        onUpdate = { app.updates.install() },
                    )
                    val shared by incoming.waiting.collectAsStateWithLifecycle()
                    shared?.takeIf { me != null && introDone }?.let { given ->
                        ShareSheet(given, incoming.targets, incoming::glance, onSend = { to, words -> pass(given, to, words) }, onDismiss = incoming::drop)
                    }
                    }
                    }
                    }
                    }
                    Effects(s)
                    AnimatedVisibility(locked && me != null && introDone, enter = fadeIn(tween(120)), exit = fadeOut(tween(220))) {
                        LockScreen(onWiped = { FetchApp.restart(this@HomeActivity) })
                    }
                    if (obscured.value) PrivacyCover()
                    if (!introDone) {
                        IntroScreen(s.introLength, s.introSound, s.introVibration, onFinished = { introDone = true; app.introPlayed = true })
                    }
                    if (previewIntro) {
                        IntroScreen(
                            if (s.introLength == com.fetch.core.model.IntroLength.OFF) com.fetch.core.model.IntroLength.FULL else s.introLength,
                            s.introSound,
                            s.introVibration,
                            onFinished = { previewIntro = false },
                        )
                    }
                } }
            }
        }
    }

    /** A forum room has a screen of its own, also when a notification opens it. */
    private suspend fun isForum(conversationId: String): Boolean {
        val server = Routes.serverOf(conversationId) ?: return false
        return servers.server(server).first()?.rooms?.firstOrNull { it.conversationId == conversationId }?.room?.kind == RoomKind.FORUM
    }

    private fun openCall() = startActivity(CallActivity.intent(this))

    /** True while paused with a PIN set: the app switcher's live tile shows a cover instead of chats. */
    private val obscured = mutableStateOf(false)

    override fun onPause() {
        super.onPause()
        obscured.value = lock.hasPin
    }

    override fun onResume() {
        super.onResume()
        obscured.value = false
        notifier.settle()
        // With a PIN set, the app switcher shows a blank card instead of the last chat. Screenshots still work:
        // the people in a chat get a notice instead.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!lock.hasPin)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        follow(intent)
    }

    /** Sends what was shared. A single chat opens, so that one sees it leave. */
    private fun pass(given: Shared, to: List<Target>, words: String) {
        incoming.send(given, to, words)
        sharePeople.used(to)
        if (to.size == 1) pendingConversation.value = ChatGoal(to[0].id) else say("Sending to ${to.size} chats")
    }

    private fun say(what: String) = Toast.makeText(this, what, Toast.LENGTH_LONG).show()

    private fun take(g: Given) {
        if (!identity.hasIdentity) return say("Set up Fetch first, then share it again")
        if (g.uris.isEmpty() && g.text.isBlank()) return say("Fetch can't read that")
        // Whoever comes to send something doesn't come for the intro.
        (application as FetchApp).introPlayed = true
        incoming.offer(g.uris, g.type, g.text, g.to)
    }

    private fun follow(intent: Intent) {
        if (intent.shares) return given(intent)?.let(::take) ?: Unit
        intent.getStringExtra(EXTRA_CONVERSATION)?.let { pendingConversation.value = ChatGoal(it, intent.getStringExtra(EXTRA_THREAD), intent.getStringExtra(EXTRA_AT)) }
        intent.getStringExtra(EXTRA_SERVER)?.let { pendingServer.value = it }
        if (intent.getBooleanExtra(EXTRA_UPDATE, false)) pendingUpdate.value = true
        if (intent.getBooleanExtra(EXTRA_REQUESTS, false)) pendingRequests.value = true
        intent.getStringExtra(EXTRA_STORY)?.let { stories.wanted.value = Wanted(it, intent.getBooleanExtra(EXTRA_HEARTS, false)) }
    }

    companion object {
        const val EXTRA_CONVERSATION = "conversationId"
        const val EXTRA_SERVER = "serverId"
        const val EXTRA_UPDATE = "update"
        const val EXTRA_STORY = "story"
        /** With [EXTRA_STORY]: who gave it a heart, instead of its comments. */
        const val EXTRA_HEARTS = "hearts"
        /** With [EXTRA_CONVERSATION]: the message its thread is under, and the message to open it at. */
        const val EXTRA_THREAD = "thread"
        const val EXTRA_AT = "at"
        const val EXTRA_REQUESTS = "requests"
    }
}

/** App-wide finish: faint grain and optional CRT lines, drawn above everything but never catching touches. */
@Composable
private fun Effects(s: AppSettings) {
    if (s.grain) Grain(alpha = 0.035f)
    if (s.crtEffect) Box(Modifier.fillMaxSize().scanlines(alpha = 0.12f))
}

@Composable
private fun PrivacyCover() {
    Box(Modifier.fillMaxSize().background(Color.Black).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text("F E T C H", style = Fetch.type.meta, color = Fetch.colors.textMuted)
    }
}
