package com.fetch.feature.servers

import androidx.compose.ui.Modifier
import com.fetch.core.designsystem.plate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.ServerView
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.Time
import com.fetch.core.protocol.Perm
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** "Friday 24 Dec, 19:00", or just the time today. */
internal fun moment(at: Long): String {
    val day = Time.startOfDay(at)
    val today = Time.startOfDay(System.currentTimeMillis())
    return when {
        day == today -> "Today, ${Time.clock(at)}"
        day in today..today + 30 * 3_600_000L -> "Tomorrow, ${Time.clock(at)}"
        else -> "${SimpleDateFormat("EEEE d MMM", Locale.ENGLISH).format(Date(at))}, ${Time.clock(at)}"
    }
}

@Composable
internal fun Events(v: ServerView, vm: ServerViewModel, onOpen: (String, String?, String) -> Unit) {
    val planned by vm.planned.collectAsStateWithLifecycle()
    planned.forEach { e ->
        val room = v.rooms.firstOrNull { it.conversationId == e.conversationId } ?: return@forEach
        ListRow(e.event.title, Modifier.plate(), subtitle = "${moment(e.event.at)} · #${room.room.name} · ${e.going} going", icon = FetchIcons.Calendar, onClick = { onOpen(e.conversationId, e.threadRoot, e.messageId) }, trailing = { Chevron() })
    }
    if (planned.isEmpty()) Note("Nothing is planned.")
    Note(if (v.can(Perm.EVENTS)) "Plan one in any text room: plus, then Event. Whoever says yes or maybe gets a reminder." else "Members with the right to plan events add them in the rooms.")
}
