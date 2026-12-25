package com.fetch.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val ROW = 34.dp

/** A drum of values that clicks into place. */
@Composable
fun Wheel(values: List<String>, selected: Int, onSelect: (Int) -> Unit, label: String, modifier: Modifier = Modifier) {
    val c = Fetch.colors
    val state = rememberLazyListState(selected.coerceIn(values.indices))
    val scope = rememberCoroutineScope()
    val pick by rememberUpdatedState(onSelect)
    val centre by remember { derivedStateOf { state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset > (state.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 1) / 2) 1 else 0 } }
    LaunchedEffect(state) { snapshotFlow { state.isScrollInProgress to centre }.filter { !it.first }.distinctUntilChanged().collect { pick(it.second) } }
    // Set from outside, by one of the quick choices.
    LaunchedEffect(selected) { if (!state.isScrollInProgress && selected != centre) state.scrollToItem(selected.coerceIn(values.indices)) }
    Box(modifier.height(ROW * 3).semantics { contentDescription = label; stateDescription = values.getOrElse(centre) { "" } }.testTag("wheel_$label"), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(ROW).clip(RoundedCornerShape(9.dp)).background(c.surfaceHighest))
        LazyColumn(state = state, flingBehavior = rememberSnapFlingBehavior(state), contentPadding = PaddingValues(vertical = ROW), modifier = Modifier.fillMaxWidth().height(ROW * 3)) {
            items(values.size) { i ->
                Box(Modifier.fillMaxWidth().height(ROW).clickableNoRipple { scope.launch { state.animateScrollToItem(i) } }, contentAlignment = Alignment.Center) {
                    Text(values[i], style = if (i == centre) Fetch.type.title else Fetch.type.body, color = if (i == centre) c.text else c.textMuted, textAlign = TextAlign.Center, maxLines = 1)
                }
            }
        }
    }
}

/** Picks a moment in the next year. */
@Composable
fun MomentPicker(confirm: String, onPick: (Long) -> Unit, modifier: Modifier = Modifier, start: Long? = null) {
    val c = Fetch.colors
    val opened = remember { System.currentTimeMillis() }
    // Five minutes ahead and rounded, so the first tap already makes sense.
    val first = remember { start ?: ((opened / 300_000 + 2) * 300_000) }
    val today = remember { Time.startOfDay(opened) }
    fun at(day: Int, h: Int, m: Int) = Calendar.getInstance().apply { timeInMillis = today; add(Calendar.DAY_OF_YEAR, day); set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m) }.timeInMillis
    fun part(ts: Long, f: Int) = Calendar.getInstance().apply { timeInMillis = ts }.get(f)
    fun dayOf(ts: Long) = ((Time.startOfDay(ts) - today + 43_200_000) / 86_400_000).toInt().coerceIn(0, 365)
    var day by remember { mutableIntStateOf(dayOf(first)) }
    var hour by remember { mutableIntStateOf(part(first, Calendar.HOUR_OF_DAY)) }
    var minute by remember { mutableIntStateOf(part(first, Calendar.MINUTE)) }
    fun set(ts: Long) { day = dayOf(ts); hour = part(ts, Calendar.HOUR_OF_DAY); minute = part(ts, Calendar.MINUTE) }
    val days = remember {
        List(366) { i -> when (i) { 0 -> "Today"; 1 -> "Tomorrow"; else -> SimpleDateFormat("EEE d MMM", Locale.ENGLISH).format(Date(at(i, 12, 0))) } }
    }
    val picked = at(day, hour, minute)
    Column(modifier) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("In an hour", false, { set(opened + 3_600_000) })
            if (part(opened, Calendar.HOUR_OF_DAY) < 19) Pill("This evening", false, { set(at(0, 20, 0)) })
            Pill("Tomorrow morning", false, { set(at(1, 9, 0)) })
            Pill("In a week", false, { set(opened + 7 * 86_400_000L) })
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Wheel(days, day, { day = it }, "Day", Modifier.weight(2f))
            Wheel(List(24) { "%02d".format(it) }, hour, { hour = it }, "Hour", Modifier.weight(1f))
            Wheel(List(60) { "%02d".format(it) }, minute, { minute = it }, "Minute", Modifier.weight(1f))
        }
        Spacer(Modifier.height(14.dp))
        val past = picked <= System.currentTimeMillis()
        if (past) Text("That moment is gone already.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(bottom = 8.dp))
        FetchButton(confirm, { onPick(picked) }, Modifier.fillMaxWidth(), enabled = !past)
    }
}

/** A countdown as a digital clock would show it. */
fun digits(ms: Long): String {
    val s = (ms.coerceAtLeast(0) + 999) / 1000
    val d = s / 86_400
    val hms = "%02d:%02d:%02d".format(s / 3600 % 24, s / 60 % 60, s % 60)
    return if (d > 0) "${d}d $hms" else if (s >= 3600) hms else hms.drop(3)
}
