package com.fetch.feature.contacts

import com.fetch.core.designsystem.OnPlate
import com.fetch.core.designsystem.plated
import com.fetch.core.designsystem.plate
import androidx.compose.runtime.remember
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.EmptyState
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.SectionLabel
import com.fetch.core.designsystem.Time
import com.fetch.core.designsystem.nowish
import com.fetch.core.model.Contact
import com.fetch.core.model.PresenceStatus

/** The Contacts tab: requests first, then everyone, alphabetically. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContactsTab(
    onOpenContact: (String) -> Unit,
    onAdd: () -> Unit,
    onShowMessage: (String) -> Unit,
    contentPadding: PaddingValues = PaddingValues(),
    vm: ContactsViewModel = hiltViewModel(),
) {
    val lists by vm.lists.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.messages.collect(onShowMessage) }
    LifecycleResumeEffect(lists.incoming.size) { vm.sawRequests(); onPauseOrDispose { } }
    val c = Fetch.colors
    if (lists.loaded && lists.accepted.isEmpty() && lists.incoming.isEmpty() && lists.outgoing.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(contentPadding), contentAlignment = Alignment.Center) {
            EmptyState(
                "Nobody here yet",
                "Ask someone for their code and password, or show them yours.",
                action = { FetchButton("Add contact", onAdd, icon = FetchIcons.UserPlus) },
            )
        }
        return
    }
    // Same name twice (a re-installed friend, or someone posing as one): show a slice of each key.
    val clashing = remember(lists) {
        (lists.incoming + lists.outgoing + lists.accepted).groupingBy { it.displayName.trim().lowercase() }.eachCount().filterValues { it > 1 }.keys
    }
    fun tagOf(contact: Contact) = if (contact.displayName.trim().lowercase() in clashing) keyTag(contact.id) else null
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item {
            Row(
                Modifier.plate().fillMaxWidth().clickable(onClick = onAdd).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(36.dp).background(c.surfaceHigh, androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
                    Icon(FetchIcons.UserPlus, null, tint = c.text, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Add contact", style = Fetch.type.bodyStrong, color = c.text)
                    Text("Code + password, or scan a QR", style = Fetch.type.small, color = c.textSecondary)
                }
                Icon(FetchIcons.ChevronRight, null, tint = c.icon, modifier = Modifier.size(16.dp))
            }
        }
        if (lists.incoming.isNotEmpty()) {
            item { SectionLabel("requests · ${lists.incoming.size}") }
            items(lists.incoming, key = { "in" + it.id }) { contact ->
                RequestRow(contact, tagOf(contact), onAccept = { vm.accept(contact.id) }, onDecline = { vm.decline(contact.id) }, onOpen = { onOpenContact(contact.id) })
            }
        }
        if (lists.outgoing.isNotEmpty()) {
            item { SectionLabel("waiting for them") }
            items(lists.outgoing, key = { "out" + it.id }) { contact ->
                ContactRow(contact, subtitle = "request sent ${Time.short(contact.addedAt)}", tag = tagOf(contact), onClick = { onOpenContact(contact.id) })
            }
        }
        if (lists.accepted.isNotEmpty()) {
            item { SectionLabel("contacts · ${lists.accepted.size}") }
            items(lists.accepted, key = { it.id }) { contact ->
                ContactRow(contact, subtitle = presenceLine(contact), tag = tagOf(contact), onClick = { onOpenContact(contact.id) })
            }
        }
    }
}

/** "2cec·d440": enough of a key to tell two people with one name apart. */
fun keyTag(id: String): String = id.take(4) + "·" + id.drop(4).take(4)

@Composable
fun presenceLine(contact: Contact): String = when (contact.presence) {
    PresenceStatus.ONLINE -> "online"
    PresenceStatus.IDLE -> "idle"
    PresenceStatus.DND -> "do not disturb"
    else -> Time.lastSeen(contact.lastSeen, nowish())
}

@Composable
fun ContactRow(
    contact: Contact,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tag: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = Fetch.colors
    Row(
        modifier.plate().fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(contact.displayName, contact.avatar, presence = contact.presence.takeIf { it != PresenceStatus.OFFLINE })
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(contact.displayName, style = Fetch.type.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (contact.verified) {
                    Spacer(Modifier.width(5.dp))
                    Icon(FetchIcons.Shield, "Verified", tint = c.textSecondary, modifier = Modifier.size(13.dp))
                }
                if (tag != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(tag, style = Fetch.type.meta, color = c.textMuted, maxLines = 1)
                }
            }
            if (subtitle != null) Text(subtitle, style = Fetch.type.meta, color = c.textMuted, maxLines = 1)
        }
        trailing?.invoke()
    }
}

@Composable
private fun RequestRow(contact: Contact, tag: String?, onAccept: () -> Unit, onDecline: () -> Unit, onOpen: () -> Unit) {
    val framed = plated()
    Column(Modifier.plate()) { OnPlate {
        ContactRow(
            contact,
            tag = tag,
            subtitle = contact.introducedBy?.let { "via $it · unverified" } ?: "wants to connect · ${Time.short(contact.addedAt)}",
            onClick = onOpen,
        )
        Row(Modifier.fillMaxWidth().padding(start = 64.dp, end = 16.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FetchButton("Accept", onAccept, Modifier.weight(1f))
            FetchButton("Decline", onDecline, Modifier.weight(1f), secondary = true)
        }
        if (!framed) Hairline(inset = 64.dp)
    } }
}
