package com.fetch.feature.servers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ROW = 36.dp

/** Hours and minutes on two wheels. [minute] is the minute of the day. */
@Composable
internal fun TimeWheels(minute: Int, modifier: Modifier = Modifier, onChange: (Int) -> Unit) {
    val c = Fetch.colors
    val now by rememberUpdatedState(minute)
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(c.surface).border(0.5.dp, c.hairline, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        Box(Modifier.padding(horizontal = 8.dp).fillMaxWidth().height(ROW).background(c.surfaceHighest, RoundedCornerShape(8.dp)))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Wheel("Hour", minute / 60, 24) { onChange(it * 60 + now % 60) }
            Text(":", style = Fetch.type.title, color = c.textMuted, modifier = Modifier.padding(horizontal = 6.dp))
            Wheel("Minute", minute % 60, 60) { onChange(now / 60 * 60 + it) }
        }
    }
}

@Composable
private fun Wheel(label: String, value: Int, count: Int, onChange: (Int) -> Unit) {
    val c = Fetch.colors
    val list = rememberLazyListState(value)
    val scope = rememberCoroutineScope()
    val change by rememberUpdatedState(onChange)
    val middle by remember {
        derivedStateOf {
            val info = list.layoutInfo
            val size = info.visibleItemsInfo.firstOrNull()?.size ?: 0
            (list.firstVisibleItemIndex + if (size > 0 && list.firstVisibleItemScrollOffset > size / 2) 1 else 0).coerceIn(0, count - 1)
        }
    }
    LaunchedEffect(Unit) { snapshotFlow { middle }.distinctUntilChanged().drop(1).filter { list.isScrollInProgress }.collect { change(it) } }
    // Set from outside, for instance when another rule is opened.
    LaunchedEffect(value) { if (!list.isScrollInProgress && middle != value) list.scrollToItem(value) }
    LazyColumn(
        Modifier.width(64.dp).height(ROW * 3).clearAndSetSemantics {
            contentDescription = label
            stateDescription = "%02d".format(Locale.ROOT, value)
            progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), 0f..(count - 1).toFloat(), count - 2)
            setProgress { change(it.toInt().coerceIn(0, count - 1)); true }
        },
        state = list, flingBehavior = rememberSnapFlingBehavior(list), contentPadding = PaddingValues(vertical = ROW), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(count) { i ->
            Box(Modifier.fillMaxWidth().height(ROW).clickable(interactionSource = null, indication = null) { change(i); scope.launch { list.animateScrollToItem(i) } }, contentAlignment = Alignment.Center) {
                Text("%02d".format(Locale.ROOT, i), style = if (i == middle) Fetch.type.title else Fetch.type.body, color = if (i == middle) c.text else c.textMuted)
            }
        }
    }
}

/** Seven round toggles, Monday first. */
@Composable
internal fun DayPicker(mask: Int, onChange: (Int) -> Unit) {
    val c = Fetch.colors
    val names = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        names.forEachIndexed { i, name ->
            val on = mask and (1 shl i) != 0
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(if (on) c.accent else c.surface).border(0.5.dp, if (on) c.accent else c.stroke, CircleShape)
                    .clickable { onChange(mask xor (1 shl i)) }.clearAndSetSemantics { contentDescription = name; stateDescription = if (on) "On" else "Off" },
                contentAlignment = Alignment.Center,
            ) { Text(name.take(2), style = Fetch.type.label, color = if (on) c.onAccent else c.textSecondary) }
        }
    }
}

/** One month at a time. Days before [from] can't be picked. */
@Composable
internal fun MonthPicker(picked: LocalDate, from: LocalDate, onPick: (LocalDate) -> Unit) {
    val c = Fetch.colors
    var month by remember { mutableStateOf(YearMonth.from(picked)) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH).format(month), style = Fetch.type.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
            IconBtn(FetchIcons.Back, "Month before", { month = month.minusMonths(1) }, size = 34.dp, iconSize = 15.dp, enabled = month > YearMonth.from(from))
            IconBtn(FetchIcons.ChevronRight, "Next month", { month = month.plusMonths(1) }, size = 34.dp, iconSize = 15.dp)
        }
        Row(Modifier.fillMaxWidth()) {
            listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su").forEach { Box(Modifier.weight(1f).height(24.dp), contentAlignment = Alignment.Center) { Text(it, style = Fetch.type.meta, color = c.textMuted) } }
        }
        val lead = month.atDay(1).dayOfWeek.value - 1
        val cells = List(lead) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { i ->
                    val day = week.getOrNull(i)
                    Box(Modifier.weight(1f).height(36.dp), contentAlignment = Alignment.Center) {
                        if (day != null) {
                            val on = day == picked
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).background(if (on) c.accent else androidx.compose.ui.graphics.Color.Transparent).clickable(enabled = day >= from) { onPick(day) },
                                contentAlignment = Alignment.Center,
                            ) { Text("${day.dayOfMonth}", style = Fetch.type.small, color = when { on -> c.onAccent; day < from -> c.icon; else -> c.text }) }
                        }
                    }
                }
            }
        }
    }
}
