package com.fetch.feature.calls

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.call.CallState
import com.fetch.core.call.LinkState
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.SoundItem
import com.fetch.core.designsystem.SoundPads
import com.fetch.core.designsystem.sharedSound
import com.fetch.core.designsystem.rememberSoundImport

/** Every tap sounds on all phones in the call. */
@Composable
internal fun BoardSheet(s: CallState, vm: CallViewModel, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val clips by vm.clips.collectAsStateWithLifecycle()
    val shared by vm.serverSounds.collectAsStateWithLifecycle()
    var theirs by remember { mutableStateOf(false) }
    val import = rememberSoundImport(vm::readSound, vm::addSound, vm::say)
    FetchSheet(onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Soundboard", style = Fetch.type.title, color = c.text, modifier = Modifier.weight(1f))
                IconBtn(FetchIcons.Plus, "Add a sound from the ${Device.NAME}", import, tint = c.text)
            }
            val deaf = s.people.filter { it.link == LinkState.CONNECTED && !it.media.sounds }
            Text(
                when {
                    !s.maySpeak -> "You can only listen here."
                    deaf.isEmpty() -> "Everybody in the call hears it."
                    else -> "${deaf.joinToString { it.name }} can't hear it: that needs Fetch 1.1."
                },
                style = Fetch.type.small, color = c.textSecondary,
            )
            val on = shared
            if (on != null && on.second.isNotEmpty()) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Mine", !theirs, { theirs = false })
                Pill(on.first, theirs, { theirs = true })
            }
            Spacer(Modifier.height(12.dp))
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (theirs && on != null) SoundPads(on.second.keys.sorted().map(::sharedSound), { i -> on.second[i.id]?.let { vm.calls.board.play(i.name, it) } })
                else SoundPads(clips.map { SoundItem(it.id, it.name, it.durationMs) }, { i -> clips.firstOrNull { it.id == i.id }?.let { vm.calls.board.play(it.name, it.data) } })
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}
