package com.fetch.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fetch.core.model.UpdateState

/**
 * A new version lies here ready: one line and two buttons, nothing to read. Draws nothing while there is nothing to ask.
 * [state] is what the repository says may be shown.
 */
@Composable
fun UpdateCard(state: UpdateState?, onUpdate: () -> Unit, modifier: Modifier = Modifier, onLater: () -> Unit, onAsk: () -> Unit) {
    if (state == null) return
    val c = Fetch.colors
    Panel(modifier) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(UPDATE_READY, style = Fetch.type.bodyStrong, color = c.text)
            if (state is UpdateState.Failed) Text(state.why, style = Fetch.type.small, color = c.danger, modifier = Modifier.padding(top = 4.dp))
            when {
                state is UpdateState.Installing && state.asks -> FetchButton("Continue", onAsk, Modifier.padding(top = 11.dp))
                state is UpdateState.Installing -> Text(if (Device.PC) "Fetch closes, installs it and comes back." else "Installing…", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(top = 4.dp))
                else -> Row(Modifier.padding(top = 11.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FetchButton("Update", onUpdate)
                    FetchButton(UPDATE_LATER, onLater, secondary = true)
                }
            }
        }
    }
}

/** The same words in the app, in a notification and on a card in the corner. */
const val UPDATE_READY = "A new update is available"
const val UPDATE_LATER = "Next time"
