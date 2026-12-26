package com.fetch.feature.onboarding

import com.fetch.core.designsystem.scenery
import android.Manifest
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.Panel
import com.fetch.core.designsystem.rgbSplit
import kotlinx.coroutines.delay
import kotlin.random.Random

@Composable
fun OnboardingRoute(onDone: () -> Unit, onRestored: () -> Unit, vm: OnboardingViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.restored) { if (state.restored) onRestored() }
    BackHandler(enabled = state.step == OnboardingStep.NAME || state.step == OnboardingStep.RESTORE || state.step == OnboardingStep.LINK) { vm.go(OnboardingStep.WELCOME) }
    OnboardingScreen(state, vm, onDone)
}

@Composable
private fun OnboardingScreen(state: OnboardingState, vm: OnboardingViewModel, onDone: () -> Unit) {
    val c = Fetch.colors
    Column(
        Modifier
            .fillMaxSize()
            .scenery()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Header(state.step)
        AnimatedContent(
            targetState = state.step,
            transitionSpec = {
                (fadeIn(tween(260, delayMillis = 60)) + slideInVertically(tween(320)) { it / 24 }) togetherWith fadeOut(tween(140))
            },
            modifier = Modifier.weight(1f),
            label = "step",
        ) { step ->
            when (step) {
                OnboardingStep.WELCOME -> Welcome(onCreate = { vm.go(OnboardingStep.NAME) }, onRestore = { vm.go(OnboardingStep.RESTORE) }, onLink = { vm.go(OnboardingStep.LINK) })
                OnboardingStep.NAME -> NameStep(state, vm)
                OnboardingStep.GENERATING -> Generating()
                OnboardingStep.CARD -> CardStep(state, onDone)
                OnboardingStep.RESTORE -> RestoreStep(state, vm)
                OnboardingStep.LINK -> LinkPhoneStep(onDone) { vm.go(OnboardingStep.WELCOME) }
            }
        }
    }
}

@Composable
private fun Header(step: OnboardingStep) {
    val c = Fetch.colors
    var glitch by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2600L + Random.nextLong(2400))
            repeat(4) { glitch = Random.nextFloat() * 5f; delay(45) }
            glitch = 0f
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("FETCH", style = Fetch.type.wordmark, color = c.text, modifier = Modifier.rgbSplit(glitch))
        Spacer(Modifier.weight(1f))
        val label = when (step) {
            OnboardingStep.WELCOME -> "00"
            OnboardingStep.NAME -> "01 / 03"
            OnboardingStep.GENERATING -> "02 / 03"
            OnboardingStep.CARD -> "03 / 03"
            OnboardingStep.RESTORE -> "restore"
            OnboardingStep.LINK -> "link"
        }
        Text(label, style = Fetch.type.meta, color = c.textMuted)
    }
}

@Composable
private fun Welcome(onCreate: () -> Unit, onRestore: () -> Unit, onLink: () -> Unit) {
    val c = Fetch.colors
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        Spacer(Modifier.weight(1f))
        Text("Private messages.\nNo one in the middle.", style = Fetch.type.display, color = c.text)
        Spacer(Modifier.height(28.dp))
        Point("no servers", "Messages travel sealed through public relays and live only on your devices.")
        Point("your keys", "Generated here, kept in ${Device.KEYSTORE}, never uploaded.")
        Point("your call", "People need your code and password, and you still approve every request.")
        Spacer(Modifier.weight(1.2f))
        if (Device.PC) {
            FetchButton("Link my phone", onLink, Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
        }
        FetchButton("Create identity", onCreate, Modifier.fillMaxWidth(), secondary = Device.PC)
        Spacer(Modifier.height(10.dp))
        FetchButton("Restore from backup", onRestore, Modifier.fillMaxWidth(), secondary = true)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun Point(label: String, text: String) {
    val c = Fetch.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Text("// $label", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.width(92.dp).padding(top = 2.dp))
        Text(text, style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun NameStep(state: OnboardingState, vm: OnboardingViewModel) {
    val c = Fetch.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        Spacer(Modifier.height(32.dp))
        Text("What should contacts see?", style = Fetch.type.display, color = c.text)
        Spacer(Modifier.height(8.dp))
        Text("A name only. No phone number, no email. You can change it later.", style = Fetch.type.small, color = c.textSecondary)
        Spacer(Modifier.height(28.dp))
        FetchTextField(
            value = state.name,
            onValueChange = vm::setName,
            label = "Display name",
            placeholder = "e.g. Ada",
            imeAction = ImeAction.Go,
            onDone = vm::create,
            error = state.error,
            modifier = Modifier.focusRequester(focus),
        )
        Spacer(Modifier.weight(1f))
        FetchButton("Generate keys", vm::create, Modifier.fillMaxWidth(), enabled = state.name.isNotBlank())
        Spacer(Modifier.height(16.dp))
    }
}

/** Key generation: a short scroll of the work actually being done, line by line. */
@Composable
private fun Generating() {
    val c = Fetch.colors
    val steps = listOf("ed25519  signing key", "x25519   exchange key", "secp256k1 inbox key", "argon2id password key", "keystore wrap")
    var done by remember { mutableIntStateOf(0) }
    var noise by remember { mutableStateOf(List(10) { hexLine() }) }
    LaunchedEffect(Unit) {
        var tick = 0
        while (true) {
            delay(55)
            tick++
            noise = noise.drop(1) + hexLine()
            if (tick % 5 == 0 && done < steps.size) done++
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
        noise.forEachIndexed { i, line ->
            Text(line, style = Fetch.type.meta, color = c.textMuted.copy(alpha = 0.18f + 0.05f * i), maxLines = 1)
        }
        Spacer(Modifier.height(24.dp))
        steps.forEachIndexed { i, s ->
            Row(Modifier.padding(vertical = 3.dp)) {
                Text(s, style = Fetch.type.mono, color = if (i < done) c.text else c.textMuted, modifier = Modifier.weight(1f))
                Text(if (i < done) "ok" else if (i == done) "··" else "", style = Fetch.type.mono, color = if (i < done) c.text else c.textMuted)
            }
        }
    }
}

private fun hexLine(): String = buildString { repeat(44) { append("0123456789abcdef"[Random.nextInt(16)]) } }

@Composable
private fun CardStep(state: OnboardingState, onDone: () -> Unit) {
    val c = Fetch.colors
    val id = state.identity ?: return
    val clipboard = LocalClipboardManager.current
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onDone() }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp).verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(24.dp))
        Text("You exist, ${id.profile.displayName}.", style = Fetch.type.display, color = c.text)
        Spacer(Modifier.height(8.dp))
        Text(
            "This is how people reach you. Share both parts. Anyone holding them can send a request; nothing gets through until you accept.",
            style = Fetch.type.small,
            color = c.textSecondary,
        )
        Spacer(Modifier.height(24.dp))
        Panel {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("// contact code", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.weight(1f))
                    IconBtn(FetchIcons.Copy, "Copy code", { clipboard.setText(AnnotatedString(id.contactCode)) }, size = 32.dp, iconSize = 16.dp)
                }
                SelectionContainer { Text(id.contactCode, style = Fetch.type.mono, color = c.text) }
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("// password", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.weight(1f))
                    IconBtn(FetchIcons.Copy, "Copy password", { clipboard.setText(AnnotatedString(id.contactPassword)) }, size = 32.dp, iconSize = 16.dp)
                }
                Text(id.contactPassword, style = Fetch.type.mono.copy(letterSpacing = Fetch.type.wordmark.letterSpacing), color = c.text)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Find both again under your avatar → Share code. You can change the password any time; old requests stop working.",
            style = Fetch.type.small,
            color = c.textMuted,
        )
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(24.dp))
        FetchButton(
            "Open Fetch",
            {
                if (Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS) else onDone()
            },
            Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun RestoreStep(state: OnboardingState, vm: OnboardingViewModel) {
    val c = Fetch.colors
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.setRestoreUri(uri) }
    val fileName = remember(state.restoreUri) { state.restoreUri?.let { displayName(context, it) } }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        Spacer(Modifier.height(32.dp))
        Text("Restore from backup", style = Fetch.type.display, color = c.text)
        Spacer(Modifier.height(8.dp))
        Text(
            "Pick a .fetchbackup file you exported earlier and enter its password. Keys, contacts, messages and your photo archive come back exactly as they were.",
            style = Fetch.type.small,
            color = c.textSecondary,
        )
        Spacer(Modifier.height(24.dp))
        FetchButton(
            fileName ?: "Choose backup file",
            { pick.launch(arrayOf("*/*")) },
            Modifier.fillMaxWidth(),
            secondary = true,
            icon = FetchIcons.Download,
        )
        Spacer(Modifier.height(16.dp))
        FetchTextField(
            value = state.restorePassword,
            onValueChange = vm::setRestorePassword,
            label = "Backup password",
            password = true,
            imeAction = ImeAction.Done,
            onDone = vm::restore,
            error = state.error,
        )
        if (Device.PC) {
            Spacer(Modifier.height(16.dp))
            Text(
                "Use this only if the account no longer runs on your phone. Two devices with the same keys get in each other's way, and messages stop opening on both. To have it on both, choose Link my phone.",
                style = Fetch.type.small, color = c.text,
            )
        }
        Spacer(Modifier.weight(1f))
        FetchButton("Restore", vm::restore, Modifier.fillMaxWidth(), enabled = state.restoreUri != null && !state.busy, loading = state.busy)
        Spacer(Modifier.height(10.dp))
        FetchButton("Back", { vm.go(OnboardingStep.WELCOME) }, Modifier.fillMaxWidth(), secondary = true)
        Spacer(Modifier.height(16.dp))
    }
}

private fun displayName(context: android.content.Context, uri: Uri): String? =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
            if (cur.moveToFirst()) cur.getString(0) else null
        }
    }.getOrNull()
