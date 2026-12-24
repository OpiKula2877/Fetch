package com.fetch.feature.conversation

import android.media.AudioTrack
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.ServerView
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.Sfx
import com.fetch.core.designsystem.SoundItem
import com.fetch.core.designsystem.SoundPads
import com.fetch.core.designsystem.sharedSound
import com.fetch.core.designsystem.rememberSoundImport
import kotlinx.coroutines.launch

/** Picks a sound to send. A tap plays it only here; it goes with the button. */
@Composable
fun SoundSheet(vm: ConversationViewModel, server: ServerView?, onProblem: (String) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clips by vm.clips.collectAsStateWithLifecycle()
    var shared by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<SoundItem?>(null) }
    var track by remember { mutableStateOf<AudioTrack?>(null) }
    DisposableEffect(Unit) { onDispose { Sfx.stop(track) } }
    val import = rememberSoundImport(vm::readSound, vm::addSound, onProblem)
    val theirs = server?.sounds.orEmpty()
    fun hear(s: SoundItem) {
        chosen = s
        scope.launch {
            val pcm = (if (shared) theirs[s.id]?.let { vm.samples(it) } else clips.firstOrNull { it.id == s.id }?.let { vm.samples(it.data) }) ?: return@launch
            Sfx.stop(track)
            track = Sfx.play(context, pcm.samples, pcm.rate, always = true)
        }
    }
    FetchSheet(onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Send a sound", style = Fetch.type.title, color = c.text, modifier = Modifier.weight(1f))
                IconBtn(FetchIcons.Plus, "Add a sound from the ${Device.NAME}", import, tint = c.text)
            }
            if (theirs.isNotEmpty()) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Mine", !shared, { shared = false; chosen = null })
                Pill(server!!.name, shared, { shared = true; chosen = null })
            }
            Spacer(Modifier.height(12.dp))
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                SoundPads(if (shared) theirs.keys.sorted().map(::sharedSound) else clips.map { SoundItem(it.id, it.name, it.durationMs) }, ::hear)
            }
            Spacer(Modifier.height(14.dp))
            val s = chosen
            FetchButton(if (s == null) "${Device.TAP} a sound to hear it" else "Send ${s.name}", {
                if (s != null) { if (shared) theirs[s.id]?.let { vm.sendServerSound(s.name, it) } else clips.firstOrNull { it.id == s.id }?.let(vm::sendClip); onDismiss() }
            }, Modifier.fillMaxWidth(), enabled = s != null, icon = if (s == null) null else FetchIcons.Send)
            Spacer(Modifier.height(10.dp))
        }
    }
}
