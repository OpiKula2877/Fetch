package com.fetch.feature.servers

import com.fetch.core.designsystem.Section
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.ServerView
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.Sfx
import com.fetch.core.designsystem.SoundItem
import com.fetch.core.designsystem.SoundPads
import com.fetch.core.designsystem.sharedSound
import com.fetch.core.protocol.Perm
import kotlinx.coroutines.launch

/** The board a whole server shares in its voice rooms. Sounds come from people's own. */
@Composable
internal fun SharedSounds(v: ServerView, vm: ServerViewModel) {
    val c = Fetch.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clips by vm.clips.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<String?>(null) }
    var track by remember { mutableStateOf<AudioTrack?>(null) }
    DisposableEffect(Unit) { onDispose { Sfx.stop(track) } }
    fun hear(data: ByteArray) {
        scope.launch { val pcm = vm.samples(data) ?: return@launch; Sfx.stop(track); track = Sfx.play(context, pcm.samples, pcm.rate, always = true) }
    }
    val may = v.can(Perm.MANAGE_SOUNDS)
    Section {
        Column(Modifier.padding(16.dp)) {
            if (v.sounds.isEmpty()) Text(if (may) "No shared sounds yet. Add some of yours." else "No shared sounds yet.", style = Fetch.type.small, color = c.textMuted)
            SoundPads(v.sounds.keys.sorted().map(::sharedSound), { s -> open = s.id; v.sounds[s.id]?.let(::hear) })
            if (may) {
                Spacer(Modifier.height(14.dp))
                FetchButton("Add one of yours", { adding = true }, Modifier.fillMaxWidth(), secondary = true, icon = FetchIcons.Plus)
            }
        }
    }
    Note("Everybody finds these on the soundboard in this server's voice rooms.")
    if (adding) FetchSheet({ adding = false }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text("Which one?", style = Fetch.type.title, color = c.text)
            Spacer(Modifier.height(12.dp))
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                SoundPads(clips.map { SoundItem(it.id, it.name, it.durationMs) }, { s ->
                    clips.firstOrNull { it.id == s.id }?.let { vm.setSound(assetName(it.name, v.sounds.keys), it.data) }
                    adding = false
                })
            }
            Spacer(Modifier.height(12.dp))
        }
    }
    open?.let { n ->
        val data = v.sounds[n] ?: return@let
        FetchSheet({ open = null }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Text(sharedSound(n).name, style = Fetch.type.title, color = c.text)
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FetchButton("Listen", { hear(data) }, Modifier.weight(1f), secondary = true, icon = FetchIcons.Play)
                    FetchButton("Save to mine", { vm.keepSound(sharedSound(n).name, data); open = null }, Modifier.weight(1f), secondary = true, icon = FetchIcons.Download)
                }
                if (may) {
                    Spacer(Modifier.height(8.dp))
                    FetchButton("Remove from the server", { vm.setSound(n, null); open = null }, Modifier.fillMaxWidth(), destructive = true, secondary = true)
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

/** A server's names are short and plain; a second sound of the same name gets a number. */
private fun assetName(name: String, taken: Set<String>): String {
    val plain = java.text.Normalizer.normalize(name.lowercase(), java.text.Normalizer.Form.NFD).filter { it in 'a'..'z' || it in '0'..'9' || it == ' ' || it == '_' || it == '-' }
        .trim().replace(Regex("[ _-]+"), "_").take(20).trim('_').let { if (it.length < 2) "sound" else it }
    return if (plain !in taken) plain else (2..999).map { "${plain}_$it" }.first { it !in taken }
}
