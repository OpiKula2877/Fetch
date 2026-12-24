package com.fetch.feature.onboarding

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.link.Joining
import com.fetch.core.link.LinkGuest
import com.fetch.core.protocol.LinkCode
import com.fetch.core.qr.QrCard
import javax.inject.Inject

class LinkPhoneViewModel @Inject constructor(private val guest: LinkGuest) : ViewModel() {
    val joining = guest.joining
    fun offer() = guest.offer()
    fun stop() = guest.stop()
}

/** Shows a code for the phone, and waits for its owner to say yes there. */
@Composable
internal fun LinkPhoneStep(onLinked: () -> Unit, onBack: () -> Unit) {
    val vm: LinkPhoneViewModel = hiltViewModel()
    val c = Fetch.colors
    val now by vm.joining.collectAsStateWithLifecycle()
    DisposableEffect(Unit) { vm.offer(); onDispose { vm.stop() } }
    LaunchedEffect(now) { if (now is Joining.Linked) onLinked() }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(20.dp))
            Text("Link my phone", style = Fetch.type.display, color = c.text)
            Spacer(Modifier.height(8.dp))
            Text("The account stays on your phone. This computer gets a copy of your chats, and does everything through the phone.", style = Fetch.type.small, color = c.textSecondary)
            Spacer(Modifier.height(18.dp))
            Crossfade(now::class, label = "state") { kind ->
                val s = now
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (kind == Joining.Showing::class && s is Joining.Showing) {
                        QrCard(LinkCode.picture(s.code), Modifier.size(224.dp))
                        Spacer(Modifier.height(12.dp))
                        SelectionContainer { Text(LinkCode.spoken(s.code), style = Fetch.type.mono, color = c.textSecondary, textAlign = TextAlign.Center) }
                        Spacer(Modifier.height(18.dp))
                        Way("1", "On your phone open Fetch 1.2 or newer")
                        Way("2", "Settings, Linked computers, Link a computer")
                        Way("3", "Scan this code, or type it in")
                    } else {
                        Spacer(Modifier.height(64.dp))
                        Text(when (s) { is Joining.Asked -> "${s.phone} found this computer"; Joining.Copying, Joining.Linked -> "Getting your chats"; else -> "Connecting" }, style = Fetch.type.title, color = c.text)
                        Spacer(Modifier.height(6.dp))
                        Text(when (s) { is Joining.Asked -> "Say yes on the phone to go on."; Joining.Copying, Joining.Linked -> "The newest come first, the rest follows."; else -> "One moment." }, style = Fetch.type.small, color = c.textSecondary)
                        Spacer(Modifier.height(64.dp))
                    }
                }
            }
        }
        FetchButton("Back", onBack, Modifier.fillMaxWidth(), secondary = true)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun Way(number: String, text: String) {
    val c = Fetch.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(number, style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.width(24.dp).padding(top = 2.dp))
        Text(text, style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.weight(1f))
    }
}
