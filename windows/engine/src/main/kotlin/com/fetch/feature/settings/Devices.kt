package com.fetch.feature.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.call.Media
import com.fetch.windows.Computer
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.ListRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class Found(val microphones: List<String>, val speakers: List<String>, val cameras: List<String>)

/** Which microphone, speaker and camera calls use. The same for all accounts here. */
@Composable
internal fun CallDevices() {
    val now by Media.picked.collectAsStateWithLifecycle()
    // Looked up away from the window: asking the drivers can take a second.
    val all by produceState<Found?>(null) {
        value = withContext(Dispatchers.IO) { Found(Media.microphones().map { it.name }.distinct(), Media.speakers().map { it.name }.distinct(), Media.cameras().map { it.name }.distinct()) }
    }
    Group("devices") {
        Choice("Microphone", FetchIcons.Mic, now.microphone, all?.microphones) { Media.pick(now.copy(microphone = it)) }
        Choice("Speaker", FetchIcons.Volume, now.speaker, all?.speakers) { Media.pick(now.copy(speaker = it)) }
        Choice("Camera", FetchIcons.Video, now.camera, all?.cameras, first = "First one found") { Media.pick(now.copy(camera = it)) }
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun Choice(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, now: String?, all: List<String>?, first: String = "What Windows prefers", onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val text = when {
        now != null && all != null && now !in all -> "$now, not connected"
        now != null -> now
        all?.isEmpty() == true -> "None found"
        else -> first
    }
    ListRow(label, subtitle = text, icon = icon, onClick = { open = true })
    if (open) FetchSheet({ open = false }) {
        ListRow(first, onClick = { onPick(null); open = false }, trailing = { Radio(now == null) })
        all.orEmpty().forEach { name -> ListRow(name, onClick = { onPick(name); open = false }, trailing = { Radio(now == name) }) }
    }
}

/** The little windows, and Fetch's place next to the clock. The same for all accounts here. */
@Composable
internal fun SystemNotifications() {
    val s by Computer.ways.collectAsStateWithLifecycle()
    var starts by remember { mutableStateOf(Computer.autostart) }
    Group("this computer") {
        Toggle("Pop up in the corner", "Never over a game or a film on the whole screen", s.popups, { on -> Computer.change { it.copy(popups = on) } })
        Toggle("Sound", null, s.sound, { on -> Computer.change { it.copy(sound = on) } }, enabled = s.popups)
        Toggle("Stay next to the clock", "Closing the window doesn't quit, so messages and calls still reach you", s.tray, { on -> Computer.change { it.copy(tray = on) } })
        if (Computer.program != null) Toggle("Start with Windows", "Quietly, next to the clock", starts, { on -> Computer.autostart = on; starts = Computer.autostart })
    }
}
