package com.fetch.windows

import com.fetch.core.designsystem.scenery
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.ServerSummary
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.CountBadge
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.ServerSheet
import com.fetch.core.designsystem.rightClick
import com.fetch.core.model.Conversation
import com.fetch.feature.home.HomeViewModel
import com.fetch.feature.onboarding.OnboardingStep

/** The narrow strip at the very left: home, servers, groups, and the accounts at the bottom. */
@Composable
fun Rail(
    desk: Desk, account: Account, vm: HomeViewModel?, server: String?, chat: String?, groups: List<Conversation>,
    onHome: () -> Unit, onServer: (String) -> Unit, onGroup: (String) -> Unit, onCreate: () -> Unit, onJoin: () -> Unit, onNewGroup: () -> Unit, onAdd: (OnboardingStep) -> Unit, onRemove: (String) -> Unit = {}, onPause: (String, Boolean) -> Unit = { _, _ -> }, onStand: (String, Boolean) -> Unit = { _, _ -> },
) {
    val c = Fetch.colors
    val servers: List<ServerSummary> = vm?.servers?.collectAsStateWithLifecycle()?.value.orEmpty()
    var adding by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf<ServerSummary?>(null) }
    Column(Modifier.width(60.dp).fillMaxHeight().scenery().background(c.raised.copy(alpha = 0.45f)).testTag("rail"), horizontalAlignment = Alignment.CenterHorizontally) {
        LazyColumn(Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vm != null) {
                item { RailItem("Home", server == null, onClick = onHome) {
                    Box(Modifier.size(38.dp).background(if (server == null) c.accent else c.surfaceHighest), contentAlignment = Alignment.Center) { Canvas(Modifier.size(19.dp, 17.dp)) { bubble(if (server == null) c.onAccent else c.textSecondary, 0f, 0f, size.width) } }
                } }
                items(servers, key = { "srv:${it.id}" }) { s -> RailItem(s.name, s.id == server, s.unread > 0 || s.requests > 0, Modifier.animateItem().rightClick { held = s }, { onServer(s.id) }) { Avatar(s.name, s.icon, size = 38.dp, square = true) } }
                if (groups.isNotEmpty()) item { Box(Modifier.width(60.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(20.dp, 1.dp).background(c.stroke)) } }
                items(groups, key = { it.id }) { g -> RailItem(g.title, g.id == chat, g.unread > 0 && !g.muted, Modifier.animateItem(), { onGroup(g.id) }) { Avatar(g.title, g.avatar, size = 38.dp, square = true) } }
                item { RailItem("Add a server or a group", false, onClick = { adding = true }) {
                    Box(Modifier.size(38.dp).border(1.dp, c.stroke, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { Icon(FetchIcons.Plus, null, tint = c.textSecondary, modifier = Modifier.size(16.dp)) }
                } }
            }
        }
        Switcher(desk, account, onAdd)
    }
    held?.let { s -> ServerSheet(s.name, s.own, { onServer(s.id) }, { onRemove(s.id) }, s.paused, s.backup, { onPause(s.id, it) }, s.free, s.standing, { onStand(s.id, it) }) { held = null } }
    if (adding) FetchSheet({ adding = false }) {
        ListRow("Create a server", icon = FetchIcons.Servers, onClick = { adding = false; onCreate() })
        ListRow("Join with a code", icon = FetchIcons.Key, onClick = { adding = false; onJoin() })
        ListRow("New group", subtitle = "Peer-to-peer, up to 32 people", icon = FetchIcons.Users, onClick = { adding = false; onNewGroup() })
    }
}

/** A picture with a mark at the window's edge: short under the mouse or when something is new, long when it is open. */
@Composable
private fun RailItem(label: String, on: Boolean, unread: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    val c = Fetch.colors
    val source = remember { MutableInteractionSource() }
    val over by source.collectIsHoveredAsState()
    val mark by animateDpAsState(if (on) 22.dp else if (over) 14.dp else if (unread) 6.dp else 0.dp, label = "mark")
    Hint(label, modifier, aside = true) {
        Box(Modifier.width(60.dp).height(38.dp).semantics { contentDescription = if (unread) "$label, unread" else label; selected = on }, contentAlignment = Alignment.Center) {
            Box(Modifier.align(Alignment.CenterStart).offset((-2).dp).size(5.dp, mark).clip(CircleShape).background(c.text))
            Box(Modifier.clip(RoundedCornerShape(12.dp)).hoverable(source).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)) { content() }
        }
    }
}

/** Who you are right now, and everybody else you can be on this computer. */
@Composable
private fun Switcher(desk: Desk, account: Account, onAdd: (OnboardingStep) -> Unit) {
    val c = Fetch.colors
    val all by desk.accounts.collectAsStateWithLifecycle()
    val me by account.parts.identity.identity.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val elsewhere = all.filter { it !== account }.sumOf { it.waiting.collectAsStateWithLifecycle().value }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(20.dp, 1.dp).background(c.stroke))
        Hint("Accounts", aside = true) {
            Box(Modifier.padding(vertical = 10.dp)) {
                val name = me?.profile?.displayName
                Box(Modifier.size(38.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Accounts") { open = true }.semantics { contentDescription = "Accounts" }.testTag("accounts").border(1.dp, c.strokeStrong, CircleShape).padding(3.dp)) {
                    if (name != null) Avatar(name, me?.profile?.avatar, size = 32.dp) else Box(Modifier.size(32.dp).clip(CircleShape).background(c.surfaceHighest), contentAlignment = Alignment.Center) { Icon(FetchIcons.UserPlus, null, tint = c.textSecondary, modifier = Modifier.size(15.dp)) }
                }
                if (elsewhere > 0) CountBadge(elsewhere, Modifier.align(Alignment.TopEnd).offset(4.dp, (-3).dp))
            }
        }
    }
    if (open) FetchSheet({ open = false }) {
        all.filter { it.parts.identity.identity.collectAsStateWithLifecycle().value != null }.forEach { a -> AccountRow(a, a === account) { open = false; desk.select(a.id) } }
        Hairline(Modifier.padding(vertical = 6.dp))
        ListRow("Link my phone", subtitle = "The account you have there, on this computer too", icon = FetchIcons.Computer, onClick = { open = false; onAdd(OnboardingStep.LINK) })
        ListRow("New account", subtitle = "With keys of its own, only on this computer", icon = FetchIcons.UserPlus, onClick = { open = false; onAdd(OnboardingStep.NAME) })
        ListRow("Restore from backup", icon = FetchIcons.Download, onClick = { open = false; onAdd(OnboardingStep.RESTORE) })
    }
}

@Composable
private fun AccountRow(a: Account, on: Boolean, onClick: () -> Unit) {
    val c = Fetch.colors
    val me = a.parts.identity.identity.collectAsStateWithLifecycle().value ?: return
    val waiting by a.waiting.collectAsStateWithLifecycle()
    val connected by a.parts.engine.connected.collectAsStateWithLifecycle()
    val phone by a.parts.guest.state.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Switch to ${me.profile.displayName}", onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(me.profile.displayName, me.profile.avatar, size = 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(me.profile.displayName, style = Fetch.type.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val where = if (phone.linked) (if (phone.there) "on ${phone.name}" else "${phone.name} is offline") else if (connected) "on this computer" else "offline"
            Text(me.id.take(8).chunked(4).joinToString(" ") + " · $where", style = Fetch.type.meta, color = c.textMuted, maxLines = 1)
        }
        if (waiting > 0 && !on) CountBadge(waiting)
        if (on) Icon(FetchIcons.Check, "Open now", tint = c.text, modifier = Modifier.size(16.dp))
    }
}
