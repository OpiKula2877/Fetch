package com.fetch.windows

import androidx.activity.compose.BackStack
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.rememberWindowState
import androidx.hilt.navigation.compose.hiltViewModel
import com.fetch.core.call.CallPhase
import com.fetch.core.call.CallState
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.LocalCovers
import com.fetch.core.designsystem.Mouse
import com.fetch.core.designsystem.Pill
import com.fetch.core.model.PresenceStatus
import com.fetch.feature.calls.CallScreen
import com.fetch.feature.calls.CallViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Dimension

/** How the window of a call stands: large, or a small picture above everything else. */
class CallStand {
    var small by mutableStateOf(false)
    var raise by mutableStateOf(0)
    fun show() { small = false; raise++ }
}

/** Rings for every account, and gives the call that is on a window of its own. */
@Composable
fun CallWindows(desk: Desk, news: News, tones: Tones, stand: CallStand, onApp: () -> Unit) {
    val accounts by desk.accounts.collectAsState()
    accounts.forEach { a -> key(a) { OneCall(desk, a, news, tones, stand, onApp) } }
}

@Composable
private fun OneCall(desk: Desk, account: Account, news: News, tones: Tones, stand: CallStand, onApp: () -> Unit) {
    val calls = account.parts.calls
    val state by calls.state.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(account) { calls.missed.collect { r -> if (account.parts.settings.current().notificationsEnabled) news.missed(account.id, r) } }
    val s = state ?: return
    if (s.phase == CallPhase.INCOMING) {
        // Without notifications there would be no way to answer, so it stays quiet and becomes a missed call.
        var allowed by remember(s.call) { mutableStateOf(false) }
        LaunchedEffect(s.call) { allowed = desk.isFront || account.parts.settings.current().notificationsEnabled }
        if (allowed) {
            DisposableEffect(s.call) {
                if (account.parts.identity.identity.value?.profile?.status != PresenceStatus.DND) tones.ring(true)
                onDispose { tones.ring(false) }
            }
            LaunchedEffect(s.call) { stand.small = false }
            Ringing(account) { scope.launch { runCatching { calls.decline() } } }
        }
    } else if (stand.small) Small(account, stand) else Large(account, s, stand, onApp)
}

@Composable
private fun Ringing(account: Account, onDecline: () -> Unit) = Window(
    onCloseRequest = onDecline, state = remember { DpSize(372.dp, 620.dp).let { WindowState(position = corner(it), size = it) } },
    title = "Fetch", icon = AppMark, undecorated = true, transparent = true, resizable = false, alwaysOnTop = true,
) {
    val shape = RoundedCornerShape(22.dp)
    Frame(account) {
        WindowDraggableArea(Modifier.fillMaxSize().padding(12.dp)) {
            Box(Modifier.fillMaxSize().clip(shape).border(0.5.dp, Fetch.colors.strokeStrong, shape)) { CallScreen(hiltViewModel(), false, onMinimize = {}, onShareScreen = {}) }
        }
    }
}

@Composable
private fun Large(account: Account, s: CallState, stand: CallStand, onApp: () -> Unit) {
    val window = rememberWindowState(position = WindowPosition.Aligned(Alignment.Center), size = DpSize(980.dp, 680.dp))
    val grip = remember { Grip() }
    val back = remember { BackStack() }
    val shrink = { stand.small = true; onApp() }
    var keys by remember { mutableStateOf<(KeyEvent) -> Boolean>({ false }) }
    Window(onCloseRequest = shrink, state = window, title = "Fetch · ${s.title}", icon = AppMark, onKeyEvent = { keys(it) }) {
        DisposableEffect(Unit) {
            this@Window.window.minimumSize = Dimension(420, 480)
            this@Window.window.background = java.awt.Color.BLACK
            runCatching { Chrome(this@Window.window).apply { free = grip::free; install() } }.onFailure { it.printStackTrace() }
            Shield.apply()
            onDispose { }
        }
        LaunchedEffect(stand.raise) { window.isMinimized = false; this@Window.window.toFront(); this@Window.window.requestFocus() }
        Frame(account, back) {
            CompositionLocalProvider(LocalCovers provides grip.covers) { Column(Modifier.fillMaxSize().background(Fetch.colors.bg)) {
                TitleBar(grip, window.moves(shrink), null, {}, null, {})
                CallInside(account, back, onSmall = shrink, onKeys = { keys = it })
            } }
        }
    }
}

internal fun WindowState.moves(close: () -> Unit): WindowMoves {
    val zoomed = placement == WindowPlacement.Maximized
    return WindowMoves({ isMinimized = true }, { placement = if (zoomed) WindowPlacement.Floating else WindowPlacement.Maximized }, close, zoomed)
}

/** The call itself, and over it the choice of what to show the others. */
@Composable
internal fun CallInside(account: Account, back: BackStack, onSmall: () -> Unit, onKeys: ((KeyEvent) -> Boolean) -> Unit) {
    val vm: CallViewModel = hiltViewModel()
    var picking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        onKeys { e ->
            val me = vm.state.value?.takeIf { it.maySpeak && it.phase != CallPhase.ENDED }?.me
            if (e.type != KeyEventType.KeyDown) false
            else when (e.key) {
                Key.Escape -> { if (picking) picking = false else if (!back.back()) onSmall(); true }
                Key.C -> { vm.setOpen(!vm.open.value); true }
                Key.M -> { if (me != null) vm.setMic(!me.mic); true }
                Key.V -> { if (me != null) vm.setCamera(!me.camera); true }
                else -> false
            }
        }
    }
    with(Mouse) {
        Box(Modifier.fillMaxSize().watched()) {
            CallScreen(vm, false, onMinimize = onSmall, onShareScreen = { picking = true })
            if (picking) SharePicker(onDismiss = { picking = false }) { source -> picking = false; scope.launch { withContext(Dispatchers.IO) { account.parts.calls.startScreen(source.grant) } } }
        }
    }
}

/** A small picture of the call in the corner. It stays above other windows and can be pushed around. */
@Composable
private fun Small(account: Account, stand: CallStand) = Window(
    onCloseRequest = { stand.show() }, state = remember { DpSize(312.dp, 192.dp).let { WindowState(position = corner(it), size = it) } },
    title = "Fetch", icon = AppMark, undecorated = true, transparent = true, resizable = false, alwaysOnTop = true,
) {
    val shape = RoundedCornerShape(18.dp)
    LaunchedEffect(Unit) { Shield.apply() }
    Frame(account) {
        val vm: CallViewModel = hiltViewModel()
        val c = Fetch.colors
        val source = remember { MutableInteractionSource() }
        val over by source.collectIsHoveredAsState()
        val s by vm.state.collectAsState()
        WindowDraggableArea(Modifier.fillMaxSize().padding(12.dp)) {
            Box(Modifier.fillMaxSize().hoverable(source).clip(shape).border(0.5.dp, c.strokeStrong, shape)) {
                CallScreen(vm, true, onMinimize = {}, onShareScreen = {})
                if (over) Row(Modifier.align(Alignment.BottomCenter).padding(10.dp).clip(CircleShape).background(c.bg.copy(alpha = 0.8f)).padding(horizontal = 6.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val me = s?.me
                    if (me != null && s?.maySpeak == true) IconBtn(if (me.mic) FetchIcons.Mic else FetchIcons.MicOff, if (me.mic) "Mute" else "Unmute", { vm.setMic(!me.mic) }, tint = c.text, size = 34.dp, iconSize = 16.dp)
                    IconBtn(FetchIcons.Expand, "Open the call", stand::show, tint = c.text, size = 34.dp, iconSize = 16.dp)
                    IconBtn(FetchIcons.HangUp, "Leave the call", { vm.hangUp() }, tint = c.danger, size = 34.dp, iconSize = 16.dp)
                }
            }
        }
    }
}

/** What to show the others: a whole screen or one window, each with a picture of itself. */
@Composable
internal fun SharePicker(onDismiss: () -> Unit, onPick: (Screens.Source) -> Unit) {
    val c = Fetch.colors
    var windows by remember { mutableStateOf(false) }
    val all by produceState<List<Screens.Source>?>(null) { while (true) { value = withContext(Dispatchers.IO) { runCatching { Screens.all() }.getOrDefault(emptyList()) }; delay(3_000) } }
    Column(Modifier.fillMaxSize().background(c.bg.copy(alpha = 1f)).clickable(remember { MutableInteractionSource() }, null) { }.padding(horizontal = 28.dp, vertical = 20.dp).testTag("share_picker")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Share your screen", style = Fetch.type.title, color = c.text)
                Text("Everyone in the call sees what you pick, until you stop.", style = Fetch.type.small, color = c.textSecondary)
            }
            IconBtn(FetchIcons.Close, "Close", onDismiss, tint = c.text)
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Screens", !windows, { windows = false })
            Pill("Windows", windows, { windows = true })
        }
        Spacer(Modifier.height(16.dp))
        val now = all.orEmpty().filter { it.grant.window == windows }
        if (all != null && now.isEmpty()) Text(if (windows) "No other window is open." else "Windows doesn't let Fetch see any screen.", style = Fetch.type.small, color = c.textMuted)
        LazyVerticalGrid(GridCells.Adaptive(230.dp), Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items(now, key = { "${it.grant.window}:${it.grant.id}" }) { s -> Choice(s) { onPick(s) } }
        }
    }
}

@Composable
private fun Choice(s: Screens.Source, onClick: () -> Unit) {
    val c = Fetch.colors
    val source = remember { MutableInteractionSource() }
    val over by source.collectIsHoveredAsState()
    val picture by produceState<ImageBitmap?>(null, s.grant) { value = withContext(Dispatchers.IO) { Screens.picture(s) } }
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.hoverable(source).clickable(source, null, role = Role.Button, onClickLabel = "Share ${s.title}", onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(c.surface).border(if (over) 1.5.dp else 0.5.dp, if (over) c.text else c.stroke, shape), contentAlignment = Alignment.Center) {
            val p = picture
            if (p != null) androidx.compose.foundation.Image(p, null, Modifier.fillMaxSize().padding(1.dp), contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium)
            else Icon(FetchIcons.ScreenShare, null, tint = c.textMuted)
        }
        Text(s.title, style = Fetch.type.small, color = if (over) c.text else c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp, start = 2.dp))
    }
}
