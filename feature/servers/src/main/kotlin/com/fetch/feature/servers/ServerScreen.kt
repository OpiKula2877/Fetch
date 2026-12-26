package com.fetch.feature.servers

import com.fetch.core.designsystem.plateEdge
import com.fetch.core.designsystem.plateAround
import com.fetch.core.designsystem.plate
import com.fetch.core.designsystem.scenery
import com.fetch.core.designsystem.AccentScope
import com.fetch.core.call.CallCore
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.RoomItem
import com.fetch.core.data.ServerStatus
import com.fetch.core.data.ServerView
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.CountBadge
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.LocalBackShown
import com.fetch.core.designsystem.rightClick
import com.fetch.core.designsystem.BannerImage
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchSnackbarHost
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.NameText
import com.fetch.core.designsystem.Panel
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.SectionLabel
import com.fetch.core.designsystem.Tag
import com.fetch.core.designsystem.tintOrNull
import com.fetch.core.protocol.LookW
import com.fetch.core.protocol.Perm
import com.fetch.core.protocol.RoomKind
import com.fetch.core.protocol.ServerOp
import com.fetch.core.qr.QrCard
import kotlinx.coroutines.delay

@Composable
fun ServerScreen(
    onBack: () -> Unit,
    onOpenRoom: (conversationId: String, forum: Boolean) -> Unit,
    onOpenPage: (ServerPage, item: String?) -> Unit,
    onJoin: () -> Unit,
    onVoice: (conversationId: String) -> Unit,
    /** The room that is open next to the list, on a computer. */
    open: String? = null,
    vm: ServerViewModel = hiltViewModel(),
) {
    val view by vm.view.collectAsStateWithLifecycle()
    ServerColours(view, vm) { ServerHome(view, onBack, onOpenRoom, onOpenPage, onJoin, onVoice, open, vm) }
}

/** The server's colours on its own screens, unless they are switched off in Appearance. */
@Composable
internal fun ServerColours(v: ServerView?, vm: ServerViewModel, content: @Composable () -> Unit) {
    val on by vm.looks.collectAsStateWithLifecycle()
    AccentScope(v?.state?.accent?.takeIf { on } ?: 0, v?.state?.look?.accent2 ?: 0, content)
}

@Composable
private fun ServerHome(
    view: ServerView?,
    onBack: () -> Unit,
    onOpenRoom: (conversationId: String, forum: Boolean) -> Unit,
    onOpenPage: (ServerPage, item: String?) -> Unit,
    onJoin: () -> Unit,
    onVoice: (conversationId: String) -> Unit,
    open: String?,
    vm: ServerViewModel,
) {
    val fresh by vm.freshCode.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var inviting by remember { mutableStateOf(false) }
    val voice by vm.voice.collectAsStateWithLifecycle()
    val planned by vm.planned.collectAsStateWithLifecycle()
    var actions by remember { mutableStateOf<RoomItem?>(null) }
    val c = Fetch.colors
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    // What the notifications say is on this screen now.
    LaunchedEffect(view?.requests?.size, view?.state?.backupInvited, view?.status) { delay(400); vm.seen() }
    val v = view ?: return Box(Modifier.fillMaxSize().scenery())
    Box(Modifier.fillMaxSize().scenery()) {
        LazyColumn(Modifier.fillMaxSize().testTag("server_rooms")) {
            item { Header(v, onBack, onSettings = { onOpenPage(ServerPage.ROOT, null) }, onResume = { vm.pause(false) }, onStand = { vm.stand(it) }) }
            if (v.status != ServerStatus.ACTIVE) {
                item { Gone(v, onJoin) { vm.forget(onBack) } }
                return@LazyColumn
            }
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (v.can(Perm.INVITE) && v.state?.onlyMembers != true) FetchButton("Invite", { inviting = true }, Modifier.weight(1f), icon = FetchIcons.UserPlus)
                    FetchButton(people(v.members.size), { onOpenPage(ServerPage.MEMBERS, null) }, Modifier.weight(1f), secondary = true, icon = FetchIcons.Users)
                }
            }
            if (v.requests.isNotEmpty() && v.can(Perm.APPROVE)) item { Requests(v, vm) }
            if (v.state?.backupInvited == v.me) item { BackupAsk(vm) }
            if (planned.isNotEmpty()) item(key = "events") {
                val e = planned.first()
                ListRow(e.event.title, Modifier.plate(), subtitle = moment(e.event.at) + if (planned.size > 1) " · ${planned.size - 1} more" else "", icon = FetchIcons.Calendar, onClick = { onOpenPage(ServerPage.EVENTS, null) }, trailing = { Chevron() })
            }
            val groups = v.rooms.groupBy { it.room.category }
            groups.forEach { (category, rooms) ->
                item(key = "cat:$category") {
                    SectionLabel(category.ifBlank { "rooms" }.lowercase(), Modifier.padding(top = 8.dp)) {
                        if (v.can(Perm.MANAGE_ROOMS)) IconBtn(FetchIcons.Plus, "New room in $category", { onOpenPage(ServerPage.ROOM, "new:$category") }, size = 28.dp, iconSize = 15.dp)
                    }
                }
                items(rooms, key = { it.conversationId }) { r ->
                    val inside = voice[r.conversationId].orEmpty()
                    Column(Modifier.animateItem().plate()) {
                    RoomRow(r, inside.size, (if (r.conversationId == open) Modifier.background(c.surfaceHigh) else Modifier).combinedClickable(
                        onClick = { if (r.room.kind == RoomKind.VOICE) onVoice(r.conversationId) else onOpenRoom(r.conversationId, r.room.kind == RoomKind.FORUM) },
                        onLongClick = { actions = r },
                    ).rightClick { actions = r })
                    inside.forEach { Seated(v, it) }
                    }
                }
            }
            item { Spacer(Modifier.navigationBarsPadding().height(24.dp)) }
        }
        FetchSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
    if (inviting) InviteSheet(onDismiss = { inviting = false }, onCreate = { uses, valid -> vm.invite(uses, valid); inviting = false })
    fresh?.let { CodeSheet(it, v.name) { vm.showCode(null) } }
    actions?.let { r ->
        FetchSheet(onDismiss = { actions = null }) {
            Text(r.room.name, style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            ListRow(if (r.muted) "Unmute" else "Mute", icon = if (r.muted) FetchIcons.Bell else FetchIcons.BellOff, onClick = { vm.muteRoom(r.conversationId, !r.muted); actions = null })
            if (v.can(Perm.MANAGE_ROOMS)) ListRow("Room settings", icon = FetchIcons.Sliders, onClick = { actions = null; onOpenPage(ServerPage.ROOM, r.room.id) })
        }
    }
}

@Composable
private fun Header(v: ServerView, onBack: () -> Unit, onSettings: () -> Unit, onResume: () -> Unit, onStand: (Boolean) -> Unit) {
    val c = Fetch.colors
    val accent = (v.state?.accent ?: 0).toAccent(c.text)
    Box(Modifier.fillMaxWidth()) {
        Banner(v, v.state?.look ?: LookW(), accent, Modifier.fillMaxWidth().height(150.dp))
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp), horizontalArrangement = Arrangement.End) {
            if (LocalBackShown.current) { IconBtn(FetchIcons.Back, "Back", onBack, Modifier.clip(CircleShape).background(c.bg.copy(alpha = 0.55f)), tint = c.text); Spacer(Modifier.weight(1f)) }
            if (v.status == ServerStatus.ACTIVE) IconBtn(FetchIcons.Sliders, "Server settings", onSettings, Modifier.clip(CircleShape).background(c.bg.copy(alpha = 0.55f)), tint = c.text)
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 112.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Box(Modifier.clip(RoundedCornerShape(20.dp)).background(c.bg).padding(3.dp)) { Avatar(v.name, v.icon, size = 58.dp, square = true) }
                Spacer(Modifier.width(12.dp))
                Box(Modifier.weight(1f).padding(bottom = 4.dp)) { Column(Modifier.plateAround(10.dp, 6.dp)) {
                    NameText(v.name, Fetch.type.display, first = accent, second = v.state?.look?.accent2?.tintOrNull())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HostDot(v.up && v.status == ServerStatus.ACTIVE, v.paused)
                        Spacer(Modifier.width(6.dp))
                        Text(hostLine(v), style = Fetch.type.meta, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } }
            }
            val about = v.state?.about.orEmpty()
            if (about.isNotBlank()) Text(about, style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.padding(top = 10.dp).plateAround(10.dp, 6.dp))
            if (!v.hostOnline && v.status == ServerStatus.ACTIVE) {
                val (text, button) = when {
                    v.standing -> "You keep this server going. When its host is back, everything written here goes to them." to ("Stop" to { onStand(false) })
                    v.isOwner && v.paused -> (if (v.standIn != null) "You turned this server off. ${v.standIn} keeps it going meanwhile." else "You turned this server off. Messages wait until it is on again.") to ("Turn on" to onResume)
                    v.standIn != null -> "${v.standIn} keeps it going until the host is back. New members and settings wait until then." to null
                    v.isOwner -> "The host's device is offline. You can write; messages arrive when it's back." to null
                    v.paused -> "The owner turned this server off. Host it yourself and everybody can write here again." to ("Host it" to { onStand(true) })
                    else -> "The host's device is offline. Host it yourself, or write and your messages arrive when it's back${if (v.state?.backup != null) " or the backup takes over" else ""}." to ("Host it" to { onStand(true) })
                }
                Row(Modifier.padding(top = 10.dp).fillMaxWidth().plateAround(10.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(text, style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.weight(1f))
                    if (button != null) { Spacer(Modifier.width(12.dp)); FetchButton(button.first, button.second, secondary = v.standing) }
                }
            }
        }
    }
}

internal fun hostLine(v: ServerView): String = if (v.status != ServerStatus.ACTIVE) "no access" else when {
    v.hosting || v.standing -> if (Device.PC) "hosted here" else "hosted on this phone"
    v.hostOnline -> "hosted by ${v.hostName ?: "its owner"}"
    v.standIn != null -> "hosted by ${v.standIn}"
    v.paused -> "turned off"
    else -> "host offline"
} + " · ${v.online.count { id -> v.state?.member(id) != null }} online"

/** The server's banner, or its pattern in its colours. */
@Composable
internal fun Banner(v: ServerView, look: LookW, accent: Color, modifier: Modifier) =
    BannerImage(v.id, v.banner, accent, look.accent2.tintOrNull(), modifier, pattern = look.pattern, open = com.fetch.core.designsystem.LocalOpenSides.current)

@Composable
private fun RoomRow(r: RoomItem, inside: Int, modifier: Modifier) {
    val c = Fetch.colors
    val strong = r.unread > 0 && !r.muted
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(roomIcon(r.room.kind), r.room.kind.label(), tint = if (strong) c.text else c.icon, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(12.dp))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        Text(r.room.name, style = if (strong) Fetch.type.bodyStrong else Fetch.type.body, color = if (strong) c.text else c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (r.private) { Spacer(Modifier.width(6.dp)); Icon(FetchIcons.Lock, "Private", tint = c.icon, modifier = Modifier.size(11.dp)); Spacer(Modifier.width(6.dp)); Tag("encrypted") }
        if (r.muted) { Spacer(Modifier.width(6.dp)); Icon(FetchIcons.BellOff, "Muted", tint = c.icon, modifier = Modifier.size(11.dp)) }
        }
        if (r.unread > 0) CountBadge(r.unread, muted = r.muted)
        if (r.room.kind == RoomKind.VOICE) Text(if (inside == 0) "empty" else "$inside/${CallCore.MAX_PEOPLE}", style = Fetch.type.meta, color = if (inside == 0) c.textMuted else c.text)
    }
}

/** Somebody in a voice room. The frame lights up while they speak, if we are in there too. */
@Composable
private fun Seated(v: ServerView, s: Sitting) {
    val c = Fetch.colors
    val name = v.state?.member(s.id)?.name ?: return
    Row(Modifier.fillMaxWidth().padding(start = 45.dp, end = 16.dp, top = 3.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(name, v.avatar(s.id), size = 24.dp, ring = s.speaking)
        Spacer(Modifier.width(10.dp))
        Text(if (s.id == v.me) "You" else name, style = Fetch.type.small, color = if (s.speaking) c.text else c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (s.muted) Icon(FetchIcons.MicOff, "Muted", tint = c.icon, modifier = Modifier.size(13.dp))
    }
}

internal fun roomIcon(kind: RoomKind) = when (kind) {
    RoomKind.TEXT -> FetchIcons.Hash
    RoomKind.VOICE -> FetchIcons.Volume
    RoomKind.FORUM -> FetchIcons.Messages
}

@Composable
internal fun Requests(v: ServerView, vm: ServerViewModel) {
    val c = Fetch.colors
    Panel(Modifier.padding(horizontal = plateEdge(), vertical = 6.dp)) {
        Text("// at the door", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(start = 14.dp, top = 12.dp, bottom = 4.dp))
        v.requests.forEachIndexed { i, r ->
            if (i > 0) Hairline(inset = 14.dp)
            val inviter = v.invites.firstOrNull { it.invite.id == r.inviteId }?.creator
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(r.name, null, size = 36.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.name, style = Fetch.type.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(r.id.take(8), inviter?.let { "invited by $it" }).joinToString(" · "), style = Fetch.type.meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconBtn(FetchIcons.Close, "Turn ${r.name} away", { vm.run(ServerOp.Decide(r.id, false)) }, tint = c.textSecondary)
                IconBtn(FetchIcons.Check, "Let ${r.name} in", { vm.run(ServerOp.Decide(r.id, true)) }, Modifier.clip(CircleShape).background(c.accent), tint = c.onAccent, size = 34.dp, iconSize = 17.dp)
            }
        }
    }
}

@Composable
private fun BackupAsk(vm: ServerViewModel) {
    val c = Fetch.colors
    Panel(Modifier.padding(horizontal = plateEdge(), vertical = 6.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text("Be the backup host?", style = Fetch.type.bodyStrong, color = c.text)
            Spacer(Modifier.height(4.dp))
            Text(
                "When the owner's device goes offline, yours keeps the server running. It stores every room, private ones too, and uses some ${if (Device.PC) "disk space" else "battery"} and data.",
                style = Fetch.type.small, color = c.textSecondary,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FetchButton("Accept", { vm.run(ServerOp.AnswerBackup(true), "Thanks. Your ${Device.NAME} steps in when needed.") })
                FetchButton("No thanks", { vm.run(ServerOp.AnswerBackup(false)) }, secondary = true)
            }
        }
    }
}

@Composable
private fun Gone(v: ServerView, onJoin: () -> Unit, onForget: () -> Unit) {
    val c = Fetch.colors
    Column(Modifier.fillMaxWidth().padding(12.dp).plate(gap = false).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(v.note?.ifEmpty { null } ?: "You're not on this server", style = Fetch.type.title, color = c.text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        val banned = v.note.orEmpty().startsWith("You were banned")
        Text(if (banned) "No code will work until someone there lifts the ban." else "To come back you need a new invite and a new approval.", style = Fetch.type.small, color = c.textSecondary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!banned) FetchButton("Enter a code", onJoin, icon = FetchIcons.Key)
            FetchButton("Remove from list", onForget, secondary = true)
        }
    }
}

private const val HOUR = 3_600_000L

@Composable
internal fun InviteSheet(onDismiss: () -> Unit, onCreate: (Int, Long) -> Unit) {
    val c = Fetch.colors
    var uses by remember { mutableStateOf(1) }
    var valid by remember { mutableStateOf(24 * HOUR) }
    FetchSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("New invite", style = Fetch.type.title, color = c.text)
            Text("The code lets someone knock. They're in only after you approve them.", style = Fetch.type.small, color = c.textSecondary)
            Spacer(Modifier.height(16.dp))
            Text("People", style = Fetch.type.label, color = c.textSecondary)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1 to "1", 5 to "5", 25 to "25", 0 to "No limit").forEach { (n, l) -> Pill(l, uses == n, { uses = n }) }
            }
            Spacer(Modifier.height(16.dp))
            Text("Works for", style = Fetch.type.label, color = c.textSecondary)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(HOUR to "1 hour", 24 * HOUR to "1 day", 7 * 24 * HOUR to "7 days", 0L to "Forever").forEach { (n, l) -> Pill(l, valid == n, { valid = n }) }
            }
            Spacer(Modifier.height(20.dp))
            FetchButton("Create code", { onCreate(uses, valid) }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun CodeSheet(code: String, server: String, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    FetchSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            QrCard(code, Modifier.widthIn(max = 220.dp).fillMaxWidth())
            Spacer(Modifier.height(14.dp))
            Text("Invite to $server", style = Fetch.type.title, color = c.text)
            Spacer(Modifier.height(8.dp))
            Text(code, style = Fetch.type.mono, color = c.textSecondary, textAlign = TextAlign.Center, modifier = Modifier.testTag("invite_code"))
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FetchButton(if (copied) "Copied" else "Copy", { clipboard.setText(AnnotatedString(code)); copied = true }, Modifier.weight(1f), icon = FetchIcons.Copy)
                if (!Device.PC) FetchButton("Share", {
                    Device.share(context, "Join $server on Fetch. Open Servers, Join, and paste:\n$code", "Share the invite")
                }, Modifier.weight(1f), secondary = true, icon = FetchIcons.Share)
            }
        }
    }
}
