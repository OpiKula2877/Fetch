package com.fetch.feature.contacts

import com.fetch.core.designsystem.framedPage
import com.fetch.core.designsystem.plateAround
import com.fetch.core.designsystem.scenery
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.Panel
import com.fetch.core.designsystem.Pill
import com.fetch.core.qr.QrCard
import com.fetch.core.qr.QrScanner

@Composable
fun AddContactScreen(onBack: () -> Unit, onSent: () -> Unit, vm: AddContactViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val c = Fetch.colors
    val clipboard = LocalClipboardManager.current
    var scanning by rememberSaveable { mutableStateOf(false) }
    if (state.sent) {
        SentNotice(onDone = onSent)
        return
    }
    Column(Modifier.fillMaxSize().scenery(quiet = true).imePadding()) {
        FetchTopBar("Add contact", onBack = onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).framedPage()) {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Enter code", !scanning, { scanning = false })
                Pill(if (Device.PC) "QR picture" else "Scan QR", scanning, { scanning = true })
            }
            Spacer(Modifier.height(20.dp))
            AnimatedContent(scanning, label = "mode") { scan ->
                if (scan) {
                    Column {
                        QrScanner(
                            onResult = { vm.applyScan(it); scanning = false },
                            modifier = Modifier.fillMaxWidth().height(320.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text("Point at the QR on their screen: Avatar → Share code.", style = Fetch.type.small, color = c.textSecondary)
                    }
                } else {
                    Column {
                        FetchTextField(
                            value = state.code,
                            onValueChange = vm::setCode,
                            label = "Their contact code",
                            placeholder = "fetch:…",
                            mono = true,
                            singleLine = false,
                            maxLines = 4,
                            imeAction = ImeAction.Next,
                            trailing = {
                                IconBtn(FetchIcons.Copy, "Paste", { clipboard.getText()?.text?.let(vm::setCode) }, size = 32.dp, iconSize = 16.dp)
                            },
                        )
                        Spacer(Modifier.height(14.dp))
                        FetchTextField(
                            value = state.password,
                            onValueChange = vm::setPassword,
                            label = "Their password",
                            placeholder = "xxxx-xxxx-xxxx-xxxx",
                            mono = true,
                            imeAction = ImeAction.Send,
                            onDone = vm::send,
                            error = state.error,
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "They'll see your name and can accept or ignore. Once accepted, compare safety codes to be sure nobody is in between.",
                            style = Fetch.type.small,
                            color = c.textMuted,
                        )
                    }
                }
            }
        }
        FetchButton(
            "Send request",
            vm::send,
            Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding(),
            enabled = state.code.isNotBlank() && !state.sending,
            loading = state.sending,
        )
    }
}

@Composable
private fun SentNotice(onDone: () -> Unit) {
    val c = Fetch.colors
    Column(
        Modifier.fillMaxSize().scenery(quiet = true).padding(24.dp).navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(Modifier.plateAround(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("// request sealed and sent", style = Fetch.type.meta, color = c.textMuted)
        Spacer(Modifier.height(10.dp))
        Text("Waiting for them", style = Fetch.type.display, color = c.text)
        Spacer(Modifier.height(8.dp))
        Text(
            "It reaches them next time they're online. You'll be notified when they accept.",
            style = Fetch.type.small,
            color = c.textSecondary,
            modifier = Modifier.widthIn(max = 300.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        FetchButton("Done", onDone)
        }
    }
}

@Composable
fun MyCodeScreen(onBack: () -> Unit, vm: MyCodeViewModel = hiltViewModel()) {
    val me by vm.me.collectAsStateWithLifecycle()
    val c = Fetch.colors
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var confirmNew by remember { mutableStateOf(false) }
    var reveal by rememberSaveable { mutableStateOf(false) }
    val id = me ?: return
    val payload = "${id.contactCode}#${id.contactPassword}"
    Column(Modifier.fillMaxSize().scenery(quiet = true)) {
        FetchTopBar("Share code", onBack = onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))
            QrCard(payload, Modifier.widthIn(max = 260.dp).fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            Column(Modifier.plateAround(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(id.profile.displayName, style = Fetch.type.title, color = c.text)
                Text("scan to send me a request", style = Fetch.type.meta, color = c.textMuted)
            }
            Spacer(Modifier.height(24.dp))
            Panel {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("// code", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.weight(1f))
                        IconBtn(FetchIcons.Copy, "Copy code", { clipboard.setText(AnnotatedString(id.contactCode)) }, size = 32.dp, iconSize = 16.dp)
                    }
                    Text(id.contactCode, style = Fetch.type.mono, color = c.text)
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("// password", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.weight(1f))
                        IconBtn(FetchIcons.Eye, if (reveal) "Hide password" else "Show password", { reveal = !reveal }, size = 32.dp, iconSize = 16.dp)
                        IconBtn(FetchIcons.Copy, "Copy password", { clipboard.setText(AnnotatedString(id.contactPassword)) }, size = 32.dp, iconSize = 16.dp)
                    }
                    Text(
                        if (reveal) id.contactPassword else id.contactPassword.map { if (it == '-') '-' else '•' }.joinToString(""),
                        style = Fetch.type.mono,
                        color = c.text,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FetchButton(
                    if (Device.PC) "Copy both" else "Share",
                    {
                        Device.share(context, "Add me on Fetch.\nCode: ${id.contactCode}\nPassword: ${id.contactPassword}", "Share your Fetch code")
                    },
                    Modifier.weight(1f),
                    secondary = true,
                    icon = if (Device.PC) FetchIcons.Copy else FetchIcons.Share,
                )
                FetchButton("New password", { confirmNew = true }, Modifier.weight(1f), secondary = true, icon = FetchIcons.Refresh)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Anyone with both can ask to connect. A new password stops old ones from working; your contacts stay.",
                modifier = Modifier.plateAround(),
                style = Fetch.type.small,
                color = c.textMuted,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirmNew) {
        ConfirmDialog(
            title = "New password?",
            text = "Requests made with the old password will be rejected.",
            confirm = "Generate",
            onConfirm = vm::regenerate,
            onDismiss = { confirmNew = false },
        )
    }
}
