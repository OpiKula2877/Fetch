package com.fetch.feature.contacts

import com.fetch.core.designsystem.plateEdge
import com.fetch.core.designsystem.plateAround
import com.fetch.core.designsystem.plate
import com.fetch.core.designsystem.scenery
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.EmptyState
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.Panel
import com.fetch.core.designsystem.SectionLabel
import com.fetch.core.model.GroupRole

enum class PickMode { DIRECT, CALL, GROUP, ADD_TO_GROUP;
    /** One tap on a person is the whole choice. */
    val single get() = this == DIRECT || this == CALL
}

/** Contact picker for a new chat, a new group, or adding people to a group. */
@Composable
fun PickContactsScreen(
    mode: PickMode,
    onBack: () -> Unit,
    onDone: (String) -> Unit,
    onAddContact: () -> Unit,
    vm: PickContactsViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val c = Fetch.colors
    LaunchedEffect(Unit) { vm.done.collect(onDone) }
    val title = when (mode) {
        PickMode.DIRECT -> "New message"
        PickMode.CALL -> "Call someone"
        PickMode.GROUP -> "New group"
        PickMode.ADD_TO_GROUP -> "Add people"
    }
    Column(Modifier.fillMaxSize().scenery(quiet = true).imePadding()) {
        FetchTopBar(title, subtitle = if (!mode.single) "${state.selected.size} selected" else null, onBack = onBack)
        if (mode == PickMode.GROUP) {
            FetchTextField(
                value = state.title,
                onValueChange = vm::setTitle,
                placeholder = "Group name",
                modifier = Modifier.padding(16.dp),
            )
        }
        if (state.contacts.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState(
                    if (mode == PickMode.ADD_TO_GROUP) "Everyone's already in" else "No contacts yet",
                    "People appear here once they accept your request.",
                    action = if (mode != PickMode.ADD_TO_GROUP) ({ FetchButton("Add contact", onAddContact, icon = FetchIcons.UserPlus) }) else null,
                )
            }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                if (mode.single) {
                    item { SectionLabel("contacts") }
                }
                items(state.contacts, key = { it.id }) { contact ->
                    val selected = contact.id in state.selected
                    ContactRow(
                        contact,
                        subtitle = presenceLine(contact),
                        onClick = { if (mode.single) vm.openDirect(contact.id) else vm.toggle(contact.id) },
                        trailing = if (mode.single) null else ({ Check(selected) }),
                    )
                }
            }
        }
        if (!mode.single) {
            state.error?.let { Text(it, style = Fetch.type.small, color = c.danger, modifier = Modifier.padding(horizontal = 16.dp).plateAround(10.dp, 6.dp)) }
            FetchButton(
                if (mode == PickMode.GROUP) "Create group" else "Add",
                if (mode == PickMode.GROUP) vm::createGroup else vm::addToGroup,
                Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding(),
                enabled = state.selected.isNotEmpty() && (mode != PickMode.GROUP || state.title.isNotBlank()) && !state.busy,
                loading = state.busy,
            )
        }
    }
}

@Composable
private fun Check(on: Boolean) {
    val c = Fetch.colors
    Box(
        Modifier.size(20.dp).clip(CircleShape).background(if (on) c.accent else c.bg).border(1.dp, if (on) c.accent else c.strokeStrong, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Icon(FetchIcons.Check, null, tint = c.onAccent, modifier = Modifier.size(13.dp))
    }
}

@Composable
fun GroupInfoScreen(
    onBack: () -> Unit,
    onAddPeople: (String) -> Unit,
    onOpenContact: (String) -> Unit,
    onLeft: () -> Unit,
    onShowMessage: (String) -> Unit,
    vm: GroupInfoViewModel = hiltViewModel(),
) {
    val detail by vm.detail.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val c = Fetch.colors
    var renaming by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var memberMenu by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.messages.collect(onShowMessage) }
    val d = detail ?: return
    val admin = d.myRole == GroupRole.OWNER || d.myRole == GroupRole.ADMIN
    Column(Modifier.fillMaxSize().scenery(quiet = true)) {
        FetchTopBar("Group info", onBack = onBack)
        LazyColumn(Modifier.weight(1f)) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 12.dp).plate(gap = false).padding(horizontal = 18.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Avatar(d.conversation.title, d.conversation.avatar, size = 84.dp, square = true)
                    Spacer(Modifier.height(12.dp))
                    Text(d.conversation.title, style = Fetch.type.display, color = c.text)
                    Text("${members.size} members · peer-to-peer · end-to-end", style = Fetch.type.meta, color = c.textMuted)
                }
            }
            if (admin && !d.left) {
                item {
                    Panel(Modifier.padding(horizontal = plateEdge())) {
                        ListRow("Add people", icon = FetchIcons.UserPlus, onClick = { onAddPeople(vm.groupId) })
                        ListRow("Rename group", icon = FetchIcons.Edit, onClick = { renaming = true })
                    }
                }
            }
            item { SectionLabel("members · ${members.size}", Modifier.padding(top = 12.dp)) }
            items(members, key = { it.id }) { m ->
                val role = when (m.role) {
                    GroupRole.OWNER -> "owner"
                    GroupRole.ADMIN -> "admin"
                    GroupRole.MEMBER -> null
                }
                ListRow(
                    title = m.displayName,
                    modifier = Modifier.plate(),
                    subtitle = listOfNotNull(role, m.introducedBy?.let { "added by $it" }, if (m.verified) "verified" else null).joinToString(" · ").ifEmpty { null },
                    onClick = if (m.id == vm.myId) null else ({ if (admin) memberMenu = m.id else onOpenContact(m.id) }),
                )
            }
            item {
                if (!d.left) {
                    Panel(Modifier.padding(horizontal = plateEdge(), vertical = 16.dp)) { ListRow("Leave group", icon = FetchIcons.Leave, destructive = true, onClick = { leaving = true }) }
                } else {
                    Text("You left this group.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(6.dp).plate(gap = false).padding(10.dp))
                }
            }
        }
    }
    if (renaming) {
        var name by remember { mutableStateOf(d.conversation.title) }
        FetchSheet(onDismiss = { renaming = false }) {
            Column(Modifier.padding(16.dp)) {
                Text("Rename group", style = Fetch.type.title, color = c.text)
                Spacer(Modifier.height(12.dp))
                FetchTextField(name, { name = it.take(64) }, placeholder = "Group name")
                Spacer(Modifier.height(12.dp))
                FetchButton("Save", { vm.rename(name); renaming = false }, Modifier.fillMaxWidth(), enabled = name.isNotBlank())
            }
        }
    }
    memberMenu?.let { id ->
        val m = members.firstOrNull { it.id == id }
        if (m != null) {
            FetchSheet(onDismiss = { memberMenu = null }) {
                Text(m.displayName, style = Fetch.type.title, color = c.text, modifier = Modifier.padding(16.dp))
                ListRow("View profile", icon = FetchIcons.User, onClick = { memberMenu = null; onOpenContact(id) })
                if (m.role != GroupRole.OWNER && d.myRole == GroupRole.OWNER) {
                    ListRow(
                        if (m.role == GroupRole.ADMIN) "Remove admin" else "Make admin",
                        icon = FetchIcons.Shield,
                        onClick = { vm.setAdmin(id, m.role != GroupRole.ADMIN); memberMenu = null },
                    )
                }
                if (m.role != GroupRole.OWNER) {
                    ListRow("Remove from group", icon = FetchIcons.Close, destructive = true, onClick = { vm.remove(id); memberMenu = null })
                }
            }
        }
    }
    if (leaving) {
        ConfirmDialog(
            title = "Leave ${d.conversation.title}?",
            text = "You'll stop receiving its messages. History stays on this ${Device.NAME}.",
            confirm = "Leave",
            destructive = true,
            onConfirm = { vm.leave(); onLeft() },
            onDismiss = { leaving = false },
        )
    }
}
