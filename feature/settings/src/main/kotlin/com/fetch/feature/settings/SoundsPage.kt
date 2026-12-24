package com.fetch.feature.settings

import android.media.AudioTrack
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import com.fetch.core.data.LibraryRepository
import com.fetch.core.database.ClipEntity
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.Sfx
import com.fetch.core.designsystem.SoundItem
import com.fetch.core.designsystem.SoundPads
import com.fetch.core.designsystem.rememberSoundImport
import com.fetch.core.designsystem.soundLength
import kotlinx.coroutines.launch

/** Everybody's own sounds: what is on the board and what plays when they walk in. */
@Composable
internal fun SoundsPage(vm: SettingsViewModel) {
    val c = Fetch.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by vm.settings.collectAsStateWithLifecycle()
    val clips by vm.clips.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<String?>(null) }
    var track by remember { mutableStateOf<AudioTrack?>(null) }
    DisposableEffect(Unit) { onDispose { Sfx.stop(track) } }
    val import = rememberSoundImport(vm::readSound, vm::addSound, vm::tell)
    fun hear(clip: ClipEntity) {
        scope.launch {
            val pcm = vm.samples(clip.data) ?: return@launch
            Sfx.stop(track)
            track = Sfx.play(context, pcm.samples, pcm.rate, always = true)
        }
    }
    val entrance = clips.firstOrNull { it.id == s.entrance }
    Group("when you walk in") {
        ListRow(
            entrance?.name ?: "No entrance sound", icon = FetchIcons.Volume,
            subtitle = if (entrance != null) "Plays for everybody when you join a voice room or group call" else "${Device.TAP} a sound below to choose one",
            onClick = entrance?.let { { hear(it) } },
        )
        if (entrance != null) ListRow("Come in quietly", icon = FetchIcons.Close, onClick = { vm.update { it.copy(entrance = "") } })
    }
    Spacer(Modifier.height(12.dp))
    Group("your sounds") {
        Column(Modifier.padding(14.dp)) {
            SoundPads(clips.map { SoundItem(it.id, it.name, it.durationMs) }, { i -> open = i.id; clips.firstOrNull { it.id == i.id }?.let(::hear) })
            Spacer(Modifier.height(12.dp))
            FetchButton("Add from the ${Device.NAME}", import, Modifier.fillMaxWidth(), secondary = true, icon = FetchIcons.Plus)
        }
    }
    Note("Up to 5 seconds each. They work on the board in calls and in any chat, and travel along in a backup.")
    Spacer(Modifier.height(12.dp))
    Group("other people's sounds") {
        Toggle("Hear entrances", "What others play when they join", s.hearEntrances, { on -> vm.update { it.copy(hearEntrances = on) } })
        Toggle("Hear the soundboard", "What others play during a call", s.hearBoard, { on -> vm.update { it.copy(hearBoard = on) } })
    }
    open?.let { id ->
        val clip = clips.firstOrNull { it.id == id } ?: return@let
        var name by remember(id) { mutableStateOf(clip.name) }
        val own = clip.source != LibraryRepository.BUILT_IN
        FetchSheet({ open = null }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Text(clip.name, style = Fetch.type.title, color = c.text)
                Text(if (own) soundLength(clip.durationMs) else "${soundLength(clip.durationMs)} · comes with Fetch", style = Fetch.type.small, color = c.textSecondary)
                if (own) {
                    Spacer(Modifier.height(14.dp))
                    FetchTextField(name, { name = it.take(24) }, label = "Name")
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FetchButton("Listen", { hear(clip) }, Modifier.weight(1f), secondary = true, icon = FetchIcons.Play)
                    if (own) FetchButton("Rename", { vm.renameSound(id, name); open = null }, Modifier.weight(1f), secondary = true, enabled = name.isNotBlank() && name != clip.name)
                }
                Spacer(Modifier.height(8.dp))
                FetchButton(if (s.entrance == id) "Stop using it as my entrance" else "Play it when I walk in", { vm.update { it.copy(entrance = if (s.entrance == id) "" else id) }; open = null }, Modifier.fillMaxWidth())
                if (own) {
                    Spacer(Modifier.height(8.dp))
                    FetchButton("Delete", { vm.dropSound(id); open = null }, Modifier.fillMaxWidth(), destructive = true, secondary = true)
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}
