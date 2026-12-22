package com.fetch.feature.servers

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.ServerStatus
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.ColourField
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.PictureBadge
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.tint
import com.fetch.core.qr.QrScanner

/** Muted tones that hold their own on black. 0 means "none". */
internal val ACCENTS = listOf(0L, 0xFF8FA3BF, 0xFF9DB59A, 0xFFC9A87C, 0xFFC08A8A, 0xFFA893C4, 0xFF7FB3B0, 0xFFD6D0C4)

internal fun Long.toAccent(fallback: Color): Color = tint(fallback)

@Composable
fun CreateServerScreen(onBack: () -> Unit, onCreated: (String) -> Unit, vm: CreateServerViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val c = Fetch.colors
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::setIcon) }
    LaunchedEffect(s.created) { s.created?.let(onCreated) }
    Column(Modifier.fillMaxSize().background(c.bg).imePadding()) {
        FetchTopBar("Create a server", onBack = onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(28.dp))
            Box(
                Modifier.clickable(interactionSource = null, indication = null, onClickLabel = "Pick a picture") {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
            ) {
                if (s.icon != null || s.name.isNotBlank()) Avatar(s.name.ifBlank { "?" }, s.icon, size = 84.dp, square = true)
                else Box(Modifier.size(84.dp).background(c.surfaceHigh, RoundedCornerShape(26.dp)).border(0.5.dp, c.stroke, RoundedCornerShape(26.dp)))
                PictureBadge(84.dp, Modifier.matchParentSize(), square = true)
            }
            Spacer(Modifier.height(24.dp))
            FetchTextField(s.name, vm::setName, Modifier.fillMaxWidth(), label = "Server name", placeholder = "The Den", onDone = vm::create, error = s.error)
            Spacer(Modifier.height(18.dp))
            Column(Modifier.fillMaxWidth()) {
                Text("Colour", style = Fetch.type.label, color = c.textSecondary)
                Spacer(Modifier.height(8.dp))
                ColourPicker(s.accent, vm::setAccent)
            }
            Spacer(Modifier.height(18.dp))
            MaskChoice(s.mask, vm::setMask, Modifier.fillMaxWidth())
            Spacer(Modifier.height(18.dp))
            Fact(FetchIcons.Storage, "Runs on this phone", "Everything is stored here and stays encrypted on the way to members. While your phone is off, messages wait for it.")
            Fact(FetchIcons.Shield, "You approve every guest", "An invite code only lets someone knock. You can take access back at any time.")
            Fact(FetchIcons.Eye, "The host can read it all", "Like any server, the phone that runs this one sees every room on it.")
            Spacer(Modifier.height(16.dp))
        }
        FetchButton("Create server", vm::create, Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding(), enabled = s.name.isNotBlank() && s.mask?.name?.isBlank() != true && !s.busy, loading = s.busy)
    }
}

@Composable
internal fun ColourPicker(selected: Long, onPick: (Long) -> Unit) = ColourField(selected, ACCENTS, onPick, none = true)

@Composable
private fun Fact(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, body: String) {
    val c = Fetch.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
        Icon(icon, null, tint = c.textSecondary, modifier = Modifier.padding(top = 1.dp).size(16.dp))
        Spacer(Modifier.size(12.dp))
        Column {
            Text(title, style = Fetch.type.bodyStrong, color = c.text)
            Text(body, style = Fetch.type.small, color = c.textSecondary)
        }
    }
}

@Composable
fun JoinServerScreen(onBack: () -> Unit, onDone: () -> Unit, onOpen: (serverId: String) -> Unit, vm: JoinServerViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val c = Fetch.colors
    val clipboard = LocalClipboardManager.current
    var scanning by rememberSaveable { mutableStateOf(false) }
    val answer by vm.answer.collectAsStateWithLifecycle()
    val id = s.serverId
    if (id != null) {
        val (tag, title, text) = when (answer?.status) {
            ServerStatus.ACTIVE -> Triple("you're in", "Welcome to ${answer?.name}", "Rooms and history are arriving now.")
            ServerStatus.DENIED, ServerStatus.REMOVED -> Triple("not this time", "You weren't let in", answer?.note?.ifBlank { null } ?: "They turned your request down.")
            else -> Triple("you knocked", "Waiting to be let in", "The host sees your name and decides. You'll get a notification, even if you close Fetch.")
        }
        Column(Modifier.fillMaxSize().background(c.bg).padding(24.dp).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("// $tag", style = Fetch.type.meta, color = c.textMuted)
            Spacer(Modifier.height(10.dp))
            Text(title, style = Fetch.type.display, color = c.text, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                text,
                style = Fetch.type.small, color = c.textSecondary, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 300.dp),
            )
            Spacer(Modifier.height(28.dp))
            when (answer?.status) {
                ServerStatus.ACTIVE -> FetchButton("Open", { onOpen(id) })
                ServerStatus.DENIED, ServerStatus.REMOVED -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FetchButton("Try another code", vm::again)
                    FetchButton("Close", onDone, secondary = true)
                }
                else -> FetchButton("Done", onDone)
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().background(c.bg).imePadding()) {
        FetchTopBar("Join a server", onBack = onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Enter code", !scanning, { scanning = false })
                Pill("Scan QR", scanning, { scanning = true })
            }
            Spacer(Modifier.height(20.dp))
            if (scanning) {
                QrScanner({ vm.setCode(it); scanning = false }, Modifier.fillMaxWidth().height(320.dp), prefix = "fetchserver:")
                Spacer(Modifier.height(12.dp))
                Text("Point at the invite on their screen.", style = Fetch.type.small, color = c.textSecondary)
            } else {
                FetchTextField(
                    s.code, vm::setCode, label = "Invite code", placeholder = "fetchserver:…", mono = true, singleLine = false, maxLines = 6,
                    onDone = vm::join, error = s.error,
                    trailing = { IconBtn(FetchIcons.Copy, "Paste", { clipboard.getText()?.text?.let { vm.setCode(it) } }, size = 32.dp, iconSize = 16.dp) },
                )
                Spacer(Modifier.height(14.dp))
                Text("Members of a server make these codes. After you send it, someone there has to let you in.", style = Fetch.type.small, color = c.textMuted)
                Spacer(Modifier.height(22.dp))
                MaskChoice(s.mask, vm::setMask)
                Spacer(Modifier.height(16.dp))
            }
        }
        FetchButton("Ask to join", vm::join, Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding(), enabled = s.code.isNotBlank() && s.mask?.name?.isBlank() != true && !s.busy, loading = s.busy)
    }
}
