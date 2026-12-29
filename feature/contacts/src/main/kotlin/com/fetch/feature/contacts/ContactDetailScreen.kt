package com.fetch.feature.contacts

import com.fetch.core.designsystem.plateAround
import com.fetch.core.designsystem.spills
import com.fetch.core.designsystem.SpillHost
import com.fetch.core.designsystem.StreakFigures
import com.fetch.core.designsystem.scenery
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.ProfileHeader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.Panel
import com.fetch.core.designsystem.Time
import com.fetch.core.model.ContactState
import com.fetch.core.model.Rank

@Composable
fun ContactDetailScreen(onBack: () -> Unit, onOpenConversation: (String) -> Unit, onCall: (contactId: String, video: Boolean) -> Unit, vm: ContactDetailViewModel = hiltViewModel()) {
    val contact by vm.contact.collectAsStateWithLifecycle()
    val run by vm.run.collectAsStateWithLifecycle()
    val c = Fetch.colors
    var naming by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.opened.collect(onOpenConversation) }
    val p = contact
    // Friends only: about everybody else we know no days.
    val rank = p?.takeIf { it.state == ContactState.ACCEPTED }?.let { Rank.of(run?.most ?: 0, it.look.rank) }
    SpillHost(Modifier.fillMaxSize().scenery(quiet = true)) { Column(Modifier.fillMaxSize()) {
        FetchTopBar(p?.displayName ?: "", onBack = onBack)
        if (p == null) return@Column
        Column(Modifier.weight(1f).spills().verticalScroll(rememberScrollState())) {
            ProfileHeader(p.id, p.displayName, p.avatar, banner = p.banner, motion = p.motion, look = p.look, presence = p.presence, line = presenceLine(p), about = p.about, rank = rank) {
                if (p.realName != p.displayName) {
                    Spacer(Modifier.height(6.dp))
                    Text("calls themselves ${p.realName}", style = Fetch.type.meta, color = c.textMuted)
                }
                if (p.introducedBy != null) {
                    Spacer(Modifier.height(6.dp))
                    Text("added by ${p.introducedBy} · not verified by you", style = Fetch.type.meta, color = c.textMuted)
                }
            }
            Column(Modifier.padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(24.dp))
            when (p.state) {
                ContactState.ACCEPTED -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FetchButton("Message", vm::message, Modifier.fillMaxWidth(), icon = FetchIcons.Messages)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FetchButton("Call", { onCall(p.id, false) }, Modifier.weight(1f), secondary = true, icon = FetchIcons.Phone)
                        FetchButton("Video", { onCall(p.id, true) }, Modifier.weight(1f), secondary = true, icon = FetchIcons.Video)
                    }
                }
                ContactState.INCOMING_REQUEST -> FetchButton("Accept request", vm::accept, Modifier.fillMaxWidth())
                ContactState.OUTGOING_REQUEST -> Text(
                    "Request sent ${Time.short(p.addedAt)}. It arrives when they come online.",
                    modifier = Modifier.plateAround(),
                    style = Fetch.type.small,
                    color = c.textSecondary,
                )
                else -> {}
            }
            run?.takeIf { p.state == ContactState.ACCEPTED }?.let { s ->
                Spacer(Modifier.height(24.dp))
                Panel { Column(Modifier.padding(16.dp)) {
                    Text("// photos of the day", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(bottom = 12.dp))
                    StreakFigures(vm.current(s), s.most, s.seen, rank = rank)
                } }
            }
            if (p.state == ContactState.ACCEPTED) {
                Spacer(Modifier.height(24.dp))
                SafetyPanel(p.safetyCode, p.verified, p.displayName, onToggle = { vm.setVerified(!p.verified) })
            }
            Spacer(Modifier.height(16.dp))
            Panel {
                Text("// key", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(start = 16.dp, top = 14.dp))
                Text(
                    p.id.chunked(4).joinToString(" "),
                    style = Fetch.type.meta,
                    color = c.textSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                Spacer(Modifier.height(6.dp))
            }
            Spacer(Modifier.height(16.dp))
            Panel { ListRow("Nickname", subtitle = if (p.realName != p.displayName) p.displayName else "Call them whatever you like. Only you see it.", icon = FetchIcons.Edit, onClick = { naming = true }) }
            Spacer(Modifier.height(16.dp))
            if (p.state != ContactState.BLOCKED) {
                Panel { ListRow("Block ${p.displayName}", icon = FetchIcons.Close, destructive = true, onClick = { confirmBlock = true }) }
            } else {
                Text("Blocked. Their messages are dropped unread.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.plateAround())
            }
            Spacer(Modifier.height(32.dp))
            }
        }
    } }
    if (naming && p != null) FetchSheet(onDismiss = { naming = false }) {
        var name by remember { mutableStateOf(if (p.realName != p.displayName) p.displayName else "") }
        Column(Modifier.imePadding().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text("Nickname for ${p.realName}", style = Fetch.type.title, color = c.text)
            Spacer(Modifier.height(12.dp))
            FetchTextField(name, { name = it.take(40) }, placeholder = p.realName, onDone = { vm.setNickname(name); naming = false })
            Spacer(Modifier.height(14.dp))
            FetchButton(if (name.isBlank()) "Use their own name" else "Save", { vm.setNickname(name); naming = false }, Modifier.fillMaxWidth())
        }
    }
    if (confirmBlock && p != null) {
        ConfirmDialog(
            title = "Block ${p.displayName}?",
            text = "Their messages and requests will be dropped. Your conversation history stays on this ${Device.NAME}.",
            confirm = "Block",
            destructive = true,
            onConfirm = vm::block,
            onDismiss = { confirmBlock = false },
        )
    }
}

/** The 20-character safety code in four groups, big enough to read aloud. */
@Composable
fun SafetyPanel(code: String, verified: Boolean, name: String, onToggle: () -> Unit) {
    val c = Fetch.colors
    Panel {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("// safety code", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.weight(1f))
                if (verified) {
                    Icon(FetchIcons.Shield, null, tint = c.text, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("verified", style = Fetch.type.meta, color = c.text)
                }
            }
            Spacer(Modifier.height(14.dp))
            // Four groups next to each other, or two and two where there is little room.
            BoxWithConstraints(Modifier.fillMaxWidth()) { val across = if (maxWidth < 250.dp) 2 else 4
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    code.chunked(5).chunked(across).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            row.forEach { group -> Text(group, style = Fetch.type.title.copy(fontFamily = com.fetch.core.designsystem.GeistMono, letterSpacing = Fetch.type.wordmark.letterSpacing * 0.5f), color = c.text) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "Compare with $name in person or on a call. If all 20 characters match, nobody is reading along.",
                style = Fetch.type.small,
                color = c.textSecondary,
            )
            Spacer(Modifier.height(14.dp))
            FetchButton(if (verified) "Unmark as verified" else "They match · mark verified", onToggle, Modifier.fillMaxWidth(), secondary = verified)
        }
    }
}
