package com.fetch.feature.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.Story
import com.fetch.core.data.StoryRing
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.WholeScreen
import com.fetch.core.protocol.Streaks
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

/** "25 December 2026", for a day counted as in [Streaks]. */
internal fun dated(day: Long): String = DATE.format(LocalDate.ofEpochDay(day))

/** When it was taken: what the clock said where we were, or in Prague if that was the same. */
internal fun taken(s: Story): String = s.place?.clock(s.at, Streaks.ZONE) ?: clockIn(s.at)

/** The time by the clock the days go by. */
internal fun clockIn(at: Long): String = CLOCK.format(Instant.ofEpochMilli(at).atZone(Streaks.ZONE))

/** The months from that of the day [first] to that of [today], the latest first. */
internal fun months(first: Long?, today: Long): List<YearMonth> {
    val now = YearMonth.from(LocalDate.ofEpochDay(today))
    val from = first?.let { YearMonth.from(LocalDate.ofEpochDay(it)) } ?: now
    return generateSequence(now) { it.minusMonths(1) }.takeWhile { it >= from }.toList().ifEmpty { listOf(now) }
}

/** The days of a month in weeks from Monday to Sunday. Null where a week belongs to another month. */
internal fun weeks(m: YearMonth): List<List<Long?>> =
    (List<Long?>(m.atDay(1).dayOfWeek.value - 1) { null } + (1..m.lengthOfMonth()).map { m.atDay(it).toEpochDay() }).chunked(7).map { it + List(7 - it.size) { null } }

/** All our photos of the day in a calendar. Only we have them. */
@Composable
internal fun ArchiveScreen(vm: StoriesViewModel, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val kept by vm.archive.collectAsStateWithLifecycle()
    val me by vm.me.collectAsStateWithLifecycle()
    val now by produceState(vm.today()) { while (true) { value = vm.today(); delay(10_000) } }
    val photos = kept.orEmpty()
    val byDay = remember(photos) { photos.associateBy { it.day } }
    // A photo from a linked phone may be a moment ahead of this clock.
    val today = maxOf(now, photos.lastOrNull()?.day ?: now)
    val months = remember(photos.firstOrNull()?.day, today) { months(photos.firstOrNull()?.day, today) }
    /** What the viewer goes through, and where it begins. */
    var shown by remember { mutableStateOf<Pair<StoryRing, String>?>(null) }

    WholeScreen(onDismiss) {
        Column(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().testTag("archive"), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(FetchIcons.Back, "Back from the archive", onDismiss, tint = c.text)
                Column(Modifier.padding(start = 4.dp)) {
                    Text("Archive", style = Fetch.type.title, color = c.text)
                    Text("Only you can see it" + when (photos.size) { 0 -> ""; 1 -> " · 1 photo"; else -> " · ${photos.size} photos" }, style = Fetch.type.meta, color = c.textMuted)
                }
            }
            if (kept != null) LazyColumn(Modifier.weight(1f).widthIn(max = 560.dp).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(26.dp)) {
                if (photos.isEmpty()) item { Text("Every photo of the day you take stays here, also when its day is over.", style = Fetch.type.small, color = c.textMuted) }
                items(months, key = { it.toString() }) { m ->
                    Month(m, byDay, today, vm) { s -> shown = StoryRing(me?.id.orEmpty(), true, me?.profile?.displayName.orEmpty(), me?.profile?.avatar, photos) to s.id }
                }
            }
        }
        shown?.let { (ring, id) -> StoryViewer(listOf(ring), 0, vm, onChat = {}, onAdd = {}, onDismiss = { shown = null }, first = id, archive = true) }
    }
}

@Composable
private fun Month(m: YearMonth, photos: Map<Long?, Story>, today: Long, vm: StoriesViewModel, onOpen: (Story) -> Unit) {
    val c = Fetch.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(MONTH.format(m), style = Fetch.type.bodyStrong, color = c.text, modifier = Modifier.padding(bottom = 4.dp))
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su").forEach { Text(it, style = Fetch.type.label, color = c.textMuted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f).padding(bottom = 2.dp)) }
        }
        weeks(m).forEach { week ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                week.forEach { day -> if (day == null) Spacer(Modifier.weight(1f)) else Day(day, photos[day], day == today, day > today, vm, Modifier.weight(1f), onOpen) }
            }
        }
    }
}

@Composable
private fun Day(day: Long, photo: Story?, now: Boolean, ahead: Boolean, vm: StoriesViewModel, modifier: Modifier, onOpen: (Story) -> Unit) {
    val c = Fetch.colors
    val shape = RoundedCornerShape(8.dp)
    val number = LocalDate.ofEpochDay(day).dayOfMonth.toString()
    Box(
        modifier.aspectRatio(1f).clip(shape).then(if (ahead) Modifier else Modifier.background(c.surface))
            .then(if (now) Modifier.border(1.dp, c.strokeStrong, shape) else Modifier)
            .then(if (photo != null) Modifier.clickable { onOpen(photo) } else Modifier)
            .clearAndSetSemantics {
                contentDescription = dated(day) + if (photo != null) ", photo" else ""
                if (photo != null) { role = Role.Button; onClick("Open the photo") { onOpen(photo); true } }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (photo == null) Text(number, style = Fetch.type.meta, color = if (ahead) c.textMuted.copy(alpha = 0.4f) else c.textMuted)
        else {
            Photo(photo, vm, Modifier.fillMaxSize(), 320)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.6f))))
            Text(number, style = Fetch.type.label, color = Color.White, modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 5.dp, vertical = 3.dp))
        }
    }
}
