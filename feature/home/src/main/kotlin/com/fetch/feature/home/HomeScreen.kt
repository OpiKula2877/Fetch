package com.fetch.feature.home

import com.fetch.core.designsystem.plate
import com.fetch.core.designsystem.plateEdge
import com.fetch.core.designsystem.scenery
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.CountBadge
import com.fetch.core.designsystem.EmptyState
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.rightClick
import com.fetch.core.designsystem.UpdateCard
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchSnackbarHost
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.SectionLabel
import com.fetch.core.designsystem.ServerSheet
import com.fetch.core.designsystem.Time
import com.fetch.core.designsystem.rgbSplit
import com.fetch.core.data.FoundMessage
import com.fetch.core.data.ServerSummary
import com.fetch.core.designsystem.FoundRow
import com.fetch.core.model.Conversation
import com.fetch.core.model.ConversationType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

enum class HomeTab(val label: String, val icon: ImageVector) {
    MESSAGES("Messages", FetchIcons.Messages),
    SERVERS("Servers", FetchIcons.Servers),
    CALLS("Calls", FetchIcons.Phone),
    CONTACTS("Contacts", FetchIcons.Users),
}

@Composable
fun HomeScreen(
    onOpenConversation: (String) -> Unit,
    onOpenFound: (FoundMessage) -> Unit,
    onNewMessage: () -> Unit,
    onNewGroup: () -> Unit,
    onAddContact: () -> Unit,
    onMenu: (MenuTarget) -> Unit,
    onOpenServer: (String) -> Unit,
    serversTab: @Composable ((String) -> Unit) -> Unit,
    callsTab: @Composable () -> Unit,
    contactsTab: @Composable (PaddingValues, (String) -> Unit) -> Unit,
    /** One column of a computer's window: servers, the profile and the app's name have their place outside. */
    wide: Boolean = false,
    /** The chat that is open next to the list. */
    open: String? = null,
    searchField: FocusRequester = remember { FocusRequester() },
    vm: HomeViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val me by vm.me.collectAsStateWithLifecycle()
    val relays by vm.relays.collectAsStateWithLifecycle()
    val servers by vm.servers.collectAsStateWithLifecycle()
    val attention by vm.serverAttention.collectAsStateWithLifecycle()
    val missed by vm.missedCalls.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()
    val batteryHint by vm.batteryHint.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(HomeTab.MESSAGES) }
    var menu by remember { mutableStateOf(false) }
    var newSheet by remember { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val snackbar = remember { SnackbarHostState() }
    val found by vm.found.collectAsStateWithLifecycle()
    LaunchedEffect(query) { vm.search(query) }
    val scope = rememberCoroutineScope()
    val c = Fetch.colors
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshBatteryHint() }

    Box(Modifier.fillMaxSize().scenery()) {
        Column(Modifier.fillMaxSize()) {
            if (wide) WideBar(query, { query = it }, searchField, onTyping = { tab = HomeTab.MESSAGES }) else TopBar(
                relays = relays,
                searching = searching,
                query = query,
                onQuery = { query = it },
                onSearch = { searching = !searching; if (!searching) query = "" },
                showSearch = tab == HomeTab.MESSAGES,
                avatar = { AvatarButton(me) { menu = true } },
                onRelays = { onMenu(MenuTarget.RELAYS) },
            )
            if (tab == HomeTab.MESSAGES && !searching && !wide) {
                Rail(
                    servers = servers,
                    onOpenServer = onOpenServer,
                    onRemoveServer = { id -> vm.removeServer(id, { scope.launch { snackbar.showSnackbar(it) } }) },
                    groups = state.conversations.filter { it.type == ConversationType.GROUP },
                    onOpen = onOpenConversation,
                    onNewGroup = onNewGroup,
                )
            }
            Box(Modifier.weight(1f)) {
                Crossfade(tab, animationSpec = tween(160), label = "tab") { t ->
                    when (t) {
                        HomeTab.MESSAGES -> MessagesTab(
                            state = state,
                            query = query,
                            found = found,
                            onOpenFound = onOpenFound,
                            update = { UpdateCard(update, vm::install, Modifier.padding(horizontal = plateEdge(), vertical = 8.dp), vm::later, vm::askAgain) },
                            batteryHint = batteryHint,
                            onDismissBattery = vm::dismissBatteryHint,
                            onOpen = onOpenConversation,
                            onNew = { newSheet = true },
                            onAddContact = onAddContact,
                            onShareCode = { onMenu(MenuTarget.SHARE_CODE) },
                            onPin = vm::setPinned,
                            onMute = vm::setMuted,
                            onDelete = vm::delete,
                            open = open,
                        )
                        HomeTab.SERVERS -> serversTab { msg -> scope.launch { snackbar.showSnackbar(msg) } }
                        HomeTab.CALLS -> callsTab()
                        HomeTab.CONTACTS -> contactsTab(PaddingValues(bottom = 8.dp)) { msg -> scope.launch { snackbar.showSnackbar(msg) } }
                    }
                }
            }
            BottomNav(tab, state, attention, missed, onSelect = { tab = it })
        }
        FetchSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp))
    }

    if (menu) {
        ProfileMenu(
            me = me,
            relays = relays,
            hasPin = vm.hasPin,
            onStatus = vm::setStatus,
            onPick = { menu = false; if (it == MenuTarget.SAVED) scope.launch { onOpenConversation(vm.openSaved()) } else onMenu(it) },
            onLock = { menu = false; vm.lockNow() },
            onDismiss = { menu = false },
        )
    }
    if (newSheet) {
        FetchSheet(onDismiss = { newSheet = false }) {
            ListRow("New message", icon = FetchIcons.Messages, onClick = { newSheet = false; onNewMessage() })
            ListRow("New group", subtitle = "Peer-to-peer, up to 32 people", icon = FetchIcons.Users, onClick = { newSheet = false; onNewGroup() })
            ListRow("Add contact", icon = FetchIcons.UserPlus, onClick = { newSheet = false; onAddContact() })
        }
    }
}

@Composable
private fun WideBar(query: String, onQuery: (String) -> Unit, field: FocusRequester, onTyping: () -> Unit) = Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
    FetchTextField(
        query, { onQuery(it); if (it.isNotEmpty()) onTyping() }, Modifier.focusRequester(field).testTag("search"), placeholder = "Search chats and messages",
        trailing = if (query.isEmpty()) null else ({ IconBtn(FetchIcons.Close, "Clear search", { onQuery("") }, size = 19.dp, iconSize = 13.dp) }),
    )
}

@Composable
private fun TopBar(
    relays: RelaySummary,
    searching: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    showSearch: Boolean,
    avatar: @Composable () -> Unit,
    onRelays: () -> Unit,
) {
    val c = Fetch.colors
    var glitch by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(9000L + Random.nextLong(9000))
            // Without frames nobody is looking, and this waits.
            withFrameMillis { }
            repeat(3) { glitch = 1.5f + Random.nextFloat() * 3f; delay(50) }
            glitch = 0f
        }
    }
    Column(Modifier.fillMaxWidth().background(c.veil).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (searching) {
                FetchTextField(
                    value = query,
                    onValueChange = onQuery,
                    placeholder = "Search chats and messages",
                    modifier = Modifier.weight(1f),
                )
            } else {
                Text("FETCH", style = Fetch.type.wordmark, color = c.text, modifier = Modifier.rgbSplit(glitch))
                Spacer(Modifier.width(12.dp))
                RelayChip(relays, onRelays)
                Spacer(Modifier.weight(1f))
            }
            if (showSearch) IconBtn(if (searching) FetchIcons.Close else FetchIcons.Search, if (searching) "Close search" else "Search", onSearch)
            avatar()
        }
    }
}

/** Relay health in one glance: a dot and "connected/total" in mono. */
@Composable
private fun RelayChip(relays: RelaySummary, onClick: () -> Unit) {
    val c = Fetch.colors
    val ok = relays.connected > 0
    val dot by animateColorAsState(if (ok) c.text else c.danger, label = "relay")
    Row(
        Modifier.clip(CircleShape).clickable(onClickLabel = "Relays", onClick = onClick).border(0.5.dp, c.stroke, CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(6.dp))
        Text(if (relays.total == 0) "offline" else "${relays.connected}/${relays.total}", style = Fetch.type.meta, color = c.textSecondary)
    }
}

/** Top rail: home, then servers and groups as squircles, then "+". */
@Composable
private fun Rail(servers: List<ServerSummary>, onOpenServer: (String) -> Unit, onRemoveServer: (String) -> Unit, groups: List<Conversation>, onOpen: (String) -> Unit, onNewGroup: () -> Unit) {
    val c = Fetch.colors
    var held by remember { mutableStateOf<ServerSummary?>(null) }
    held?.let { s -> ServerSheet(s.name, s.own, { onOpenServer(s.id) }, { onRemoveServer(s.id) }) { held = null } }
    Column(Modifier.background(c.veil)) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                RailItem(selected = true, label = "Home", onClick = {}) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(c.accent), contentAlignment = Alignment.Center) {
                        Icon(FetchIcons.Messages, null, tint = c.onAccent, modifier = Modifier.size(18.dp))
                    }
                }
            }
            items(servers, key = { "srv:${it.id}" }) { s ->
                RailItem(selected = false, label = s.name, unread = s.unread > 0 || s.requests > 0, onClick = { onOpenServer(s.id) }, onHold = { held = s }) {
                    Avatar(s.name, s.icon, size = 40.dp, square = true)
                }
            }
            if (servers.isNotEmpty() && groups.isNotEmpty()) item {
                Box(Modifier.height(40.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(width = 1.dp, height = 20.dp).background(c.stroke)) }
            }
            items(groups, key = { it.id }) { g ->
                RailItem(selected = false, label = g.title, unread = g.unread > 0 && !g.muted, onClick = { onOpen(g.id) }) {
                    Avatar(g.title, g.avatar, size = 40.dp, square = true)
                }
            }
            item {
                RailItem(selected = false, label = "New group", onClick = onNewGroup) {
                    Box(
                        Modifier.size(40.dp).dashedSquircle(c.strokeStrong),
                        contentAlignment = Alignment.Center,
                    ) { Icon(FetchIcons.Plus, null, tint = c.textSecondary, modifier = Modifier.size(18.dp)) }
                }
            }
        }
        Hairline()
    }
}

private fun Modifier.dashedSquircle(color: Color) = drawBehind {
    val stroke = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
    drawRoundRect(color, cornerRadius = CornerRadius(13.dp.toPx()), style = stroke)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RailItem(selected: Boolean, label: String, onClick: () -> Unit, unread: Boolean = false, onHold: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val c = Fetch.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .clearAndSetSemantics {
                    contentDescription = if (unread) "$label, unread" else label
                    role = Role.Button
                    if (selected) this.selected = true
                    onClick(label) { onClick(); true }
                    if (onHold != null) onLongClick("More") { onHold(); true }
                },
        ) {
            // Only the picture is cut to shape: the dot sits on its corner.
            Box(Modifier.clip(RoundedCornerShape(13.dp)).combinedClickable(role = Role.Button, onClickLabel = label, onLongClick = onHold, onClick = onClick)) { content() }
            if (unread) Box(Modifier.align(Alignment.TopEnd).offset(2.dp, (-2).dp).size(9.dp).clip(CircleShape).background(c.bg).padding(2.dp).clip(CircleShape).background(c.accent))
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.size(width = if (selected) 14.dp else 0.dp, height = 2.dp).clip(CircleShape).background(c.text))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessagesTab(
    state: HomeState,
    query: String,
    found: List<FoundMessage>,
    onOpenFound: (FoundMessage) -> Unit,
    update: @Composable () -> Unit,
    batteryHint: Boolean,
    onDismissBattery: () -> Unit,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onAddContact: () -> Unit,
    onShareCode: () -> Unit,
    onPin: (String, Boolean) -> Unit,
    onMute: (String, Boolean) -> Unit,
    onDelete: (String) -> Unit,
    open: String?,
) {
    val c = Fetch.colors
    var actions by remember { mutableStateOf<Conversation?>(null) }
    var confirmDelete by remember { mutableStateOf<Conversation?>(null) }
    val list = if (query.isBlank()) state.conversations else state.conversations.filter {
        it.title.contains(query, true) || (it.lastMessage?.contains(query, true) == true)
    }
    if (state.loaded && state.conversations.isEmpty()) {
        Column(Modifier.fillMaxSize()) {
            update()
            if (batteryHint) BatteryCard(onDismissBattery)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState(
                    "No conversations",
                    "Add someone with their code and password, or let them scan yours.",
                    action = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FetchButton("Add contact", onAddContact, icon = FetchIcons.UserPlus)
                            FetchButton("My code", onShareCode, secondary = true, icon = FetchIcons.Qr)
                        }
                    },
                )
            }
        }
        return
    }
    val clashing = remember(list) {
        list.filter { it.type == ConversationType.DIRECT }.groupingBy { it.title.trim().lowercase() }.eachCount().filterValues { it > 1 }.keys
    }
    LazyColumn(Modifier.fillMaxSize().testTag("chat_list")) {
        if (query.isBlank()) item { update() }
        if (batteryHint && query.isBlank()) item { BatteryCard(onDismissBattery) }
        item {
            SectionLabel(if (query.isBlank()) "messages" else "results · ${list.size}") {
                IconBtn(FetchIcons.Plus, "New conversation", onNew, size = 28.dp, iconSize = 16.dp)
            }
        }
        items(list, key = { it.id }) { conv ->
            ConversationRow(
                conv,
                tag = if (conv.type == ConversationType.DIRECT && conv.title.trim().lowercase() in clashing) {
                    conv.id.removePrefix("dm:").let { it.take(4) + "·" + it.drop(4).take(4) }
                } else null,
                modifier = Modifier.animateItem().plate().then(if (conv.id == open) Modifier.background(c.surfaceHigh) else Modifier).combinedClickable(onClick = { onOpen(conv.id) }, onLongClick = { actions = conv }).rightClick { actions = conv },
            )
        }
        if (query.isNotBlank() && found.isNotEmpty()) {
            item { SectionLabel("in messages · ${if (found.size == 60) "60+" else "${found.size}"}") }
            items(found, key = { "found:${it.id}" }) { f -> FoundRow("${f.place} · ${f.author}", f.text, f.at, query) { onOpenFound(f) } }
        }
    }
    actions?.let { conv ->
        FetchSheet(onDismiss = { actions = null }) {
            Text(conv.title, style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            ListRow(if (conv.pinned) "Unpin" else "Pin to top", icon = FetchIcons.Pin, onClick = { onPin(conv.id, !conv.pinned); actions = null })
            ListRow(if (conv.muted) "Unmute" else "Mute", icon = if (conv.muted) FetchIcons.Bell else FetchIcons.BellOff, onClick = { onMute(conv.id, !conv.muted); actions = null })
            ListRow("Delete chat", icon = FetchIcons.Trash, destructive = true, onClick = { confirmDelete = conv; actions = null })
        }
    }
    confirmDelete?.let { conv ->
        ConfirmDialog(
            title = "Delete chat?",
            text = "Removes the conversation with ${conv.title} from this ${Device.NAME} only.",
            confirm = "Delete",
            destructive = true,
            onConfirm = { onDelete(conv.id) },
            onDismiss = { confirmDelete = null },
        )
    }
}

@Composable
private fun ConversationRow(conv: Conversation, modifier: Modifier = Modifier, tag: String? = null) {
    val c = Fetch.colors
    val unread = conv.unread > 0
    Row(modifier.testTag("chat_row").fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        if (conv.type == ConversationType.SELF) Box(Modifier.size(44.dp).clip(CircleShape).background(c.surfaceHighest), contentAlignment = Alignment.Center) { Icon(FetchIcons.Bookmark, null, tint = c.text, modifier = Modifier.size(19.dp)) }
        else Avatar(conv.title, conv.avatar, size = 44.dp, square = conv.type == ConversationType.GROUP, presence = conv.presence)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        conv.title,
                        style = if (unread) Fetch.type.bodyStrong else Fetch.type.body,
                        color = c.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (tag != null) { Spacer(Modifier.width(8.dp)); Text(tag, style = Fetch.type.meta, color = c.textMuted, maxLines = 1) }
                    if (conv.pinned) { Spacer(Modifier.width(5.dp)); Icon(FetchIcons.Pin, "Pinned", tint = c.icon, modifier = Modifier.size(11.dp)) }
                    if (conv.muted) { Spacer(Modifier.width(5.dp)); Icon(FetchIcons.BellOff, "Muted", tint = c.icon, modifier = Modifier.size(11.dp)) }
                    if (conv.disappearingSeconds > 0) { Spacer(Modifier.width(5.dp)); Icon(FetchIcons.Timer, "Disappearing", tint = c.icon, modifier = Modifier.size(11.dp)) }
                }
                Spacer(Modifier.width(8.dp))
                Text(Time.short(conv.lastMessageAt), style = Fetch.type.meta, color = if (unread && !conv.muted) c.text else c.textMuted)
            }
            Spacer(Modifier.height(2.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (conv.typing.isNotEmpty()) {
                        TypingLine(conv)
                    } else {
                        Text(
                            (if (conv.lastMessageMine) "You: " else "") + (conv.lastMessage ?: "No messages yet"),
                            style = Fetch.type.small,
                            color = if (unread) c.textSecondary.copy(alpha = 1f) else c.textMuted,
                            fontWeight = if (unread) FontWeight(500) else null,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (unread) { Spacer(Modifier.width(8.dp)); CountBadge(conv.unread, muted = conv.muted) }
            }
        }
    }
}

/** "typing" with a blinking block caret, the one terminal flourish in the list. */
@Composable
fun TypingLine(conv: Conversation) {
    val c = Fetch.colors
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { while (true) { delay(480); withFrameMillis { }; on = !on } }
    val who = if (conv.type == ConversationType.GROUP) conv.typing.joinToString(", ") + " " else ""
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${who}typing", style = Fetch.type.small, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(3.dp))
        Box(Modifier.size(6.dp, 11.dp).background(if (on) c.text else Color.Transparent))
    }
}

@Composable
private fun BottomNav(selected: HomeTab, state: HomeState, servers: Int, missed: Int, onSelect: (HomeTab) -> Unit) {
    val c = Fetch.colors
    Column(Modifier.fillMaxWidth().background(c.veil)) {
        Hairline()
        Row(Modifier.fillMaxWidth().navigationBarsPadding().height(58.dp), verticalAlignment = Alignment.CenterVertically) {
            HomeTab.entries.forEach { t ->
                val on = t == selected
                val badge = when (t) {
                    HomeTab.MESSAGES -> state.unreadChats
                    HomeTab.CONTACTS -> state.requests
                    HomeTab.SERVERS -> servers
                    HomeTab.CALLS -> missed
                }
                val pill by animateFloatAsState(if (on) 1f else 0f, tween(180), label = "pill")
                Column(
                    Modifier.weight(1f).clickable(role = Role.Tab, onClickLabel = t.label) { onSelect(t) }.padding(vertical = 6.dp).testTag("tab_${t.name.lowercase()}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Box(Modifier.size(width = (24 + 24 * pill).dp, height = 26.dp).clip(CircleShape).background(c.surfaceHighest.copy(alpha = pill)))
                        Icon(t.icon, t.label, tint = if (on) c.text else c.textMuted, modifier = Modifier.size(19.dp))
                        if (badge > 0) {
                            CountBadge(badge, Modifier.align(Alignment.TopEnd).offset(10.dp, (-4).dp))
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(t.label, style = Fetch.type.meta, color = if (on) c.text else c.textMuted)
                }
            }
        }
    }
}

