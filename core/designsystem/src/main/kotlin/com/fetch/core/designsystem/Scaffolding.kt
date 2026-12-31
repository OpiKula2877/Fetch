package com.fetch.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Whether there is anything to go back to. On a computer the first screen in a column has nothing behind it. */
val LocalBackShown = compositionLocalOf { true }

/** Slim top bar: back, a title block, trailing actions. No elevation, a hairline below. */
@Composable
fun FetchTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    onTitleClick: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = Fetch.colors
    Column(modifier.fillMaxWidth().then(if (LocalSpill.current?.on == true) Modifier else Modifier.background(c.veil))) {
        val name = rememberTextMeasurer()
        val style = Fetch.type.title
        TopRow(
            start = {
                if (onBack != null && LocalBackShown.current) IconBtn(FetchIcons.Back, "Back", onBack, tint = c.text) else Spacer(Modifier.width(12.dp))
                if (leading != null) {
                    leading()
                    Spacer(Modifier.width(10.dp))
                }
            },
            end = actions,
            modifier = Modifier.padding(horizontal = 4.dp),
            reach = remember(title, style, name) { name.measure(title, style, maxLines = 1).size.width },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(if (onTitleClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickableNoRipple(onTitleClick) else Modifier),
            ) {
                Text(title, style = Fetch.type.title, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) {
                    Text(subtitle, style = Fetch.type.meta, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (LocalSpill.current?.on != true) Hairline()
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    val c = Fetch.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surfaceHigh,
        shape = RoundedCornerShape(16.dp),
        title = { ClockStaysAway(); Text(title, style = Fetch.type.title, color = c.text) },
        text = { Text(text, style = Fetch.type.small, color = c.textSecondary) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(confirm, style = Fetch.type.bodyStrong, color = if (destructive) c.danger else c.text)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", style = Fetch.type.body, color = c.textSecondary) }
        },
    )
}

/** Something that has happened, and nothing to decide about. */
@Composable
fun NoticeDialog(title: String, text: String, onDismiss: () -> Unit) {
    val c = Fetch.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.surfaceHigh,
        shape = RoundedCornerShape(16.dp),
        title = { ClockStaysAway(); Text(title, style = Fetch.type.title, color = c.text) },
        text = { Text(text, style = Fetch.type.small, color = c.textSecondary) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK", style = Fetch.type.bodyStrong, color = c.text) } },
    )
}

@Composable
fun FetchSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    val c = Fetch.colors
    SnackbarHost(state, modifier) { data ->
        Snackbar(
            modifier = Modifier.padding(12.dp).border(0.5.dp, c.stroke, RoundedCornerShape(10.dp)),
            containerColor = c.surfaceHighest,
            contentColor = c.text,
            shape = RoundedCornerShape(10.dp),
        ) { Text(data.visuals.message, style = Fetch.type.small, color = c.text) }
    }
}

/** Unread counter: inverted pill, mono digits. */
@Composable
fun CountBadge(count: Int, modifier: Modifier = Modifier, muted: Boolean = false) {
    val c = Fetch.colors
    Box(
        modifier
            .heightIn(min = 16.dp)
            .widthIn(min = 16.dp)
            .clip(CircleShape)
            .background(if (muted) c.surfaceHighest else c.accent)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (count > 99) "99+" else "$count", style = Fetch.type.meta, color = if (muted) c.textSecondary else c.onAccent)
    }
}

/** Card with a hairline border, used for grouped settings and info blocks. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = Fetch.colors
    val framed = plated()
    Column(modifier.then(if (framed) Modifier.plate(gap = false) else Modifier.clip(PlateShape).background(c.raised).border(0.5.dp, c.hairline, PlateShape)).fillMaxWidth()) {
        OnPlate(framed) { content() }
    }
}

/** Rows that belong together under one label. Over a scene they share a frame, and the label is in it. */
@Composable
fun Section(label: String? = null, modifier: Modifier = Modifier, trailing: (@Composable RowScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val framed = plated()
    Column(modifier.plate().fillMaxWidth()) {
        OnPlate(framed) {
            if (label != null) SectionLabel(label, trailing = trailing)
            content()
            if (framed && label != null) Spacer(Modifier.height(6.dp))
        }
    }
}

fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.clickable(interactionSource = null, indication = null, onClick = onClick)

/** The time, for what says how long ago something was: it goes on while the screen stays open. */
@Composable
fun nowish(): Long = produceState(System.currentTimeMillis()) { while (true) { delay(15_000); value = System.currentTimeMillis() } }.value

object Time {
    private fun cal(ts: Long) = Calendar.getInstance().apply { timeInMillis = ts }

    fun clock(ts: Long): String = SimpleDateFormat("HH:mm", Locale.ENGLISH).format(Date(ts))

    /** Conversation list stamp: time today, weekday this week, date otherwise. */
    fun short(ts: Long, now: Long = System.currentTimeMillis()): String {
        if (ts <= 0) return ""
        val a = cal(ts)
        val b = cal(now)
        val sameDay = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        return when {
            sameDay -> clock(ts)
            now - ts < 6 * 86_400_000L -> SimpleDateFormat("EEE", Locale.ENGLISH).format(Date(ts))
            a.get(Calendar.YEAR) == b.get(Calendar.YEAR) -> SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(ts))
            else -> SimpleDateFormat("d MMM yy", Locale.ENGLISH).format(Date(ts))
        }
    }

    fun day(ts: Long, now: Long = System.currentTimeMillis()): String {
        val a = cal(ts)
        val b = cal(now)
        val days = ((startOfDay(now) - startOfDay(ts)) / 86_400_000L).toInt()
        return when {
            days == 0 -> "today"
            days == 1 -> "yesterday"
            days < 7 -> SimpleDateFormat("EEEE", Locale.ENGLISH).format(Date(ts)).lowercase()
            a.get(Calendar.YEAR) == b.get(Calendar.YEAR) -> SimpleDateFormat("d MMMM", Locale.ENGLISH).format(Date(ts)).lowercase()
            else -> SimpleDateFormat("d MMMM yyyy", Locale.ENGLISH).format(Date(ts)).lowercase()
        }
    }

    fun startOfDay(ts: Long): Long = cal(ts).apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun lastSeen(ts: Long?, now: Long = System.currentTimeMillis()): String {
        if (ts == null || ts <= 0) return "offline"
        val d = now - ts
        return when {
            d < 60_000 -> "last seen just now"
            d < 3_600_000 -> "last seen ${d / 60_000}m ago"
            d < 86_400_000 && startOfDay(ts) == startOfDay(now) -> "last seen today ${clock(ts)}"
            else -> "last seen ${short(ts, now)}"
        }
    }

    fun timer(seconds: Long): String = when {
        seconds <= 0 -> "off"
        seconds < 60 -> "${seconds}s"
        seconds < 3600 -> "${seconds / 60}m"
        seconds < 86400 -> "${seconds / 3600}h"
        seconds < 7 * 86400 -> "${seconds / 86400}d"
        else -> "${seconds / (7 * 86400)}w"
    }
}
