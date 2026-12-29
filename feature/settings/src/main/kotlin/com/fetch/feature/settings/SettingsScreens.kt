package com.fetch.feature.settings

import com.fetch.core.designsystem.plateAround
import com.fetch.core.designsystem.OnPlate
import com.fetch.core.designsystem.plated
import com.fetch.core.designsystem.plate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.delay
import com.fetch.core.model.Unfold
import com.fetch.core.model.CallSide
import com.fetch.core.designsystem.MenuItem
import com.fetch.core.designsystem.BurstMenu
import com.fetch.core.designsystem.spills
import com.fetch.core.designsystem.SpillHost
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.layout
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.Choices
import com.fetch.core.designsystem.scenery
import com.fetch.core.model.ProfileLook
import com.fetch.core.model.Rank
import com.fetch.core.designsystem.RankMedal
import com.fetch.core.designsystem.ProfilePicture
import com.fetch.core.model.CallQuality
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.Contrast
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.model.UpdateState
import com.fetch.core.designsystem.UpdateCard
import com.fetch.core.designsystem.UPDATE_LATER
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchSnackbarHost
import com.fetch.core.designsystem.SwitchRow
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.Panel
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.PinDots
import com.fetch.core.designsystem.PinPad
import com.fetch.core.designsystem.Time
import com.fetch.core.model.AppSettings
import com.fetch.core.model.BubbleStyle
import com.fetch.core.model.ConnectionMode
import com.fetch.core.model.Density
import com.fetch.core.model.IntroLength
import com.fetch.core.model.RelayState
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SettingsPage(val title: String) {
    ROOT("Settings"),
    PROFILE("My profile"),
    APPEARANCE("Appearance"),
    PRIVACY("Privacy"),
    SECURITY("Security"),
    NOTIFICATIONS("Notifications"),
    CALLS("Calls"),
    SOUNDS("Sounds"),
    COMPUTERS("Linked computers"),
    NETWORK("Network"),
    STORAGE("Storage & backup"),
    INTRO("Intro"),
    ABOUT("About"),
}

@Composable
fun SettingsScreen(
    page: SettingsPage,
    onBack: () -> Unit,
    onOpen: (SettingsPage) -> Unit,
    onPreviewIntro: () -> Unit,
    onWiped: () -> Unit,
    vm: SettingsViewModel = hiltViewModel(),
) {
    val c = Fetch.colors
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.toast.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.wiped.collect { onWiped() } }
    SpillHost(Modifier.fillMaxSize().scenery(quiet = true)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            FetchTopBar(if (page == SettingsPage.STORAGE && vm.linked) "Storage" else page.title, onBack = onBack)
            // What the choices do stays in sight while they are made.
            val draft = remember { mutableStateOf<Pair<Long, Long>?>(null) }
            if (page == SettingsPage.APPEARANCE) Sample(vm, draft)
            val apart = page == SettingsPage.APPEARANCE || page == SettingsPage.COMPUTERS || page == SettingsPage.ABOUT
            Column(Modifier.weight(1f).spills().verticalScroll(rememberScrollState()).then(if (apart || plated()) Modifier else Modifier.tucked()).padding(horizontal = 16.dp).navigationBarsPadding()) {
                if (apart) Spacer(Modifier.height(12.dp))
                when (page) {
                    SettingsPage.ROOT -> Root(vm, onOpen)
                    SettingsPage.PROFILE -> ProfilePage(vm)
                    SettingsPage.APPEARANCE -> AppearancePage(vm, draft)
                    SettingsPage.PRIVACY -> PrivacyPage(vm, onSecurity = { onOpen(SettingsPage.SECURITY) })
                    SettingsPage.SECURITY -> SecurityPage(vm)
                    SettingsPage.NOTIFICATIONS -> NotificationsPage(vm)
                    SettingsPage.CALLS -> CallsPage(vm)
                    SettingsPage.SOUNDS -> SoundsPage(vm)
                    SettingsPage.COMPUTERS -> ComputersPage()
                    SettingsPage.NETWORK -> NetworkPage(vm)
                    SettingsPage.STORAGE -> StoragePage(vm)
                    SettingsPage.INTRO -> IntroPage(vm, onPreviewIntro)
                    SettingsPage.ABOUT -> AboutPage(vm)
                }
                Spacer(Modifier.height(32.dp))
            }
        }
        FetchSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

/** Things that belong together, on the page itself: a thin line, a name, and what is in it. No boxes, unless a scene is behind it. */
@Composable
internal fun Group(label: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val framed = plated()
    Column(Modifier.wide().plate().fillMaxWidth()) {
        if (!framed) Hairline()
        if (label != null) Text(label.replaceFirstChar { it.uppercase() }, style = Fetch.type.label, color = Fetch.colors.textMuted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp).semantics { heading() })
        else Spacer(Modifier.height(4.dp))
        OnPlate(framed) { content() }
        Spacer(Modifier.height(10.dp))
    }
}

/** Past the page's own margins, so that lines run from edge to edge. */
internal fun Modifier.wide() = layout { m, limits ->
    val by = 16.dp.roundToPx()
    val p = m.measure(limits.offset(horizontal = 2 * by))
    layout(p.width - 2 * by, p.height) { p.place(-by, 0) }
}

@Composable
internal fun Toggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    SwitchRow(title, checked, onChange, subtitle = subtitle, enabled = enabled)
}

@Composable
internal fun Note(text: String) {
    Text(text, style = Fetch.type.small, color = Fetch.colors.textMuted, modifier = if (plated()) Modifier.wide().plate().padding(horizontal = 14.dp, vertical = 8.dp) else Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
}

// ─────────────────────────── root ───────────────────────────

@Composable
private fun Root(vm: SettingsViewModel, onOpen: (SettingsPage) -> Unit) {
    val me by vm.me.collectAsStateWithLifecycle()
    val relays by vm.relays.collectAsStateWithLifecycle()
    val run by vm.run.collectAsStateWithLifecycle()
    val c = Fetch.colors
    Column(Modifier.wide().plate()) {
        Row(Modifier.fillMaxWidth().clickable { onOpen(SettingsPage.PROFILE) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            ProfilePicture(me?.profile?.displayName ?: "?", me?.profile?.avatar, motion = me?.profile?.motion, look = me?.profile?.look ?: ProfileLook(), size = 52.dp)
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(me?.profile?.displayName ?: "", style = Fetch.type.title, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Rank.of(run?.most ?: 0, me?.profile?.look?.rank ?: Rank.HIGHEST)?.let { RankMedal(it, size = 18.dp) }
                }
                Text(me?.profile?.about?.ifBlank { null } ?: "Add a line about yourself", style = Fetch.type.small, color = c.textSecondary)
            }
            Icon(FetchIcons.ChevronRight, null, tint = c.icon, modifier = Modifier.size(16.dp))
        }
    }
    Spacer(Modifier.height(6.dp))
    val connected = relays.count { it.state == RelayState.CONNECTED }
    Group {
        ListRow("Appearance", subtitle = "Backdrop, colours, text size, bubbles", icon = FetchIcons.Contrast, onClick = { onOpen(SettingsPage.APPEARANCE) })
        ListRow("Privacy", subtitle = "Receipts, typing, presence, screenshots", icon = FetchIcons.Eye, onClick = { onOpen(SettingsPage.PRIVACY) })
        ListRow("Security", subtitle = "App lock, panic PIN", icon = FetchIcons.Lock, onClick = { onOpen(SettingsPage.SECURITY) })
        ListRow("Notifications", icon = FetchIcons.Bell, onClick = { onOpen(SettingsPage.NOTIFICATIONS) })
    }
    Group {
        ListRow("Calls", subtitle = "Video quality, address privacy", icon = FetchIcons.Phone, onClick = { onOpen(SettingsPage.CALLS) })
        ListRow("Sounds", subtitle = "Soundboard, entrance sound", icon = FetchIcons.Volume, onClick = { onOpen(SettingsPage.SOUNDS) })
        if (!Device.PC) ListRow("Linked computers", subtitle = "This account in Fetch on Windows", icon = FetchIcons.Computer, onClick = { onOpen(SettingsPage.COMPUTERS) })
        ListRow("Network", subtitle = if (Device.PC) "Relays and the media server" else "Relays and background connection", icon = FetchIcons.Relay, onClick = { onOpen(SettingsPage.NETWORK) }, trailing = {
            Text("$connected/${relays.size}", style = Fetch.type.meta, color = if (connected > 0) c.text else c.danger)
        })
        ListRow(if (vm.linked) "Storage" else "Storage & backup", icon = FetchIcons.Storage, onClick = { onOpen(SettingsPage.STORAGE) })
        ListRow("Intro", subtitle = "Length and sound", icon = FetchIcons.Play, onClick = { onOpen(SettingsPage.INTRO) })
        // The one place outside of its own page that tells how far a new version is.
        val update by vm.update.collectAsStateWithLifecycle()
        ListRow("About", subtitle = if (update is UpdateState.Loading) "Downloading a new version" else "Version and updates", icon = FetchIcons.Info, onClick = { onOpen(SettingsPage.ABOUT) }, trailing = {
            when (val u = update) {
                is UpdateState.Loading -> Text(percent(u.done), style = Fetch.type.meta, color = c.text)
                is UpdateState.Ready -> Text("Ready", style = Fetch.type.meta, color = c.text)
                else -> Unit
            }
        })
    }
}

// ─────────────────────────── privacy ───────────────────────────

@Composable
private fun PrivacyPage(vm: SettingsViewModel, onSecurity: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val lock by vm.lockInfo.collectAsStateWithLifecycle()
    Group("this ${Device.NAME}") {
        ListRow(
            "App lock & panic PIN",
            subtitle = if (lock.hasPin) "PIN on" + (if (lock.hasPanic) " · panic PIN set" else "") else "Off",
            icon = FetchIcons.Lock,
            onClick = onSecurity,
        )
    }
    Group("what others see") {
        Toggle("Read receipts", "If off, you won't see theirs either", s.sendReadReceipts, { v -> vm.setPrivacy { it.copy(sendReadReceipts = v) } })
        Toggle("Typing indicator", null, s.sendTyping, { v -> vm.setPrivacy { it.copy(sendTyping = v) } })
        Toggle("Online status", null, s.shareOnline, { v -> vm.setPrivacy { it.copy(shareOnline = v) } })
        Toggle("Last seen", null, s.shareLastSeen, { v -> vm.setPrivacy { it.copy(shareLastSeen = v) } })
    }
    Group("links you send") {
        Toggle("Link previews", "Your ${Device.NAME} opens the page once to get its title and picture, so the site sees your IP address. Those who get the link don't contact it until they open it.", s.linkPreviews, { v -> vm.update { it.copy(linkPreviews = v) } })
    }
    if (Device.PC) {
        Note("Windows doesn't tell apps about screenshots, so nobody can be told either. While a photo of the day is open, Fetch keeps its windows out of screenshots and recordings.")
        Spacer(Modifier.height(12.dp))
    } else Group("screenshots") {
        Toggle(
            "Screenshot notices",
            "When anyone screenshots a chat, everyone in it is told. Android 14+ only.",
            s.screenshotNotice,
            { v -> vm.update { it.copy(screenshotNotice = v) } },
        )
    }
    Group("disappearing messages") {
        Text(
            "Default timer for new chats",
            style = Fetch.type.body,
            color = Fetch.colors.text,
            modifier = Modifier.padding(start = 16.dp, top = 14.dp),
        )
        Choices(AppSettings.DISAPPEARING_OPTIONS, s.defaultDisappearingSeconds, { Time.timer(it) }, { sec -> vm.update { it.copy(defaultDisappearingSeconds = sec) } }, Modifier.padding(horizontal = 16.dp))
    }
}

// ─────────────────────────── security ───────────────────────────

private enum class PinFlow { NEW, PANIC }

@Composable
private fun SecurityPage(vm: SettingsViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val lock by vm.lockInfo.collectAsStateWithLifecycle()
    var flow by remember { mutableStateOf<PinFlow?>(null) }
    var confirmOff by remember { mutableStateOf(false) }
    Group("app lock") {
        Toggle("Lock with PIN", "Asked when Fetch opens", lock.hasPin, { on -> if (on) flow = PinFlow.NEW else confirmOff = true })
        if (lock.hasPin) {
            if (!Device.PC) Toggle("Unlock with biometrics", "Fingerprint or face, PIN as fallback", s.appLockBiometric, { v -> vm.update { it.copy(appLockBiometric = v) } })
            ListRow("Change PIN", icon = FetchIcons.Key, onClick = { flow = PinFlow.NEW })
            Text("Lock after leaving the app", style = Fetch.type.body, color = Fetch.colors.text, modifier = Modifier.padding(start = 16.dp, top = 10.dp))
            val delays = mapOf(0L to "Now", 60L to "1 min", 300L to "5 min", 1800L to "30 min")
            Choices(delays.keys.toList(), s.appLockDelaySeconds, { delays.getValue(it) }, { sec -> vm.update { it.copy(appLockDelaySeconds = sec) } }, Modifier.padding(horizontal = 16.dp))
        }
    }
    if (lock.hasPin) {
        Group("panic pin") {
            ListRow(
                if (lock.hasPanic) "Panic PIN is set" else "Set a panic PIN",
                subtitle = "Typed on the lock screen, it erases keys, contacts and messages, then Fetch opens as if newly installed.",
                icon = FetchIcons.Trash,
                onClick = { flow = PinFlow.PANIC },
            )
            if (lock.hasPanic) ListRow("Remove panic PIN", destructive = true, onClick = { vm.clearPanicPin() })
        }
        Note("The panic PIN has as many digits as your PIN, so nobody watching can tell them apart.")
    }
    flow?.let { f ->
        PinSetupSheet(
            title = if (f == PinFlow.NEW) "Choose a PIN" else "Choose a panic PIN",
            fixedLength = if (f == PinFlow.PANIC) lock.pinLength else null,
            onDone = { pin -> if (f == PinFlow.NEW) vm.setPin(pin) { if (it) flow = null } else vm.setPanicPin(pin) { if (it) flow = null } },
            onDismiss = { flow = null },
        )
    }
    if (confirmOff) {
        ConfirmDialog("Turn off app lock?", "The panic PIN goes too.", "Turn off", { vm.clearPin() }, { confirmOff = false })
    }
}

@Composable
private fun PinSetupSheet(title: String, fixedLength: Int?, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    var first by remember { mutableStateOf<String?>(null) }
    var entered by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf(if (fixedLength != null) "$fixedLength digits" else "4 to 8 digits") }
    fun submit() {
        val f = first
        if (f == null) {
            first = entered; entered = ""; message = "Type it again"
        } else if (f == entered) {
            onDone(entered)
        } else {
            first = null; entered = ""; error++; message = "Didn't match. Start over."
        }
    }
    FetchSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (first == null) title else "Confirm", style = Fetch.type.title, color = c.text)
            Spacer(Modifier.height(16.dp))
            PinDots(length = fixedLength ?: maxOf(4, entered.length), filled = entered.length, errorKey = error)
            Spacer(Modifier.height(10.dp))
            Text(message, style = Fetch.type.small, color = if (error > 0 && first == null) c.danger else c.textSecondary)
            Spacer(Modifier.height(12.dp))
            PinPad(
                onDigit = { d ->
                    val max = fixedLength ?: 8
                    if (entered.length < max) entered += d
                    if (fixedLength != null && entered.length == fixedLength) submit()
                },
                onDelete = { entered = entered.dropLast(1) },
                onEnter = { if (fixedLength == null && entered.length >= 4) submit() },
            )
            if (fixedLength == null) {
                Spacer(Modifier.height(8.dp))
                FetchButton("Continue", ::submit, Modifier.fillMaxWidth(), enabled = entered.length >= 4)
            }
        }
    }
}

// ─────────────────────────── notifications ───────────────────────────

@Composable
private fun NotificationsPage(vm: SettingsViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    Group {
        Toggle("Message notifications", null, s.notificationsEnabled, { v -> vm.update { it.copy(notificationsEnabled = v) } })
        Toggle("Show message text", "Off: only \"New message\" appears${if (Device.PC) "" else " on the lock screen"}", s.notificationPreview, { v -> vm.update { it.copy(notificationPreview = v) } }, enabled = s.notificationsEnabled)
    }
    SystemNotifications()
}

// ─────────────────────────── network ───────────────────────────

@Composable
private fun NetworkPage(vm: SettingsViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val relays by vm.relays.collectAsStateWithLifecycle()
    val c = Fetch.colors
    var adding by remember { mutableStateOf("") }
    var blossom by rememberSaveable(s.blossomServer) { mutableStateOf(s.blossomServer) }
    // A computer has no battery to spare and no system that puts apps to sleep.
    if (!Device.PC) Group("background connection") {
        ListRow("Always on", subtitle = "Messages arrive instantly. In the background some relays rest to save battery.", onClick = {
            vm.update { it.copy(connectionMode = ConnectionMode.ALWAYS_ON) }
        }, trailing = { Radio(s.connectionMode == ConnectionMode.ALWAYS_ON) })
        ListRow("Economy", subtitle = "Checks about every 15 minutes. Less battery, slower delivery.", onClick = {
            vm.update { it.copy(connectionMode = ConnectionMode.ECONOMY) }
        }, trailing = { Radio(s.connectionMode == ConnectionMode.ECONOMY) })
    }
    Group("relays · ${relays.count { it.state == RelayState.CONNECTED }}/${s.relays.size} connected") {
        s.relays.forEach { url ->
            val st = relays.firstOrNull { it.url == url }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val (color, label) = when (st?.state) {
                    RelayState.CONNECTED -> c.text to (st.latencyMs?.let { "${it}ms" } ?: "up")
                    RelayState.CONNECTING -> c.textMuted to "connecting"
                    RelayState.FAILED -> c.danger to "failed"
                    RelayState.RESTING -> c.textMuted to "resting"
                    else -> c.textMuted to "down"
                }
                Box(Modifier.size(6.dp).clip(CircleShape).background(color))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(url.removePrefix("wss://"), style = Fetch.type.mono, color = c.text)
                    Text(if (st?.state == RelayState.CONNECTED) label else st?.lastError?.let(::friendlyRelayError) ?: label, style = Fetch.type.meta, color = c.textMuted)
                }
                com.fetch.core.designsystem.IconBtn(FetchIcons.Close, "Remove $url", { vm.removeRelay(url) }, size = 34.dp, iconSize = 14.dp)
            }
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            FetchTextField(adding, { adding = it.trim() }, placeholder = "wss://relay.example", mono = true, modifier = Modifier.weight(1f), onDone = {
                if (adding.isNotBlank()) { vm.addRelay(adding); adding = "" }
            })
            Spacer(Modifier.width(8.dp))
            FetchButton("Add", { vm.addRelay(adding); adding = "" }, enabled = adding.isNotBlank(), secondary = true)
        }
        ListRow("Reset to defaults", icon = FetchIcons.Refresh, onClick = vm::resetRelays)
    }
    Note("Relays only pass sealed envelopes along. They can't read them, can't tell who sent them, and see a fresh throwaway key on every message.")
    Spacer(Modifier.height(12.dp))
    Group("media server") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            FetchTextField(blossom, { blossom = it.trim() }, label = "Blossom server", mono = true)
            Spacer(Modifier.height(8.dp))
            FetchButton("Save", { vm.update { it.copy(blossomServer = blossom.trimEnd('/')) } }, enabled = blossom != s.blossomServer && blossom.startsWith("https://"), secondary = true)
        }
    }
    Note("Photos and long voice notes are encrypted on this ${Device.NAME} before upload; the server stores ciphertext it can't open.")
}

// ─────────────────────────── calls ───────────────────────────

/** A page that begins with a group puts the group's line under the one of the title, so that they don't add up. */
private fun Modifier.tucked() = layout { page, room ->
    val p = page.measure(room); val line = 1.dp.roundToPx()
    layout(p.width, (p.height - line).coerceAtLeast(0)) { p.place(0, -line) }
}

/** The buttons of a call to play with. A newly picked way of unfolding shows itself. */
@Composable
private fun ControlsSample(side: CallSide, style: Unfold, folds: Boolean) {
    var open by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(true) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(side, style, folds) {
        if (!folds) { open = false; return@LaunchedEffect }
        if (first) { first = false; delay(700); open = true; return@LaunchedEffect }
        open = false; delay(480); open = true
    }
    val items = listOf(
        MenuItem(if (muted) FetchIcons.MicOff else FetchIcons.Mic, if (muted) "Unmute" else "Mute", on = muted) { muted = !muted },
        MenuItem(FetchIcons.Video, "Camera") {}, MenuItem(FetchIcons.ScreenShare, "Share") {}, MenuItem(FetchIcons.Volume, "Speaker") {},
        MenuItem(FetchIcons.Music, "Sounds") {}, MenuItem(FetchIcons.HangUp, "End", ends = true) { open = false },
    )
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 18.dp).testTag("controls_sample")) { BurstMenu(items, open, { open = it }, side, style, muted = muted, folds = folds) }
}

@Composable
private fun CallsPage(vm: SettingsViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val savedPassword by vm.turnPassword.collectAsStateWithLifecycle()
    var url by rememberSaveable(s.turnUrl) { mutableStateOf(s.turnUrl) }
    var user by rememberSaveable(s.turnUser) { mutableStateOf(s.turnUser) }
    var password by remember(savedPassword) { mutableStateOf(savedPassword) }
    var stun by rememberSaveable(s.stunServers) { mutableStateOf(s.stunServers.joinToString("\n")) }
    CallDevices()
    Group("controls") {
        ControlsSample(s.callSide, s.callUnfold, s.callFold)
        Toggle("Fold into one button", "Off shows every button from the start", s.callFold, { on -> vm.update { it.copy(callFold = on) } })
        Column(Modifier.padding(horizontal = 16.dp)) {
            if (s.callFold) Choices(Unfold.entries, s.callUnfold, { it.label }, { u -> vm.update { it.copy(callUnfold = u) } })
            Choices(CallSide.entries, s.callSide, { it.label }, { p -> vm.update { it.copy(callSide = p) } })
        }
        if (s.callFold) Toggle("Start unfolded", "Off leaves one button until you tap it", s.callOpen ?: Device.PC, { on -> vm.update { it.copy(callOpen = on) } })
    }
    Group("video quality") {
        CallQuality.entries.forEach { q ->
            ListRow(
                q.label,
                subtitle = when (q) {
                    CallQuality.AUTO -> "Follows your connection, up to 1080p"
                    CallQuality.LOW -> "Least data, about 0.3 GB an hour"
                    CallQuality.MEDIUM -> "About 1 GB an hour"
                    CallQuality.HIGH -> "Sharpest, about 1.9 GB an hour"
                },
                onClick = { vm.update { it.copy(callQuality = q) } }, trailing = { Radio(s.callQuality == q) },
            )
        }
    }
    Note("This is what you send, camera and screen. With more people in a call everyone gets a smaller picture, because your ${Device.NAME} sends one to each of them.")
    Spacer(Modifier.height(12.dp))
    Group("your address") {
        Toggle(
            "Hide my IP address", if (s.turnUrl.isBlank()) "Needs a TURN server, set up below" else "Calls and files go only through your TURN server",
            s.hideAddress, { on -> vm.update { it.copy(hideAddress = on) } }, enabled = s.hideAddress || s.turnUrl.isNotBlank(),
        )
    }
    Note("Calls go straight from device to device, so whoever you talk to can see your IP address, much like a website can. It is never sent before both of you are in the call. Files work the same way: whoever loads one from your ${Device.NAME} can see your address too.")
    Spacer(Modifier.height(12.dp))
    if (!Device.PC) Group("files") {
        Toggle("Pass files on only on Wi-Fi", "Off means mobile data too", s.shareOnWifi, { on -> vm.update { it.copy(shareOnWifi = on) } })
    }
    Note("When somebody in a chat wants a file you already have, your ${Device.NAME} gives it to them without bothering you. Files you sent yourself always go out. On servers where you use another name, only those do.")
    Spacer(Modifier.height(12.dp))
    Group("turn server") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            FetchTextField(url, { url = it.trim() }, label = "Address", placeholder = "turn:turn.example.org:3478", mono = true)
            Spacer(Modifier.height(8.dp))
            FetchTextField(user, { user = it }, label = "User name", mono = true)
            Spacer(Modifier.height(8.dp))
            FetchTextField(password, { password = it }, label = "Password", password = true, mono = true)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FetchButton("Save", { vm.saveTurn(url, user, password) }, enabled = url.isNotBlank() && (url != s.turnUrl || user != s.turnUser || password != savedPassword), secondary = true)
                if (s.turnUrl.isNotBlank()) FetchButton("Remove", { vm.saveTurn("", "", "") }, secondary = true)
            }
        }
    }
    Note("Some mobile networks don't let two devices reach each other. A TURN server passes the encrypted sound and picture along and can't open it. You can run your own, or use one you trust.")
    Spacer(Modifier.height(12.dp))
    Group("stun servers") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            FetchTextField(stun, { stun = it }, label = "One per line", mono = true, singleLine = false)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FetchButton("Save", { vm.saveStun(stun) }, enabled = stun != s.stunServers.joinToString("\n"), secondary = true)
                if (s.stunServers != AppSettings.DEFAULT_STUN) FetchButton("Reset", { vm.saveStun(AppSettings.DEFAULT_STUN.joinToString("\n")) }, secondary = true)
            }
        }
    }
    Note("They only tell your ${Device.NAME} its own public address. They don't learn who you call.")
}

@Composable
internal fun Radio(on: Boolean) {
    val c = Fetch.colors
    Box(Modifier.size(18.dp).clip(CircleShape).border(1.5.dp, if (on) c.text else c.strokeStrong, CircleShape), contentAlignment = Alignment.Center) {
        if (on) Box(Modifier.size(8.dp).clip(CircleShape).background(c.text))
    }
}

// ─────────────────────────── storage ───────────────────────────

@Composable
private fun StoragePage(vm: SettingsViewModel) {
    val busy by vm.busy.collectAsStateWithLifecycle()
    var password by remember { mutableStateOf<String?>(null) }
    var askPassword by remember { mutableStateOf(false) }
    var confirmWipe by remember { mutableStateOf(false) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pw = password
        if (uri != null && pw != null) vm.exportBackup(uri, pw)
        password = null
    }
    if (vm.linked) {
        Group { ListRow("Unlink this computer", subtitle = "Deletes the copy of your chats here", icon = FetchIcons.Leave, destructive = true, onClick = { confirmWipe = true }) }
        Note("This account lives on your phone. Backups are made there, under Storage & backup.")
        if (confirmWipe) ConfirmDialog("Unlink this computer?", "The copy of your chats here is deleted. Your account and everything in it stay on your phone.", "Unlink", vm::wipeEverything, { confirmWipe = false }, destructive = true)
        return
    }
    Group("backup") {
        ListRow(
            "Export encrypted backup",
            subtitle = "Keys, contacts, all messages and your photo archive in one file, locked with a password you choose",
            icon = FetchIcons.Upload,
            onClick = { askPassword = true },
            trailing = if (busy) ({ Text("working…", style = Fetch.type.meta, color = Fetch.colors.textMuted) }) else null,
        )
    }
    Note("Restore it on a new phone or computer from the first screen: Restore from backup. Without the password the file is useless, to anyone.")
    Spacer(Modifier.height(12.dp))
    Group("danger zone") {
        ListRow("Delete everything", subtitle = "Keys, contacts, messages and settings on this ${Device.NAME}", icon = FetchIcons.Trash, destructive = true, onClick = { confirmWipe = true })
    }
    if (askPassword) {
        var a by remember { mutableStateOf("") }
        var b by remember { mutableStateOf("") }
        FetchSheet(onDismiss = { askPassword = false }) {
            Column(Modifier.padding(16.dp)) {
                Text("Backup password", style = Fetch.type.title, color = Fetch.colors.text)
                Spacer(Modifier.height(4.dp))
                Text("At least 8 characters. It can't be recovered.", style = Fetch.type.small, color = Fetch.colors.textSecondary)
                Spacer(Modifier.height(12.dp))
                FetchTextField(a, { a = it }, password = true, placeholder = "Password")
                Spacer(Modifier.height(8.dp))
                FetchTextField(b, { b = it }, password = true, placeholder = "Repeat", error = if (b.isNotEmpty() && a != b) "Doesn't match" else null)
                Spacer(Modifier.height(12.dp))
                FetchButton("Choose where to save", {
                    password = a
                    askPassword = false
                    create.launch("fetch-${SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())}.fetchbackup")
                }, Modifier.fillMaxWidth(), enabled = a.length >= 8 && a == b)
            }
        }
    }
    if (confirmWipe) {
        ConfirmDialog(
            "Delete everything?",
            "This can't be undone. Without a backup, your identity and every conversation are gone for good.",
            "Delete",
            vm::wipeEverything,
            { confirmWipe = false },
            destructive = true,
        )
    }
}

// ─────────────────────────── intro ───────────────────────────

@Composable
private fun IntroPage(vm: SettingsViewModel, onPreview: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    Group("on launch") {
        listOf(IntroLength.FULL to "Full · about 4 s", IntroLength.SHORT to "Short · about 1.5 s", IntroLength.OFF to "Off").forEach { (len, label) ->
            ListRow(label, onClick = { vm.update { it.copy(introLength = len) } }, trailing = { Radio(s.introLength == len) })
        }
    }
    Group {
        Toggle("Sound", if (Device.PC) null else "Only when the phone isn't on silent", s.introSound, { v -> vm.update { it.copy(introSound = v) } })
        if (!Device.PC) Toggle("Vibration", "A buzz each time the skull laughs", s.introVibration, { v -> vm.update { it.copy(introVibration = v) } })
        ListRow("Play it now", icon = FetchIcons.Play, onClick = onPreview)
    }
    Note("With ${Device.SYSTEM} animations turned off in accessibility settings, the intro never plays.")
}

// ─────────────────────────── about ───────────────────────────

@Composable
private fun AboutPage(vm: SettingsViewModel) {
    val c = Fetch.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(16.dp))
        Column(Modifier.plateAround(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("FETCH", style = Fetch.type.wordmark.copy(fontSize = Fetch.type.title.fontSize), color = c.text)
            Text("v${vm.version}", style = Fetch.type.meta, color = c.textMuted)
        }
        Spacer(Modifier.height(20.dp))
    }
    val update by vm.update.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    // Opening this page is asking, as long as asking is allowed.
    LaunchedEffect(Unit) { vm.lookForUpdate(byHand = false) }
    val asked by vm.asked.collectAsStateWithLifecycle(null)
    UpdateCard(asked, vm::install, Modifier.padding(bottom = 12.dp), vm::later, vm::askAgain)
    Group("updates") {
        // This row is where somebody comes to look, so it may say what goes on. Everywhere else a download is quiet.
        val u = update
        val left = u is UpdateState.Ready && asked == null
        if (u is UpdateState.Loading) DownloadPart(u) else ListRow(
            when (u) {
                UpdateState.Checking -> "Asking GitHub…"
                is UpdateState.Current -> if (u.checked == 0L) "Look for a newer version" else "You have the newest version"
                is UpdateState.Failed -> if (u.release == null || u.silent) u.why else "Look again"
                is UpdateState.Ready -> if (left) "Update now" else "A new update is ready"
                is UpdateState.Installing -> "Installing…"
                is UpdateState.Loading -> ""
            },
            subtitle = when (u) {
                is UpdateState.Current -> if (u.checked == 0L) null else "Checked ${Time.short(u.checked)}. ${Device.TAP} to look again"
                is UpdateState.Failed -> if (u.silent) "${Device.TAP} to try again" else "${Device.TAP} to look again"
                is UpdateState.Ready -> if (left) "It is downloaded and ready" else null
                else -> null
            },
            icon = FetchIcons.Download, onClick = { if (left) vm.install() else vm.lookForUpdate(byHand = true) },
        )
        Toggle("Look by itself", "When you open Fetch and every few hours. A new version downloads quietly. GitHub then sees your IP address, nothing else", s.checkUpdates, { v -> vm.update { it.copy(checkUpdates = v) } })
        Text("After \"$UPDATE_LATER\" ask again in", style = Fetch.type.body, color = c.text, modifier = Modifier.padding(start = 16.dp, top = 10.dp))
        val times = mapOf(15 to "15 min", 30 to "30 min", 60 to "1 h", 180 to "3 h", 1440 to "1 day")
        Choices(times.keys.toList(), s.updateAgain, { times.getValue(it) }, { m -> vm.update { it.copy(updateAgain = m) } }, Modifier.padding(horizontal = 16.dp))
    }
    Group("how it works") {
        Spec("identity", "Ed25519 + X25519 + secp256k1, generated on this ${Device.NAME}")
        Spec("handshake", "X3DH-style, code + Argon2id password proof")
        Spec("messages", "Double Ratchet, XChaCha20-Poly1305")
        Spec("groups", "Signed sender keys, peer to peer")
        Spec("transport", "Nostr relays, sealed sender, padded")
        Spec("storage", "SQLCipher, key in ${Device.KEYSTORE}")
    }
    Group("open source inside") {
        Spec("Geist, Geist Mono", "SIL Open Font License")
        Spec("Bouncy Castle", "MIT-style licence")
        Spec("ZXing", "Apache 2.0")
        Spec("SQLCipher", "BSD-style licence")
        Spec("OkHttp, AndroidX", "Apache 2.0")
        if (Device.PC) {
            Spec("Compose, Skia", "Apache 2.0, BSD-style licence")
            Spec("FFmpeg", "LGPL 2.1 or later")
            Spec("webrtc-java", "Apache 2.0")
            Spec("SQLite JDBC, JNA", "Apache 2.0")
        }
    }
}

@Composable
private fun Spec(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(label, style = Fetch.type.meta, color = Fetch.colors.textMuted, modifier = Modifier.width(96.dp).padding(top = 1.dp))
        Text(value, style = Fetch.type.small, color = Fetch.colors.textSecondary)
    }
}

/** Socket errors as a person would say them. */
internal fun friendlyRelayError(raw: String): String {
    val e = raw.lowercase()
    return when {
        "rate" in e && "limit" in e -> "rate limited, backing off"
        "timeout" in e || "timed out" in e || "after " in e && "ms" in e -> "unreachable, timed out"
        "failed to connect" in e || "unreachable" in e -> "unreachable"
        "unknownhost" in e || "unable to resolve" in e -> "address not found"
        Regex("\\b5\\d\\d\\b").containsMatchIn(e) -> "relay is down (server error)"
        Regex("\\b4\\d\\d\\b").containsMatchIn(e) -> "relay refused the connection"
        "reset" in e || "closed" in e || "eof" in e -> "connection dropped, retrying"
        "certificate" in e || "ssl" in e || "tls" in e -> "secure connection failed"
        else -> "can't connect"
    }
}
