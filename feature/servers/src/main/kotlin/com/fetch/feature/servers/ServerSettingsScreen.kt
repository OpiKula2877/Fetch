package com.fetch.feature.servers

import androidx.compose.ui.unit.Dp
import com.fetch.core.designsystem.plated
import com.fetch.core.designsystem.plate
import com.fetch.core.designsystem.Section
import com.fetch.core.designsystem.spills
import com.fetch.core.designsystem.SpillHost
import com.fetch.core.designsystem.ColourField
import com.fetch.core.designsystem.scenery
import androidx.compose.ui.graphics.Brush
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.InviteItem
import com.fetch.core.data.ServerView
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.TurnOffDialog
import com.fetch.core.designsystem.FetchSnackbarHost
import com.fetch.core.designsystem.SwitchRow
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.NameText
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.ProfileHeader
import com.fetch.core.designsystem.SectionLabel
import com.fetch.core.designsystem.Time
import com.fetch.core.designsystem.tintOrNull
import com.fetch.core.model.PresenceStatus
import com.fetch.core.protocol.MemberW
import com.fetch.core.protocol.OverrideW
import com.fetch.core.protocol.Perm
import com.fetch.core.protocol.RoleW
import com.fetch.core.protocol.RoomKind
import com.fetch.core.protocol.RoomW
import com.fetch.core.protocol.ServerOp
import com.fetch.core.protocol.ServerRules
import com.fetch.core.protocol.ServerStateW

enum class ServerPage { ROOT, OVERVIEW, ROOMS, ROOM, ROLES, ROLE, MEMBERS, MEMBER, INVITES, EMOJI, SOUNDS, EVENTS, BACKUP, BANS, LOOK, BOTS, BOT, RULE, YOU, RIGHTS, LEVELS, BADGES }

@Composable
fun ServerSettingsScreen(
    page: ServerPage,
    item: String?,
    onBack: () -> Unit,
    onOpen: (ServerPage, String?) -> Unit,
    onGone: () -> Unit,
    onOpenMessage: (conversationId: String, threadRoot: String?, messageId: String) -> Unit,
    vm: ServerViewModel = hiltViewModel(),
) {
    val view by vm.view.collectAsStateWithLifecycle()
    ServerColours(view, vm) { Settings(view, page, item, onBack, onOpen, onGone, onOpenMessage, vm) }
}

@Composable
private fun Settings(view: ServerView?, page: ServerPage, item: String?, onBack: () -> Unit, onOpen: (ServerPage, String?) -> Unit, onGone: () -> Unit, onOpenMessage: (String, String?, String) -> Unit, vm: ServerViewModel) {
    val fresh by vm.freshCode.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val c = Fetch.colors
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    val v = view
    val s = v?.state
    Box(Modifier.fillMaxSize().scenery(quiet = true)) {
        if (v != null && s != null) when (page) {
            ServerPage.ROOT -> Page("Server settings", v.name, onBack) { Root(v, s, vm, onOpen, onGone) }
            ServerPage.OVERVIEW -> Overview(v, s, vm, onBack)
            ServerPage.ROOMS -> Page("Rooms", v.name, onBack, action = { IconBtn(FetchIcons.Plus, "New room", { onOpen(ServerPage.ROOM, "new:") }) }) { Rooms(v, onOpen) }
            ServerPage.ROOM -> RoomEditor(v, s, item, vm, onBack)
            ServerPage.ROLES -> Page("Roles", v.name, onBack, action = { IconBtn(FetchIcons.Plus, "New role", { onOpen(ServerPage.ROLE, "new") }) }) { Roles(s, onOpen) }
            ServerPage.ROLE -> RoleEditor(v, s, item, vm, onBack)
            ServerPage.MEMBERS -> Page("Members", v.name, onBack) { Members(v, s, onOpen) }
            ServerPage.MEMBER -> Member(v, s, item, vm, onOpen, onBack)
            ServerPage.INVITES -> Page("Invites", v.name, onBack) { Invites(v, vm) }
            ServerPage.SOUNDS -> Page("Sounds", v.name, onBack) { SharedSounds(v, vm) }
            ServerPage.EVENTS -> Page("Events", v.name, onBack) { Events(v, vm, onOpenMessage) }
            ServerPage.EMOJI -> Page("Emoji and stickers", v.name, onBack) { Emoji(v, vm) }
            ServerPage.BACKUP -> Page("Backup host", v.name, onBack) { Backup(v, s, vm) }
            ServerPage.LOOK -> LookEditor(v, s, vm, onBack)
            ServerPage.BOTS -> Page("Bots", v.name, onBack) { BotList(v, s, onOpen) }
            ServerPage.BOT -> BotPage(v, s, item, vm, onOpen, onBack)
            ServerPage.RULE -> RuleEditor(v, s, item, vm, onBack)
            ServerPage.YOU -> YouPage(v, vm, onBack)
            ServerPage.RIGHTS -> RightsPage(v, s, item, vm, onBack)
            ServerPage.LEVELS -> LevelsPage(v, s, vm, onBack)
            ServerPage.BADGES -> BadgesPage(v, s, vm, onBack)
            ServerPage.BANS -> Page("Bans", v.name, onBack) { Bans(v, vm) }
        }
        FetchSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
    if (v != null) fresh?.let { CodeSheet(it, v.name) { vm.showCode(null) } }
}

@Composable
internal fun Page(title: String, subtitle: String, onBack: () -> Unit, action: (@Composable () -> Unit)? = null, bottom: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    SpillHost(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize().imePadding()) {
        FetchTopBar(title, subtitle = subtitle, onBack = onBack, actions = { action?.invoke() })
        Column(Modifier.weight(1f).spills().verticalScroll(rememberScrollState())) {
            content()
            Spacer(Modifier.height(24.dp).then(if (bottom == null) Modifier.navigationBarsPadding() else Modifier))
        }
        if (bottom != null) Box(Modifier.padding(16.dp).navigationBarsPadding()) { bottom() }
    } }
}

@Composable
internal fun Note(text: String) = Text(text, style = Fetch.type.small, color = Fetch.colors.textMuted, modifier = Modifier.plate().padding(horizontal = if (plated()) 10.dp else 16.dp, vertical = 8.dp))

/** What can't be taken back stands apart: under a line, or in a frame of its own. */
@Composable
internal fun Apart(gap: Dp = 12.dp, content: @Composable ColumnScope.() -> Unit) {
    Spacer(Modifier.height(gap))
    if (!plated()) Hairline()
    Section(content = content)
}

@Composable
internal fun Chevron(text: String? = null) = Row(verticalAlignment = Alignment.CenterVertically) {
    if (text != null) Text(text, style = Fetch.type.meta, color = Fetch.colors.textSecondary)
    Spacer(Modifier.width(6.dp))
    Icon(FetchIcons.ChevronRight, null, tint = Fetch.colors.icon, modifier = Modifier.size(14.dp))
}

// ───────────────────────── root ─────────────────────────

@Composable
private fun Root(v: ServerView, s: ServerStateW, vm: ServerViewModel, onOpen: (ServerPage, String?) -> Unit, onGone: () -> Unit) {
    var leaving by remember { mutableStateOf(false) }
    var stopping by remember { mutableStateOf(false) }
    if (v.isOwner) Section("power", Modifier.padding(top = 8.dp)) {
        SwitchRow(
            if (v.paused) "Server is off" else "Server is on", !v.paused, { if (it) vm.pause(false) else stopping = true }, icon = FetchIcons.Power,
            subtitle = when { !v.paused -> "It runs in the background"; v.hostOnline && !v.hosting -> "Off here, ${v.hostName ?: "the backup"} keeps it running"; v.standIn != null -> "Off here, ${v.standIn} keeps it going"; else -> "Messages wait until you turn it on" },
        )
    }
    if (stopping) TurnOffDialog(v.name, s.backup?.let { s.member(it)?.name }, { vm.pause(true) }) { stopping = false }
    Section("yours", Modifier.padding(top = 8.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text("Notify me about", style = Fetch.type.body, color = Fetch.colors.text)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL" to "Everything", "MENTIONS" to "Mentions", "NONE" to "Nothing").forEach { (k, l) -> Pill(l, v.notify == k, { vm.setNotify(k) }) }
            }
        }
        ListRow("You on this server", subtitle = v.mask?.let { if (it.ownKeys) "${it.name}, with a key of its own" else "Shown as ${it.name}" } ?: "Same as your profile", icon = FetchIcons.User, onClick = { onOpen(ServerPage.YOU, null) }, trailing = { Chevron() })
    }
    Section("server", Modifier.padding(top = 12.dp)) {
        if (v.can(Perm.MANAGE_SERVER)) ListRow("Overview", subtitle = "Name, about, picture", icon = FetchIcons.Edit, onClick = { onOpen(ServerPage.OVERVIEW, null) }, trailing = { Chevron() })
        if (v.can(Perm.CHANGE_LOOK)) ListRow("Look", subtitle = "Picture, colours, banner, background", icon = FetchIcons.Palette, onClick = { onOpen(ServerPage.LOOK, null) }, trailing = { Chevron() })
        if (v.can(Perm.MANAGE_BOTS)) ListRow("Bots", subtitle = "Timed messages, greetings, filters", icon = FetchIcons.Bot, onClick = { onOpen(ServerPage.BOTS, null) }, trailing = { Chevron("${s.bots.size}") })
        if (v.can(Perm.MANAGE_ROOMS)) ListRow("Rooms", icon = FetchIcons.Hash, onClick = { onOpen(ServerPage.ROOMS, null) }, trailing = { Chevron("${v.rooms.size}") })
        if (v.can(Perm.MANAGE_ROLES)) ListRow("Roles", icon = FetchIcons.Shield, onClick = { onOpen(ServerPage.ROLES, null) }, trailing = { Chevron("${s.roles.size - 1}") })
        ListRow("Members", icon = FetchIcons.Users, onClick = { onOpen(ServerPage.MEMBERS, null) }, trailing = { Chevron("${s.members.size}") })
        if (v.can(Perm.MANAGE_SERVER)) SwitchRow(
            "Only members", s.onlyMembers, { vm.run(ServerOp.OnlyMembers(it)) }, enabled = v.modern, icon = FetchIcons.Lock,
            subtitle = if (v.modern) "Nobody can make invites, old codes stop working" else "The host's device needs Fetch 1.1 for this",
        )
        ListRow("Levels", icon = FetchIcons.Crown, onClick = { onOpen(ServerPage.LEVELS, null) }, trailing = { Chevron(if (s.levels.off) "off" else v.level(v.me).takeIf { it > 0 }?.let { "you're $it" }) })
        if (v.can(Perm.MANAGE_ROLES)) ListRow("Badges", icon = FetchIcons.Star, onClick = { onOpen(ServerPage.BADGES, null) }, trailing = { Chevron("${s.badges.size}") })
        if (v.can(Perm.INVITE) || v.can(Perm.APPROVE)) ListRow("Invites", icon = FetchIcons.UserPlus, onClick = { onOpen(ServerPage.INVITES, null) }, trailing = { Chevron(if (s.onlyMembers) "closed" else v.requests.size.takeIf { it > 0 }?.let { "$it waiting" }) })
        ListRow("Emoji and stickers", icon = FetchIcons.Smile, onClick = { onOpen(ServerPage.EMOJI, null) }, trailing = { Chevron("${v.emoji.size + v.stickers.size}") })
        ListRow("Events", subtitle = "What is coming up", icon = FetchIcons.Calendar, onClick = { onOpen(ServerPage.EVENTS, null) }, trailing = { Chevron() })
        ListRow("Sounds", subtitle = "The board everybody shares", icon = FetchIcons.Volume, onClick = { onOpen(ServerPage.SOUNDS, null) }, trailing = { Chevron("${v.sounds.size}") })
        if (v.isOwner) ListRow("Backup host", subtitle = "Keeps the server up while this ${Device.NAME} is off", icon = FetchIcons.Storage, onClick = { onOpen(ServerPage.BACKUP, null) }, trailing = { Chevron(s.backup?.let { s.member(it)?.name }) })
        if (v.can(Perm.BAN)) ListRow("Bans", icon = FetchIcons.Lock, onClick = { onOpen(ServerPage.BANS, null) }, trailing = { Chevron("${v.bans.size}") })
        if (s.backup == v.me) ListRow("Stop being the backup host", icon = FetchIcons.Storage, onClick = { vm.run(ServerOp.AnswerBackup(false), "Your ${Device.NAME} no longer backs up this server") })
    }
    Apart { ListRow(if (v.isOwner) "Delete server" else "Leave server", icon = if (v.isOwner) FetchIcons.Trash else FetchIcons.Leave, destructive = true, onClick = { leaving = true }) }
    if (leaving) ConfirmDialog(
        title = if (v.isOwner) "Delete ${v.name}?" else "Leave ${v.name}?",
        text = if (v.isOwner) "Every member loses access and the whole history is erased from this ${Device.NAME}. This can't be undone." else "Its rooms and history go from this ${Device.NAME}. To come back you need a new invite and approval.",
        confirm = if (v.isOwner) "Delete" else "Leave", destructive = true,
        onConfirm = { vm.leave(v.isOwner, onGone) }, onDismiss = { leaving = false },
    )
}

// ───────────────────────── overview ─────────────────────────

@Composable
private fun Overview(v: ServerView, s: ServerStateW, vm: ServerViewModel, onBack: () -> Unit) {
    val c = Fetch.colors
    var name by remember { mutableStateOf(s.name) }
    var about by remember { mutableStateOf(s.about) }
    val icon = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) vm.setPicture("icon", it) }
    Page("Overview", v.name, onBack, bottom = {
        FetchButton("Save", { vm.run(ServerOp.EditServer(name, about, s.accent), "Saved") }, Modifier.fillMaxWidth(), enabled = name.isNotBlank() && (name != s.name || about != s.about))
    }) {
        Section {
            Column(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.clip(RoundedCornerShape(26.dp)).clickable(onClickLabel = "Change the picture") { icon.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Avatar(name.ifBlank { "?" }, v.icon, size = 84.dp, square = true)
                }
                Text("${Device.TAP.lowercase()} to change", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(top = 8.dp))
            }
            Column(Modifier.padding(16.dp)) {
                FetchTextField(name, { name = it.take(48) }, label = "Name")
                Spacer(Modifier.height(14.dp))
                FetchTextField(about, { about = it.take(280) }, label = "About", placeholder = "What is this place?", singleLine = false, minLines = 2)
            }
            if (v.icon != null) ListRow("Remove picture", icon = FetchIcons.Close, onClick = { vm.setPicture("icon", null) })
        }
    }
}

// ───────────────────────── rooms ─────────────────────────

@Composable
private fun Rooms(v: ServerView, onOpen: (ServerPage, String?) -> Unit) {
    v.rooms.groupBy { it.room.category }.forEach { (cat, rooms) ->
        Section(cat.ifBlank { "rooms" }.lowercase(), Modifier.padding(top = 8.dp)) { rooms.forEach { r -> ListRow(r.room.name, subtitle = if (r.private) "Private" else null, icon = roomIcon(r.room.kind), onClick = { onOpen(ServerPage.ROOM, r.room.id) }, trailing = { Chevron() }) } }
    }
}

private val SLOW = listOf(0 to "Off", 5 to "5s", 30 to "30s", 60 to "1m", 300 to "5m", 3600 to "1h")

@Composable
private fun RoomEditor(v: ServerView, s: ServerStateW, item: String?, vm: ServerViewModel, onBack: () -> Unit) {
    val c = Fetch.colors
    val existing = s.room(item.orEmpty())
    var room by remember(item) {
        mutableStateOf(existing ?: RoomW(vm.newId(), "", category = item?.removePrefix("new:")?.ifBlank { null } ?: s.rooms.firstOrNull()?.category.orEmpty(), position = (s.rooms.maxOfOrNull { it.position } ?: 0) + 1))
    }
    var deleting by remember { mutableStateOf(false) }
    var tuning by remember { mutableStateOf<RoleW?>(null) }
    val everyone = room.overrides[RoleW.EVERYONE] ?: OverrideW()
    val private = everyone.deny and Perm.VIEW != 0L
    fun set(role: String, o: OverrideW) { room = room.copy(overrides = if (o == OverrideW()) room.overrides - role else room.overrides + (role to o)) }

    Page(existing?.name ?: "New room", v.name, onBack, bottom = {
        FetchButton(if (existing == null) "Create room" else "Save", { vm.run(ServerOp.PutRoom(room), if (existing == null) null else "Saved"); if (existing == null) onBack() }, Modifier.fillMaxWidth(), enabled = room.name.isNotBlank() && room != existing)
    }) {
        Section {
            Column(Modifier.padding(16.dp)) {
                if (existing == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { RoomKind.entries.forEach { k -> Pill(k.label(), room.kind == k, { room = room.copy(kind = k) }) } }
                    Spacer(Modifier.height(16.dp))
                }
                FetchTextField(room.name, { room = room.copy(name = it.take(48)) }, label = "Name", placeholder = "general")
                Spacer(Modifier.height(14.dp))
                FetchTextField(room.topic, { room = room.copy(topic = it.take(280)) }, label = "Topic", placeholder = "Optional", singleLine = false)
                Spacer(Modifier.height(14.dp))
                FetchTextField(room.category, { room = room.copy(category = it.take(48)) }, label = "Category", placeholder = "Text")
                if (existing != null) {
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Position", style = Fetch.type.label, color = c.textSecondary, modifier = Modifier.weight(1f))
                        val order = v.rooms.map { it.room }
                        val i = order.indexOfFirst { it.id == room.id }
                        IconBtn(FetchIcons.Upload, "Move up", { order.getOrNull(i - 1)?.let { above -> swap(vm, order[i], above) } }, enabled = i > 0, iconSize = 16.dp)
                        IconBtn(FetchIcons.Download, "Move down", { order.getOrNull(i + 1)?.let { below -> swap(vm, order[i], below) } }, enabled = i in 0 until order.lastIndex, iconSize = 16.dp)
                    }
                }
                if (room.kind != RoomKind.VOICE) {
                    Spacer(Modifier.height(14.dp))
                    Text("Slow mode", style = Fetch.type.label, color = c.textSecondary)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { SLOW.forEach { (n, l) -> Pill(l, room.slowmode == n, { room = room.copy(slowmode = n) }) } }
                }
            }
        }
        Section("who can see it") {
            SwitchRow("Private room", private, subtitle = "Encrypted with its own key. Others don't even see its name.", icon = FetchIcons.Lock,
                onCheckedChange = { on -> set(RoleW.EVERYONE, if (on) everyone.copy(allow = everyone.allow and Perm.VIEW.inv(), deny = everyone.deny or Perm.VIEW) else everyone.copy(deny = everyone.deny and Perm.VIEW.inv())) })
            if (private) {
                s.roles.filter { it.id != RoleW.EVERYONE }.forEach { r ->
                    val o = room.overrides[r.id] ?: OverrideW()
                    val sees = o.allow and Perm.VIEW != 0L
                    SwitchRow(r.name, sees, icon = FetchIcons.Shield, onCheckedChange = { on -> set(r.id, if (on) o.copy(allow = o.allow or Perm.VIEW, deny = o.deny and Perm.VIEW.inv()) else o.copy(allow = o.allow and Perm.VIEW.inv())) })
                }
                Note("The owner" + (if (s.backup != null) " and the backup host" else "") + " can always read it.")
            }
        }
        Section("rules in this room") {
            s.roles.forEach { r ->
                val o = room.overrides[r.id]
                val n = o?.let { java.lang.Long.bitCount((it.allow or it.deny) and Perm.VIEW.inv()) } ?: 0
                ListRow(if (r.id == RoleW.EVERYONE) "Everyone" else r.name, onClick = { tuning = r }, trailing = { Chevron(if (n == 0) "same as server" else "$n changed") })
            }
        }
        if (existing != null) Apart { ListRow("Delete room", icon = FetchIcons.Trash, destructive = true, onClick = { deleting = true }) }
    }
    tuning?.let { r ->
        FetchSheet(onDismiss = { tuning = null }) {
            Text("${if (r.id == RoleW.EVERYONE) "Everyone" else r.name} in ${room.name.ifBlank { "this room" }}", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            MEMBER_PERMS.filter { it.first and Perm.ROOM_SCOPED != 0L && it.first != Perm.VIEW }.plus(Perm.MANAGE_MESSAGES to "Delete and pin messages").forEach { (bit, label) ->
                val o = room.overrides[r.id] ?: OverrideW()
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = Fetch.type.body, color = c.text, modifier = Modifier.weight(1f))
                    val now = when { o.allow and bit != 0L -> 1; o.deny and bit != 0L -> -1; else -> 0 }
                    listOf(-1 to "No", 0 to "Same", 1 to "Yes").forEach { (k, l) ->
                        Spacer(Modifier.width(6.dp))
                        Pill(l, now == k, { set(r.id, OverrideW(if (k == 1) o.allow or bit else o.allow and bit.inv(), if (k == -1) o.deny or bit else o.deny and bit.inv())) })
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    if (deleting) ConfirmDialog("Delete ${room.name}?", "The room and its messages disappear from every device.", "Delete", { vm.run(ServerOp.DeleteRoom(room.id)); onBack() }, { deleting = false }, destructive = true)
}

private fun swap(vm: ServerViewModel, a: RoomW, b: RoomW) {
    val (pa, pb) = if (a.position == b.position) a.position to b.position + 1 else b.position to a.position
    vm.run(ServerOp.PutRoom(a.copy(position = pa)))
    vm.run(ServerOp.PutRoom(b.copy(position = pb)))
}

// ───────────────────────── roles ─────────────────────────

internal val MEMBER_PERMS = listOf(
    Perm.VIEW to "See rooms", Perm.SEND to "Write messages", Perm.ATTACH to "Send photos and voice notes", Perm.REACT to "React",
    Perm.POLLS to "Start polls", Perm.SPEAK to "Speak in voice rooms", Perm.MENTION_ALL to "Mention @everyone",
)
internal val STAFF_PERMS = listOf(
    Perm.INVITE to "Create invites", Perm.APPROVE to "Let people in", Perm.KICK to "Remove people", Perm.BAN to "Ban people",
    Perm.MANAGE_MESSAGES to "Delete and pin messages", Perm.MANAGE_ROOMS to "Manage rooms", Perm.MANAGE_ROLES to "Manage roles",
    Perm.MANAGE_EMOJI to "Manage emoji and stickers", Perm.MANAGE_SOUNDS to "Manage sounds", Perm.EVENTS to "Plan events", Perm.MANAGE_BOTS to "Run bots",
    Perm.CHANGE_LOOK to "Change how it looks", Perm.MANAGE_SERVER to "Change name and rules",
)

@Composable
private fun Roles(s: ServerStateW, onOpen: (ServerPage, String?) -> Unit) {
    val c = Fetch.colors
    Note("Higher roles outrank lower ones. Nobody can hand out more than they hold.")
    Section {
        s.roles.sortedByDescending { it.position }.forEach { r ->
            val n = if (r.id == RoleW.EVERYONE) s.members.size else s.members.count { r.id in it.roles }
            ListRow(if (r.id == RoleW.EVERYONE) "Everyone" else r.name, onClick = { onOpen(ServerPage.ROLE, r.id) }, trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) { RoleDot(r); Chevron(people(n)) }
            })
        }
    }
    Text("", color = c.textMuted)
}

@Composable
private fun RoleDot(r: RoleW) {
    if (r.color == 0L) return
    val first = r.color.toAccent(Fetch.colors.text)
    val second = r.color2.tintOrNull() ?: first
    // Two halves: this small, a gradient would only look grey.
    Box(Modifier.size(10.dp).clip(CircleShape).background(Brush.horizontalGradient(0f to first, 0.5f to first, 0.5f to second, 1f to second)))
    Spacer(Modifier.width(8.dp))
}

@Composable
private fun RoleEditor(v: ServerView, s: ServerStateW, item: String?, vm: ServerViewModel, onBack: () -> Unit) {
    val c = Fetch.colors
    val existing = s.roles.firstOrNull { it.id == item }
    val everyone = existing?.id == RoleW.EVERYONE
    var role by remember(item) { mutableStateOf(existing ?: RoleW(vm.newId(), "", position = 1, permissions = 0)) }
    var deleting by remember { mutableStateOf(false) }
    val mine = ServerRules.permissions(s, v.me)
    Page(if (everyone) "Everyone" else existing?.name ?: "New role", v.name, onBack, bottom = {
        FetchButton(if (existing == null) "Create role" else "Save", { vm.run(ServerOp.PutRole(role), if (existing == null) null else "Saved"); if (existing == null) onBack() }, Modifier.fillMaxWidth(), enabled = role.name.isNotBlank() && role != existing)
    }) {
        if (!everyone) Section { Column(Modifier.padding(16.dp)) {
            FetchTextField(role.name, { role = role.copy(name = it.take(48)) }, label = "Name", placeholder = "Greeter")
            Spacer(Modifier.height(14.dp))
            ColourField("Colour", role.color, { role = role.copy(color = it, color2 = if (it == 0L) 0 else role.color2) }, none = true)
            if (role.color != 0L) {
                Spacer(Modifier.height(14.dp))
                ColourField("Fades into", role.color2, { role = role.copy(color2 = it) }, none = true)
                Spacer(Modifier.height(20.dp))
                NameText(s.member(v.me)?.name.orEmpty(), Fetch.type.title, first = role.color.toAccent(c.text), second = role.color2.tintOrNull())
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Rank ${role.position}", style = Fetch.type.body, color = c.text)
                    Text("Can act on people with a lower rank", style = Fetch.type.small, color = c.textMuted)
                }
                Pill("−", false, { role = role.copy(position = (role.position - 1).coerceAtLeast(1)) }, Modifier.semantics { contentDescription = "Lower rank" })
                Spacer(Modifier.width(8.dp))
                Pill("+", false, { role = role.copy(position = (role.position + 1).coerceAtMost(99)) }, Modifier.semantics { contentDescription = "Raise rank" })
            }
        } } else Note("What every member can do without any role.")
        @Composable fun perms(title: String, list: List<Pair<Long, String>>) {
            Section(title, Modifier.padding(top = 8.dp)) { list.forEach { (bit, label) ->
                SwitchRow(label, role.permissions and bit != 0L, enabled = mine and bit != 0L, onCheckedChange = { on -> role = role.copy(permissions = if (on) role.permissions or bit else role.permissions and bit.inv()) })
            } }
        }
        perms("talking", MEMBER_PERMS)
        perms("running the place", STAFF_PERMS)
        if (existing != null && !everyone) Apart { ListRow("Delete role", icon = FetchIcons.Trash, destructive = true, onClick = { deleting = true }) }
    }
    if (deleting) ConfirmDialog("Delete ${role.name}?", "People lose what this role allowed.", "Delete", { vm.run(ServerOp.DeleteRole(role.id)); onBack() }, { deleting = false }, destructive = true)
}

// ───────────────────────── members ─────────────────────────

@Composable
private fun Members(v: ServerView, s: ServerStateW, onOpen: (ServerPage, String?) -> Unit) {
    val ranked = s.members.sortedWith(compareByDescending<MemberW> { ServerRules.rank(s, it.id) }.thenBy { it.name.lowercase() })
    val (on, off) = ranked.partition { it.id in v.online }
    listOf("online · ${on.size}" to on, "offline · ${off.size}" to off).forEach { (title, list) ->
        if (list.isEmpty()) return@forEach
        SectionLabel(title, Modifier.padding(top = 8.dp))
        list.forEach { m -> MemberRow(v, s, m) { onOpen(ServerPage.MEMBER, m.id) } }
    }
    if (v.bots.isNotEmpty()) {
        SectionLabel("bots · ${v.bots.size}", Modifier.padding(top = 8.dp))
        v.bots.forEach { b -> BotRow(v, b.bot, s.member(b.bot.by)?.let { "made by ${it.name}" }.orEmpty(), if (v.can(Perm.MANAGE_BOTS)) ({ onOpen(ServerPage.BOT, b.bot.id) }) else null) }
    }
}

@Composable
private fun MemberRow(v: ServerView, s: ServerStateW, m: MemberW, onClick: () -> Unit) {
    val c = Fetch.colors
    Row(Modifier.plate().fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(m.name, v.avatar(m.id), size = 36.dp, presence = if (m.id in v.online) PresenceStatus.ONLINE else null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val (first, second) = v.colors(m.id)
            NameText(if (m.id == v.me) "${m.name} (you)" else m.name, Fetch.type.body, first = first.toAccent(c.text), second = second.tintOrNull())
            val roles = s.roles.filter { it.id in m.roles }.joinToString(", ") { it.name }
            val tags = listOfNotNull("owner".takeIf { m.id == s.owner }, "backup host".takeIf { m.id == s.backup }, roles.ifEmpty { null })
            if (tags.isNotEmpty()) Text(tags.joinToString(" · "), style = Fetch.type.meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (m.id == s.owner) Icon(FetchIcons.Crown, "Owner", tint = c.textSecondary, modifier = Modifier.size(15.dp))
    }
}

@Composable
private fun Member(v: ServerView, s: ServerStateW, id: String?, vm: ServerViewModel, onOpen: (ServerPage, String?) -> Unit, onBack: () -> Unit) {
    val c = Fetch.colors
    val m = s.member(id.orEmpty()) ?: return Page("Member", v.name, onBack) { Note("They're no longer on this server.") }
    var asking by remember { mutableStateOf<Boolean?>(null) }
    val below = m.id != v.me && m.id != s.owner && ServerRules.rank(s, m.id) < ServerRules.rank(s, v.me)
    Page(m.name, v.name, onBack) {
        val look = v.look(m.id)
        val (first, second) = v.colors(m.id)
        ProfileHeader(
            m.id, m.name, v.avatar(m.id), Modifier.padding(bottom = 20.dp), motion = v.motion(m.id), look = look,
            presence = if (m.id in v.online) PresenceStatus.ONLINE else PresenceStatus.OFFLINE,
            line = "${m.id.take(4)} ${m.id.substring(4, 8)} · here since ${Time.short(m.joinedAt)}",
            // On a server a role's colour says more than the one somebody picked for themselves.
            nameColors = if (first != 0L) first.toAccent(c.text) to second.tintOrNull() else null,
        )
        val roles = s.roles.filter { it.id != RoleW.EVERYONE }.sortedByDescending { it.position }
        if (v.can(Perm.MANAGE_ROLES) && (below || m.id == v.me)) {
            Section("roles") {
                roles.forEach { r ->
                    val has = r.id in m.roles
                    SwitchRow(r.name, has, { on -> vm.run(ServerOp.SetRoles(m.id, if (on) m.roles + r.id else m.roles - r.id)) }, enabled = r.position < ServerRules.rank(s, v.me), extra = { RoleDot(r) })
                }
            }
        } else if (m.roles.isNotEmpty()) {
            Section("roles") {
                roles.filter { it.id in m.roles }.forEach { ListRow(it.name, trailing = { RoleDot(it) }) }
            }
        }
        MemberMarks(v, s, m, vm)
        if (v.can(Perm.MANAGE_ROLES) && below) {
            Section("rights", Modifier.padding(top = 8.dp)) {
                val n = java.lang.Long.bitCount(m.allow or m.deny)
                ListRow("What ${m.name} may do", subtitle = "Set just for them, on top of roles", icon = FetchIcons.Sliders, onClick = { onOpen(ServerPage.RIGHTS, m.id) }, trailing = { Chevron(if (n == 0) "as roles say" else "$n changed") })
            }
        }
        if (below && (v.can(Perm.KICK) || v.can(Perm.BAN))) Apart {
            if (v.can(Perm.KICK)) ListRow("Revoke access", subtitle = "Coming back takes a new code and a new approval", icon = FetchIcons.Key, destructive = true, onClick = { asking = false })
            if (v.can(Perm.BAN)) ListRow("Ban", subtitle = "No code will work for them", icon = FetchIcons.Lock, destructive = true, onClick = { asking = true })
        }
    }
    asking?.let { ban ->
        ConfirmDialog(
            if (ban) "Ban ${m.name}?" else "Revoke ${m.name}'s access?",
            "The server gets new keys right away, so nothing written from now on can be read with the old ones.",
            if (ban) "Ban" else "Revoke", { vm.run(ServerOp.Kick(m.id, ban)); onBack() }, { asking = null }, destructive = true,
        )
    }
}

// ───────────────────────── invites, bans ─────────────────────────

@Composable
private fun Invites(v: ServerView, vm: ServerViewModel) {
    var creating by remember { mutableStateOf(false) }
    if (v.requests.isNotEmpty() && v.can(Perm.APPROVE)) { Spacer(Modifier.height(8.dp)); Requests(v, vm) }
    if (v.state?.onlyMembers == true) Note("Only members is on: nobody can be invited and no code works. Switch it off in the server's settings.")
    else if (v.can(Perm.INVITE)) FetchButton("New invite", { creating = true }, Modifier.fillMaxWidth().padding(16.dp), icon = FetchIcons.UserPlus)
    if (v.invites.isEmpty()) Note("No open invites.") else SectionLabel("open")
    v.invites.forEach { i -> InviteRow(i, onShow = { i.code?.let(vm::showCode) }, onRevoke = { vm.run(ServerOp.RevokeInvite(i.invite.id), "Invite revoked") }) }
    if (creating) InviteSheet(onDismiss = { creating = false }, onCreate = { u, t -> vm.invite(u, t); creating = false })
}

@Composable
private fun InviteRow(i: InviteItem, onShow: () -> Unit, onRevoke: () -> Unit) {
    val left = if (i.invite.maxUses == 0) "${i.invite.uses} used" else "${i.invite.uses}/${i.invite.maxUses} used"
    val until = when {
        !i.usable -> "expired"
        i.invite.expiresAt == 0L -> "no end"
        else -> "until ${Time.short(i.invite.expiresAt).let { d -> if (Time.startOfDay(i.invite.expiresAt) == Time.startOfDay(System.currentTimeMillis())) d else "$d ${Time.clock(i.invite.expiresAt)}" }}"
    }
    ListRow("By ${i.creator}", Modifier.plate(), subtitle = "$left · $until", icon = FetchIcons.Key, onClick = if (i.code != null && i.usable) onShow else null, trailing = {
        Row {
            if (i.code != null && i.usable) IconBtn(FetchIcons.Qr, "Show code", onShow, size = 36.dp, iconSize = 16.dp)
            IconBtn(FetchIcons.Trash, "Revoke invite", onRevoke, size = 36.dp, iconSize = 16.dp)
        }
    })
}

@Composable
private fun Bans(v: ServerView, vm: ServerViewModel) {
    if (v.bans.isEmpty()) Note("Nobody is banned.")
    v.bans.forEach { b ->
        ListRow(b.name, Modifier.plate(), subtitle = "${b.id.take(8)} · ${Time.short(b.at)}", trailing = { FetchButton("Lift", { vm.run(ServerOp.Unban(b.id), "They can ask to join again") }, secondary = true) })
    }
}

// ───────────────────────── emoji ─────────────────────────

@Composable
private fun Emoji(v: ServerView, vm: ServerViewModel) {
    val c = Fetch.colors
    val may = v.can(Perm.MANAGE_EMOJI)
    var kind by remember { mutableStateOf("emoji") }
    var name by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { vm.setPicture("$kind:$name", uri); name = "" }
    }
    Section {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Emoji · ${v.emoji.size}", kind == "emoji", { kind = "emoji" })
            Pill("Stickers · ${v.stickers.size}", kind == "sticker", { kind = "sticker" })
        }
        val all = if (kind == "emoji") v.emoji else v.stickers
        if (may) Column(Modifier.padding(horizontal = 16.dp)) {
            val ok = Regex("[a-z0-9_]{2,24}").matches(name)
            FetchTextField(name, { name = it.lowercase().filter { ch -> ch in 'a'..'z' || ch in '0'..'9' || ch == '_' }.take(24) }, label = "Name", placeholder = "skull_laugh", mono = true)
            Spacer(Modifier.height(10.dp))
            FetchButton(if (name in all) "Replace picture" else "Pick a picture", { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.fillMaxWidth(), enabled = ok, secondary = true, icon = FetchIcons.Image)
        }
        if (all.isEmpty()) Note(if (kind == "emoji") "No custom emoji yet. In a chat they're written as :name:." else "No stickers yet.")
        val side = if (kind == "emoji") 34.dp else 84.dp
        FlowRow(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            all.toSortedMap().forEach { (n, bytes) ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = may, role = Role.Button) { removing = n }.padding(4.dp)) {
                    Picture(bytes, n, Modifier.size(side))
                    Spacer(Modifier.height(4.dp))
                    Text(n, style = Fetch.type.meta, color = c.textMuted, maxLines = 1)
                }
            }
        }
    }
    removing?.let { n -> ConfirmDialog("Remove $n?", "Old messages keep its name as text.", "Remove", { vm.setPicture("$kind:$n", null) }, { removing = null }, destructive = true) }
}

@Composable
internal fun Picture(bytes: ByteArray, name: String, modifier: Modifier) {
    val bmp = remember(bytes.contentHashCode()) { runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull() }
    if (bmp != null) Image(bmp, name, modifier, contentScale = ContentScale.Fit) else Box(modifier.background(Fetch.colors.surfaceHigh))
}

// ───────────────────────── backup host ─────────────────────────

@Composable
private fun Backup(v: ServerView, s: ServerStateW, vm: ServerViewModel) {
    val c = Fetch.colors
    var asking by remember { mutableStateOf<MemberW?>(null) }
    Note("Their device needs Fetch 1.1 or newer. An older one would forget rights set for one person, and Only members, the moment it takes over.")
    Note("A second device that keeps a full copy. After 6 minutes without yours it starts hosting, and hands everything back once you return.")
    val backup = s.backup?.let(s::member)
    val invited = s.backupInvited?.let(s::member)
    if (backup != null || invited != null) {
        val m = backup ?: invited!!
        Section(if (backup != null) "standing by" else "asked, not answered yet") {
            ListRow(m.name, subtitle = if (backup != null && !v.hosting) "Hosting right now" else null, trailing = {
                FetchButton(if (backup != null) "Remove" else "Take back", { vm.run(ServerOp.SetBackup(null), "Done") }, secondary = true)
            })
        }
    }
    Section(if (backup != null) "pick somebody else" else "pick somebody you trust") {
        val rest = s.members.filter { it.id != v.me && it.id != s.backup && it.id != s.backupInvited }
        if (rest.isEmpty()) Note("Nobody else is here yet.")
        rest.forEach { m ->
            Row(Modifier.fillMaxWidth().clickable { asking = m }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(m.name, v.avatar(m.id), size = 32.dp)
                Spacer(Modifier.width(12.dp))
                Text(m.name, style = Fetch.type.body, color = c.text)
            }
        }
    }
    asking?.let { m ->
        ConfirmDialog(
            "Make ${m.name} the backup host?",
            "Their device will hold everything on this server, private rooms included, and can approve or remove people while yours is offline. They have to accept first.",
            "Ask them", { vm.run(ServerOp.SetBackup(m.id), "${m.name} was asked") }, { asking = null },
        )
    }
}
