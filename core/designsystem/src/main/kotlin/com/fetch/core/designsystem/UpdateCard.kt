package com.fetch.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.fetch.core.model.Release
import com.fetch.core.model.UpdateState

/** A newer version and the button to get it. Draws nothing while there is none. */
@Composable
fun UpdateCard(state: UpdateState, onUpdate: (Release) -> Unit, modifier: Modifier = Modifier, onLater: ((Release) -> Unit)? = null, onAsk: () -> Unit) {
    val c = Fetch.colors
    val r = when (state) {
        is UpdateState.Ready -> state.release
        is UpdateState.Loading -> state.release
        is UpdateState.Installing -> state.release
        is UpdateState.Failed -> state.release
        else -> null
    } ?: return
    Panel(modifier) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Fetch ${r.version} is out", style = Fetch.type.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
                Text("%.0f MB".format(java.util.Locale.ROOT, r.size / 1e6), style = Fetch.type.meta, color = c.textMuted)
            }
            if (r.notes.isNotBlank()) Text(r.notes, style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
            if (state is UpdateState.Failed) Text(state.why, style = Fetch.type.small, color = c.danger, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(11.dp))
            when (state) {
                is UpdateState.Loading -> {
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(c.surfaceHighest)) {
                        Box(Modifier.fillMaxWidth(state.done.coerceIn(0f, 1f)).height(4.dp).clip(CircleShape).background(c.accent))
                    }
                    Text("Downloading, ${(state.done * 100).toInt()} %", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(top = 7.dp))
                }
                is UpdateState.Installing -> {
                    Text(if (state.asks) "Android wants to hear it from you." else if (Device.PC) "Downloaded and checked. Fetch closes, installs it and comes back." else "Downloaded and checked. Installing…", style = Fetch.type.small, color = c.textMuted)
                    if (state.asks) FetchButton("Continue", onAsk, Modifier.padding(top = 9.dp))
                }
                else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FetchButton(if (state is UpdateState.Failed) "Try again" else "Update", { onUpdate(r) })
                    if (onLater != null) FetchButton("Later", { onLater(r) }, secondary = true)
                }
            }
        }
    }
}
