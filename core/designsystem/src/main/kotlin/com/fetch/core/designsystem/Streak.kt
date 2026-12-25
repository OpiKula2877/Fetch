package com.fetch.core.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** How somebody does with photos of the day: the run they are in, their longest one and how many of friends they have seen. */
@Composable
fun StreakFigures(now: Int, best: Int, seen: Int, modifier: Modifier = Modifier) =
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Figure("$now", "streak", flame = true)
        Figure("$best", "best streak")
        Figure("$seen", "photos seen")
    }

@Composable
private fun Figure(value: String, name: String, flame: Boolean = false) = Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    val c = Fetch.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (flame) Icon(FetchIcons.Flame, null, tint = if (value == "0") c.icon else c.accent, modifier = Modifier.size(15.dp))
        Text(value, style = Fetch.type.title, color = c.text)
    }
    Text(name, style = Fetch.type.meta, color = c.textMuted)
}
