package com.fetch.feature.servers

import androidx.compose.foundation.layout.wrapContentHeight
import com.fetch.core.designsystem.plate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.ServerStatus
import com.fetch.core.data.ServerSummary
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.CountBadge
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.KeyPattern
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.RemoveServerDialog
import com.fetch.core.designsystem.SectionLabel
import com.fetch.core.designsystem.ServerSheet
import com.fetch.core.designsystem.rightClick

@Composable
fun ServersTab(
    onOpen: (String) -> Unit,
    onCreate: () -> Unit,
    onJoin: () -> Unit,
    onShowMessage: (String) -> Unit,
    vm: ServersViewModel = hiltViewModel(),
) {
    val list by vm.list.collectAsStateWithLifecycle()
    var add by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf<ServerSummary?>(null) }
    var leaving by remember { mutableStateOf<ServerSummary?>(null) }
    LaunchedEffect(Unit) { vm.messages.collect(onShowMessage) }
    val servers = list ?: return
    if (servers.isEmpty()) {
        Welcome(onCreate, onJoin)
        return
    }
    val active = servers.filter { it.status == ServerStatus.ACTIVE }
    val other = servers.filter { it.status != ServerStatus.ACTIVE }
    LazyColumn(Modifier.fillMaxSize().testTag("server_list")) {
        item {
            SectionLabel("servers") { IconBtn(FetchIcons.Plus, "Add a server", { add = true }, size = 28.dp, iconSize = 16.dp) }
        }
        items(active, key = { it.id }) { s -> 
            ServerRow(s, Modifier.animateItem().plate().combinedClickable(onLongClickLabel = "More", onLongClick = { held = s }, onClick = { onOpen(s.id) }).rightClick { held = s }, onRemove = { leaving = s }.takeIf { !s.own && !s.hosting && !s.up })
        }
        if (other.isNotEmpty()) {
            item { SectionLabel("not inside") }
            items(other, key = { it.id }) { s -> WaitingRow(s, onForget = { vm.forget(s.id) }, onRetry = onJoin) }
        }
    }
    held?.let { s -> ServerSheet(s.name, s.own, { onOpen(s.id) }, { vm.forget(s.id) }, s.paused, s.backup, { vm.pause(s.id, it) }, s.free, s.standing, { vm.stand(s.id, it) }) { held = null } }
    leaving?.let { s -> RemoveServerDialog(s.name, { vm.forget(s.id) }) { leaving = null } }
    if (add) {
        FetchSheet(onDismiss = { add = false }) {
            ListRow("Create a server", subtitle = "It lives on this ${Device.NAME}", icon = FetchIcons.Plus, onClick = { add = false; onCreate() })
            ListRow("Join a server", subtitle = "With an invite code or QR", icon = FetchIcons.Key, onClick = { add = false; onJoin() })
        }
    }
}

@Composable
private fun Welcome(onCreate: () -> Unit, onJoin: () -> Unit) {
    val c = Fetch.colors
    Column(Modifier.fillMaxSize().padding(12.dp).wrapContentHeight().plate(gap = false).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        KeyPattern("fetch-servers-live-on-phones-not-in-clouds", Modifier.size(72.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)))
        Spacer(Modifier.height(18.dp))
        Text("A server of your own", style = Fetch.type.title, color = c.text)
        Spacer(Modifier.height(6.dp))
        Text(
            "It runs on your ${Device.NAME}. You decide who gets in, one by one, and you can take any key back.",
            style = Fetch.type.small, color = c.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FetchButton("Create", onCreate, icon = FetchIcons.Plus)
            FetchButton("Join", onJoin, secondary = true, icon = FetchIcons.Key)
        }
    }
}

@Composable
private fun ServerRow(s: ServerSummary, modifier: Modifier, onRemove: (() -> Unit)?) {
    val c = Fetch.colors
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = if (onRemove != null) 8.dp else 16.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(s.name, s.icon, size = 44.dp, square = true)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name, style = if (s.unread > 0) Fetch.type.bodyStrong else Fetch.type.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                HostDot(s.up, s.paused)
                Spacer(Modifier.width(6.dp))
                val host = when { s.hosting || s.standing -> "hosted here"; s.hostOnline -> "host online"; s.standIn != null -> "hosted by ${s.standIn}"; s.paused -> "turned off"; else -> "host offline" }
                Text("$host · ${people(s.members)}", style = Fetch.type.meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (s.requests > 0) {
            Text("${s.requests} waiting", style = Fetch.type.meta, color = c.text, modifier = Modifier.clip(CircleShape).background(c.surfaceHighest).padding(horizontal = 8.dp, vertical = 3.dp))
            Spacer(Modifier.width(8.dp))
        }
        if (s.unread > 0) CountBadge(s.unread)
        if (onRemove != null) IconBtn(FetchIcons.Close, "Remove ${s.name} from list", onRemove, size = 36.dp, iconSize = 16.dp)
    }
}

@Composable
private fun WaitingRow(s: ServerSummary, onForget: () -> Unit, onRetry: () -> Unit) {
    val c = Fetch.colors
    Row(Modifier.plate().fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(s.name, null, size = 44.dp, square = true)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name, style = Fetch.type.body, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            val text = when (s.status) {
                ServerStatus.PENDING -> "Waiting for the host to let you in"
                ServerStatus.DENIED -> s.note ?: "They turned your request down"
                else -> s.note?.ifEmpty { null } ?: "You're no longer on this server"
            }
            Text(text, style = Fetch.type.small, color = c.textMuted)
        }
        if (s.status != ServerStatus.PENDING) IconBtn(FetchIcons.Key, "Join with a new code", onRetry, size = 36.dp, iconSize = 16.dp)
        IconBtn(FetchIcons.Close, if (s.status == ServerStatus.PENDING) "Cancel request" else "Remove from list", onForget, size = 36.dp, iconSize = 16.dp)
    }
}

internal fun people(n: Int) = if (n == 1) "1 member" else "$n members"

@Composable
internal fun HostDot(online: Boolean, paused: Boolean = false) {
    val c = Fetch.colors
    Box(
        Modifier.size(6.dp).clip(CircleShape).background(if (online) c.text else if (paused) c.icon else c.danger),
    )
}
