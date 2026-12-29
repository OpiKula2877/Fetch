package com.fetch.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.blend
import com.fetch.core.model.UpdateState
import kotlinx.coroutines.delay
import java.util.Locale

/** How far a new version is. Only the settings show it: everywhere else a download is quiet. */
@Composable
internal fun DownloadPart(u: UpdateState.Loading) {
    val c = Fetch.colors
    val size = u.release.size
    val done by rememberUpdatedState((u.done * size).toLong())
    val pace = remember(u.release) { Pace() }
    var left by remember(u.release) { mutableStateOf<String?>(null) }
    // By the clock and not by what arrives, or a connection that hangs would look as fast as before.
    LaunchedEffect(u.release) { while (true) { left = pace.left(done, size, System.nanoTime() / 1_000_000); delay(1_000) } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Icon(FetchIcons.Download, null, tint = c.textSecondary, modifier = Modifier.padding(top = 1.dp).size(18.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Downloading Fetch ${u.release.version}", style = Fetch.type.body, color = c.text, modifier = Modifier.weight(1f))
                Text(percent(u.done), style = Fetch.type.meta, color = c.text)
            }
            Box(Modifier.padding(vertical = 9.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(c.surfaceHighest).semantics { contentDescription = "Download"; progressBarRangeInfo = ProgressBarRangeInfo(u.done.coerceIn(0f, 1f), 0f..1f) }) {
                Box(Modifier.fillMaxWidth(u.done.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(blend(c.accent, c.accent2)))
            }
            Text(listOfNotNull(megabytes(done, size), left).joinToString(" · "), style = Fetch.type.small, color = c.textSecondary)
            Text("Fetch asks you when it is ready", style = Fetch.type.small, color = c.textMuted)
        }
    }
}

/** Never 100 before all of it is here. */
internal fun percent(done: Float) = "${(done * 100).toInt().coerceIn(0, 99)} %"

internal fun megabytes(done: Long, size: Long) = String.format(Locale.US, "%.1f of %.1f MB", done / 1e6, size / 1e6)

/** Guesses how long the rest takes, from the last quarter of a minute. */
internal class Pace {
    private val seen = ArrayDeque<Pair<Long, Long>>()

    /** [now] in milliseconds. Null while there is too little to go by. */
    fun left(done: Long, size: Long, now: Long): String? {
        // It began anew.
        if (seen.isNotEmpty() && done < seen.last().second) seen.clear()
        seen += now to done
        while (seen.size > 2 && now - seen.first().first > 15_000) seen.removeFirst()
        val (since, before) = seen.first()
        val took = now - since
        if (done <= before) return if (took >= 10_000) "waiting for the connection" else null
        if (took < 3_000) return null
        val minutes = (size - done).toDouble() * took / (done - before) / 60_000
        return when {
            minutes < 1 -> "less than a minute left"
            minutes < 90 -> "about ${kotlin.math.ceil(minutes).toInt()} min left"
            else -> "about ${kotlin.math.ceil(minutes / 60).toInt()} h left"
        }
    }
}
