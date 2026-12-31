package com.fetch.windows

import kotlinx.coroutines.delay
import com.fetch.core.designsystem.SceneHost
import com.fetch.core.designsystem.scenery
import android.content.Context
import androidx.activity.compose.BackStack
import androidx.activity.compose.LocalBackStack
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.LocalModels
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.fetch.core.data.Wanted
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSnackbarHost
import com.fetch.core.designsystem.FetchTheme
import com.fetch.core.designsystem.Grain
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.LocalBackShown
import com.fetch.core.designsystem.LocalCovers
import com.fetch.core.designsystem.LocalLocked
import com.fetch.core.designsystem.Mouse
import com.fetch.core.designsystem.NoticeDialog
import com.fetch.core.designsystem.scanlines
import com.fetch.core.designsystem.tintOrNull
import com.fetch.core.model.ConversationType
import com.fetch.core.model.IntroLength
import com.fetch.core.protocol.RoomKind
import com.fetch.feature.calls.CallBar
import com.fetch.feature.calls.CallsTab
import com.fetch.feature.calls.rememberCaller
import com.fetch.feature.contacts.ContactDetailScreen
import com.fetch.feature.contacts.ContactsTab
import com.fetch.feature.contacts.GroupInfoScreen
import com.fetch.feature.contacts.PickMode
import com.fetch.feature.home.HomeScreen
import com.fetch.feature.home.HomeTab
import com.fetch.feature.stories.StoriesRow
import com.fetch.feature.home.HomeViewModel
import com.fetch.feature.home.MenuTarget
import com.fetch.feature.home.ProfileMenu
import com.fetch.feature.intro.IntroScreen
import com.fetch.feature.lock.LockScreen
import com.fetch.feature.onboarding.OnboardingRoute
import com.fetch.feature.onboarding.OnboardingStep
import com.fetch.feature.onboarding.OnboardingViewModel
import com.fetch.feature.servers.ServerPage
import com.fetch.feature.servers.ServerScreen
import com.fetch.feature.servers.ServerSettingsScreen
import com.fetch.feature.servers.ServersTab
import com.fetch.feature.settings.SettingsPage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What the window needs to hear from the keyboard, whatever has the focus. */
class Keys {
    val back = BackStack()
    var search: () -> Unit = {}
    var up: () -> Boolean = { false }
    var left: () -> Unit = {}
    var right: () -> Unit = {}
    var settings: () -> Unit = {}
    /** Opens one of [Paths] in the middle. */
    var go: (String) -> Unit = {}

    /** For keys nothing in the window wanted. */
    fun press(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        return when {
            e.key == Key.Escape -> back.back() || up()
            e.isCtrlPressed && e.key == Key.B -> { if (e.isShiftPressed) right() else left(); true }
            e.isCtrlPressed && e.key == Key.K -> { search(); true }
            e.isCtrlPressed && e.key == Key.Comma -> { settings(); true }
            else -> false
        }
    }
}

/** Models of one part of the window, made with [arguments] and gone with it. */
@Composable
private fun Part(account: Account, arguments: Map<String, Any?> = emptyMap(), content: @Composable () -> Unit) = key(account, arguments) {
    val owner = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
    DisposableEffect(Unit) { onDispose { owner.viewModelStore.clear() } }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalModels provides remember { account.models(arguments) }, content = content)
}

/** The whole inside of the window. */
@Composable
fun Shell(desk: Desk, keys: Keys, grip: Grip, moves: WindowMoves, goals: MutableStateFlow<Pair<String, Goal>?>, onOpenCall: () -> Unit, intro: Boolean = true, /** The window is on the screen, not minimised or in the tray. */ seen: Boolean = true) {
    val current by desk.current.collectAsStateWithLifecycle()
    val account = current ?: return
    val state by desk.state.collectAsStateWithLifecycle()
    val settings by remember(account) { account.parts.settings.settings }.collectAsStateWithLifecycle(null)
    val s = settings ?: return Box(Modifier.fillMaxSize().background(Color.Black))
    val wanted = remember { Win.animations() }
    val watched by remember(desk) { desk.watched }.collectAsStateWithLifecycle(true)
    val animated = wanted && watched
    val scope = rememberCoroutineScope()
    var introDone by remember { mutableStateOf(!intro) }
    var preview by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf<OnboardingStep?>(null) }
    val kept = rememberSaveableStateHolder()
    val me by account.parts.identity.identity.collectAsStateWithLifecycle()
    val locked by account.parts.lock.locked.collectAsStateWithLifecycle()
    // Fixed when the account comes up: its new keys must not take the last page of the welcome away.
    var welcome by remember(account) { mutableStateOf(!account.parts.identity.hasIdentity) }
    val again = { scope.launch { desk.reopen(account) }; Unit }

    FetchTheme(Color(s.accent), s.accent2.tintOrNull(), s.tone, s.textScale / 100f, s.motion && animated) {
        CompositionLocalProvider(LocalContext provides account.context, LocalModels provides account.models, LocalBackStack provides keys.back, LocalCovers provides grip.covers) {
            with(Mouse) {
                var saving by remember { mutableStateOf(false) }
                LaunchedEffect(seen) { while (seen) { saving = Win.savesPower(); delay(30_000) } }
                SceneHost(s.scene, s.sceneStrength, s.sceneSpeed, s.sceneTinted, s.plate, running = animated && seen && !saving, Modifier.fillMaxSize()) { BoxWithConstraints(Modifier.fillMaxSize().background(Fetch.colors.bg).watched().backButton { keys.back.back() || keys.up() }) {
                    val single = maxWidth < 640.dp
                    val showsRight = !single && maxWidth >= 860.dp
                    val hidden = (locked && me != null) || welcome
                    LaunchedEffect(single, showsRight) {
                        keys.left = { desk.change { it.copy(left = !it.left) } }
                        keys.right = { desk.change { it.copy(right = !it.right) } }
                    }
                    Column(Modifier.fillMaxSize()) {
                        TitleBar(
                            grip, moves,
                            left = state.left.takeIf { !single && !hidden }, onLeft = keys.left,
                            right = state.right.takeIf { showsRight && !hidden }, onRight = keys.right,
                        )
                        Box(Modifier.weight(1f)) {
                            kept.SaveableStateProvider(account.id + System.identityHashCode(account)) {
                                key(account) {
                                    val leaving by account.leaving.collectAsStateWithLifecycle()
                                    if (!leaving) CompositionLocalProvider(LocalViewModelStoreOwner provides account.screens) {
                                        DisposableEffect(Unit) { account.onScreen.value = true; onDispose { account.onScreen.value = false } }
                                        if (welcome) Welcome(desk, account, step, onAdd = { step = it; desk.add() }, onDone = { step = null; welcome = false }, onRestored = again)
                                        // Behind the lock nothing may be read out either.
                                        else Box(if (locked) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize()) {
                                            CompositionLocalProvider(LocalLocked provides locked) { Columns(desk, account, state, keys, single, showsRight, goals, onOpenCall, onAdd = { step = it; desk.add() }, onPreview = { preview = true }, onErased = again) }
                                        }
                                        if (locked && !welcome && me != null) Row(Modifier.fillMaxSize()) {
                                            Rail(desk, account, null, null, null, emptyList(), {}, {}, {}, {}, {}, {}, onAdd = { step = it; desk.add() })
                                            Box(Modifier.weight(1f).fillMaxHeight()) { Part(account) { LockScreen(onWiped = again) } }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val farewell by desk.farewell.collectAsStateWithLifecycle()
                    farewell?.let { name -> NoticeDialog("$name was unlinked", "The phone let go of this computer, so the copy of its chats here is gone.") { desk.farewell.value = null } }
                    // It would lie over the lock, so it waits behind it like everything else.
                    CompositionLocalProvider(LocalLocked provides (locked && me != null && !welcome)) { FilePickerHost() }
                    if (s.grain) Grain(alpha = 0.035f)
                    if (s.crtEffect) Box(Modifier.fillMaxSize().scanlines(alpha = 0.12f))
                    // It leaves the title bar alone, so the window can be moved and closed meanwhile.
                    if (!introDone || preview) Box(Modifier.fillMaxSize().padding(top = 36.dp)) {
                        val length = if (preview && s.introLength == IntroLength.OFF) IntroLength.FULL else s.introLength
                        key(preview) { IntroScreen(length, s.introSound, false, onFinished = { introDone = true; preview = false }) }
                    }
                } }
            }
        }
    }
}

/** The mouse's back button. */
private fun Modifier.backButton(run: () -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); if (e.type == PointerEventType.Press && e.button == PointerButton.Back) run() }
    }
}

@Composable
private fun Welcome(desk: Desk, account: Account, step: OnboardingStep?, onAdd: (OnboardingStep) -> Unit, onDone: () -> Unit, onRestored: () -> Unit) = Row(Modifier.fillMaxSize()) {
    val others by desk.accounts.collectAsStateWithLifecycle()
    if (others.size > 1) Rail(desk, account, null, null, null, emptyList(), {}, {}, {}, {}, {}, {}, onAdd)
    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
        Box(Modifier.widthIn(max = 440.dp).fillMaxHeight()) {
            val vm: OnboardingViewModel = hiltViewModel()
            LaunchedEffect(step) { if (step != null) vm.go(step) }
            OnboardingRoute(onDone, onRestored, vm)
        }
    }
}

@Composable
private fun Columns(
    desk: Desk, account: Account, state: DeskState, keys: Keys, single: Boolean, showsRight: Boolean, goals: MutableStateFlow<Pair<String, Goal>?>,
    onOpenCall: () -> Unit, onAdd: (OnboardingStep) -> Unit, onPreview: () -> Unit, onErased: () -> Unit,
) {
    val c = Fetch.colors
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val say: (String) -> Unit = { scope.launch { snackbar.showSnackbar(it) } }
    var server by rememberSaveable { mutableStateOf<String?>(null) }
    val home: HomeViewModel = hiltViewModel()
    val homeState by home.state.collectAsStateWithLifecycle()
    val searchField = remember { FocusRequester() }
    val top by nav.currentBackStackEntryAsState()
    val empty = top == null || top?.destination?.route == Paths.NOTHING
    // The chat the middle is about, also under a page opened from it.
    val chat = top?.text("conversationId") ?: nav.previousBackStackEntry?.takeIf { top?.destination?.route == Paths.CONTACT || top?.destination?.route == Paths.SERVER_PAGE }?.text("conversationId")
    val call = rememberCaller(onStarted = onOpenCall, onProblem = say)
    val single2 by rememberUpdatedState(single)

    fun open(conversation: String, forum: Boolean = false, at: String? = null) = nav.show(if (forum) Paths.forum(conversation) else Paths.conversation(conversation, at))
    fun showServer(id: String) { server = id.ifEmpty { null }; if (single2) nav.popBackStack(Paths.NOTHING, inclusive = false) }

    val details = showsRight && state.right && chat != null && chat != MessagingEngine.SAVED
    val listOpen = if (single) empty else state.left
    LaunchedEffect(account) {
        keys.up = { if (nav.previousBackStackEntry != null) { nav.back(); true } else false }
        keys.settings = { nav.show(Paths.settings(SettingsPage.ROOT)) }
        keys.go = { nav.show(it) }
    }
    val state2 by rememberUpdatedState(state)
    fun showList() {
        server = null
        if (single2) nav.popBackStack(Paths.NOTHING, inclusive = false) else if (!state2.left) desk.change { it.copy(left = true) }
    }
    LaunchedEffect(account) {
        keys.search = {
            showList()
            scope.launch { repeat(20) { androidx.compose.runtime.withFrameNanos { }; if (runCatching { searchField.requestFocus() }.isSuccess) return@launch } }
        }
    }
    /** A card about a contact request was clicked. */
    var requests by remember { mutableStateOf(false) }
    LaunchedEffect(account) {
        goals.collect { g ->
            if (g == null || g.first != account.id) return@collect
            goals.value = null
            when (val to = g.second) {
                is Goal.Chat -> {
                    val of = Paths.serverOf(to.id)
                    server = of
                    if (to.thread != null) nav.show(Paths.thread(to.id, to.thread, to.at))
                    else open(to.id, at = to.at, forum = of != null && account.parts.servers.server(of).first()?.rooms?.firstOrNull { it.conversationId == to.id }?.room?.kind == RoomKind.FORUM)
                }
                is Goal.Server -> showServer(to.id)
                Goal.Contacts -> { showList(); requests = true }
                Goal.Update -> showList()
                is Goal.Story -> { showList(); account.parts.stories.wanted.value = Wanted(to.id, to.hearts) }
            }
        }
    }

    val list: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            Box(Modifier.weight(1f)) {
                val at = server
                if (at != null) Part(account, mapOf("serverId" to at)) {
                    CompositionLocalProvider(LocalBackShown provides false) {
                        ServerScreen(
                            onBack = { server = null },
                            onOpenRoom = { conv, forum -> open(conv, forum) },
                            onOpenPage = { page, item -> nav.show(Paths.server(at, page, item)) },
                            onJoin = { nav.show(Paths.JOIN_SERVER) },
                            onVoice = { call(it, false) },
                            open = chat,
                        )
                    }
                } else HomeScreen(
                    onOpenConversation = { open(it) },
                    onOpenFound = { f -> val root = f.threadRootId; if (root != null) nav.show(Paths.thread(f.conversationId, root, f.id)) else open(f.conversationId, at = f.id) },
                    onNewMessage = { nav.show(Paths.pick(PickMode.DIRECT)) },
                    onNewGroup = { nav.show(Paths.pick(PickMode.GROUP)) },
                    onAddContact = { nav.show(Paths.ADD_CONTACT) },
                    onMenu = { nav.go(it) },
                    stories = { _ -> StoriesRow(onOpenConversation = { open(it) }) },
                    goTo = if (account.parts.stories.wanted.collectAsStateWithLifecycle().value != null) HomeTab.MESSAGES else if (requests) HomeTab.CONTACTS else null,
                    onThere = { requests = false },
                    serversTab = { show -> ServersTab(onOpen = ::showServer, onCreate = { nav.show(Paths.CREATE_SERVER) }, onJoin = { nav.show(Paths.JOIN_SERVER) }, onShowMessage = show) },
                    callsTab = { CallsTab(onCall = call, onOpenConversation = { open(it) }, onNewCall = { nav.show(Paths.pick(PickMode.CALL)) }) },
                    contactsTab = { padding, show -> ContactsTab(onOpenContact = { nav.show(Paths.contact(it)) }, onAdd = { nav.show(Paths.ADD_CONTACT) }, onShowMessage = show, contentPadding = padding) },
                    wide = true, open = chat, searchField = searchField, vm = home,
                )
            }
            Column(Modifier.scenery()) {
                PhoneLine(account)
                Me(home, onMenu = { nav.go(it) }, onSaved = { scope.launch { open(home.openSaved()) } })
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val whole = maxWidth
        Column(Modifier.fillMaxSize()) {
            CallBar(onOpenCall)
            Row(Modifier.weight(1f)) {
                // Closing the list closes all of the left side, so that nothing but the chat is left.
                Side(listOpen, atStart = true, moves = !single) {
                    Row(Modifier.fillMaxHeight()) {
                        Rail(
                            desk, account, home, server, chat, homeState.conversations.filter { it.type == ConversationType.GROUP },
                            onHome = { server = null }, onServer = ::showServer, onGroup = { open(it) },
                            onCreate = { nav.show(Paths.CREATE_SERVER) }, onJoin = { nav.show(Paths.JOIN_SERVER) }, onNewGroup = { nav.show(Paths.pick(PickMode.GROUP)) }, onAdd = onAdd,
                            onRemove = { id -> home.removeServer(id, say) { if (server == id) server = null; if (chat != null && Paths.serverOf(chat) == id) nav.popBackStack(Paths.NOTHING, inclusive = false) } },
                            onPause = { id, off -> home.pauseServer(id, off, say) }, onStand = { id, on -> home.standIn(id, on, say) },
                        )
                        list(Modifier.width(if (single) whole - 60.dp else state.leftWidth.dp).fillMaxHeight())
                    }
                }
                if (listOpen && !single) Divider { by -> desk.change { it.copy(leftWidth = (it.leftWidth + by).coerceIn(240, 480)) } }
                // It stays there without any width while the list has the window to itself: the navigation lives in it.
                Box((if (single && empty) Modifier.width(0.dp) else Modifier.weight(1f)).fillMaxHeight()) {
                    Middle(nav, Around(
                        call = call,
                        details = { if (showsRight) desk.change { it.copy(right = !it.right) }; showsRight },
                        showServer = ::showServer, previewIntro = onPreview, erased = onErased, say = say, single = single,
                    ))
                    FetchSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
                }
                if (details) Divider { by -> desk.change { it.copy(rightWidth = (it.rightWidth - by).coerceIn(230, 420)) } }
                Side(details, atStart = false, moves = !single) {
                    Box(Modifier.width(state.rightWidth.dp).fillMaxHeight().scenery(quiet = true)) { if (chat != null) Details(account, chat, nav, call, say) }
                }
            }
        }
    }
}

private fun NavHostController.go(to: MenuTarget) = show(when (to) {
    MenuTarget.PROFILE -> Paths.settings(SettingsPage.PROFILE)
    MenuTarget.SHARE_CODE -> Paths.MY_CODE
    MenuTarget.SETTINGS, MenuTarget.SAVED -> Paths.settings(SettingsPage.ROOT)
    MenuTarget.PRIVACY -> Paths.settings(SettingsPage.PRIVACY)
    MenuTarget.APPEARANCE -> Paths.settings(SettingsPage.APPEARANCE)
    MenuTarget.RELAYS -> Paths.settings(SettingsPage.NETWORK)
    MenuTarget.ABOUT -> Paths.settings(SettingsPage.ABOUT)
})

/** A column that slides open and shut. */
@Composable
private fun Side(open: Boolean, atStart: Boolean, moves: Boolean, content: @Composable () -> Unit) {
    val time = if (moves) 180 else 0
    val from = if (atStart) Alignment.End else Alignment.Start
    AnimatedVisibility(open, enter = expandHorizontally(tween(time), from) + fadeIn(tween(time)), exit = shrinkHorizontally(tween(time), from) + fadeOut(tween(time))) { content() }
}

/** The line between two columns. It can be dragged. */
@Composable
private fun Divider(onMove: (Int) -> Unit) {
    val c = Fetch.colors
    val density = LocalDensity.current.density
    val source = remember { MutableInteractionSource() }
    val over by source.collectIsHoveredAsState()
    var rest by remember { mutableStateOf(0f) }
    Box(Modifier.width(1.dp).fillMaxHeight().background(if (over) c.strokeStrong else c.hairline)) {
        Box(
            Modifier.requiredWidth(9.dp).fillMaxHeight().hoverable(source).pointerHoverIcon(PointerIcon(java.awt.Cursor(java.awt.Cursor.E_RESIZE_CURSOR)))
                .draggable(rememberDraggableState { d -> rest += d / density; val whole = rest.toInt(); if (whole != 0) { rest -= whole; onMove(whole) } }, Orientation.Horizontal),
        )
    }
}

/** Who is in the open chat, next to it. */
@Composable
private fun Details(account: Account, chat: String, nav: NavHostController, call: (String, Boolean) -> Unit, say: (String) -> Unit) = CompositionLocalProvider(LocalBackShown provides false) {
    val server = Paths.serverOf(chat)
    when {
        server != null -> Part(account, mapOf("serverId" to server)) {
            ServerSettingsScreen(ServerPage.MEMBERS, null, onBack = {}, onOpen = { page, item -> nav.navigate(Paths.server(server, page, item)) }, onGone = {}, onOpenMessage = { _, _, _ -> })
        }
        chat.startsWith("dm:") -> Part(account, mapOf("contactId" to chat.removePrefix("dm:"))) { ContactDetailScreen(onBack = {}, onCall = { id, video -> call("dm:$id", video) }, onOpenConversation = { nav.show(Paths.conversation(it)) }) }
        else -> Part(account, mapOf("groupId" to chat)) {
            GroupInfoScreen(onBack = {}, onAddPeople = { nav.navigate(Paths.pick(PickMode.ADD_TO_GROUP, it)) }, onOpenContact = { nav.navigate(Paths.contact(it)) }, onLeft = { nav.popBackStack(Paths.NOTHING, inclusive = false) }, onShowMessage = say)
        }
    }
}

/** How it goes with the phone this account lives on, as long as there is something to say. */
@Composable
private fun PhoneLine(account: Account) {
    val c = Fetch.colors
    val p by account.parts.guest.state.collectAsStateWithLifecycle()
    if (!p.linked) return
    // It takes a moment to find out after the start.
    var patient by remember(account) { mutableStateOf(true) }
    LaunchedEffect(account) { kotlinx.coroutines.delay(12_000); patient = false }
    val text = when {
        !p.there && patient -> null
        !p.there -> "Your phone is offline" + if (p.waiting == 0) "" else " · ${p.waiting} waiting"
        p.left != null -> "Copying from your phone" + (p.left?.takeIf { it > 0 }?.let { " · $it left" } ?: "")
        else -> null
    }
    AnimatedVisibility(text != null) {
        Column(Modifier.fillMaxWidth().background(c.veil)) {
            Hairline()
            Text(text.orEmpty(), style = Fetch.type.meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp))
        }
    }
}

/** You, at the bottom of the list. */
@Composable
private fun Me(vm: HomeViewModel, onMenu: (MenuTarget) -> Unit, onSaved: () -> Unit) {
    val c = Fetch.colors
    val me by vm.me.collectAsStateWithLifecycle()
    val relays by vm.relays.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    val p = me?.profile ?: return
    Column(Modifier.fillMaxWidth().background(c.raised)) {
        Hairline()
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable(onClickLabel = "Profile and settings") { menu = true }.padding(horizontal = 8.dp, vertical = 5.dp).testTag("me"), verticalAlignment = Alignment.CenterVertically) {
                Avatar(p.displayName, p.avatar, size = 30.dp, presence = p.status)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(p.displayName, style = Fetch.type.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (relays.connected == 0) "offline" else "${relays.connected}/${relays.total} relays", style = Fetch.type.meta, color = if (relays.connected == 0) c.danger else c.textMuted, maxLines = 1)
                }
            }
            IconBtn(FetchIcons.Sliders, "Settings", { onMenu(MenuTarget.SETTINGS) }, size = 34.dp, iconSize = 17.dp)
        }
    }
    if (menu) ProfileMenu(me, relays, vm.hasPin, onStatus = { vm.setStatus(it) }, onPick = { menu = false; if (it == MenuTarget.SAVED) onSaved() else onMenu(it) }, onLock = { menu = false; vm.lockNow() }, onDismiss = { menu = false })
}
