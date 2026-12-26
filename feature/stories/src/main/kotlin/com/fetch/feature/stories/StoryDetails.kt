package com.fetch.feature.stories

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fetch.core.data.StoryFriend
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchSwitch
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.Wheel
import com.fetch.core.protocol.Body

private val STAYS = listOf("6 hours" to 6 * HOUR, "24 hours" to DAY, "3 days" to 3 * DAY, "1 week" to 7 * DAY, "1 month" to 30 * DAY)

/** The last step: what it is called, how long it stays and who sees it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StoryDetails(m: Making, d: Draft, art: Art, vm: StoriesViewModel, onBack: () -> Unit) {
    val c = Fetch.colors
    val fonts = LocalFontFamilyResolver.current
    var friends by remember { mutableStateOf<List<StoryFriend>?>(null) }
    var choosing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { val all = vm.friends(); if (m.hidden == null) m.hidden = all.filter { it.hidden }.map { it.id }.toSet(); friends = all }
    val hidden = m.hidden.orEmpty()

    Column(Modifier.fillMaxSize().testTag("story_details"), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(FetchIcons.Back, "Back to the ${m.what}", onBack, tint = c.text, enabled = !m.busy)
            Text(if (m.moment) "Photo of the day" else "New story", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(start = 4.dp))
        }
        Column(Modifier.weight(1f).widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Canvas(Modifier.width(98.dp).aspectRatio(WIDE / TALL).clip(RoundedCornerShape(12.dp)).background(c.surface)) { story(d, art) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FetchTextField(m.title, { m.title = it.take(Body.Story.MAX_TITLE) }, label = "Title", placeholder = "Three days in the Alps")
                    FetchTextField(m.about, { m.about = it.take(Body.Story.MAX_ABOUT) }, label = "Description", placeholder = "Optional", singleLine = false, minLines = 3, maxLines = 5)
                }
            }
            if (m.moment) {
                val all = friends.orEmpty(); val sees = all.count { !it.hidden }
                Text(
                    "It stays until midnight. " + when { all.isEmpty() -> "Friends you add in the meantime will see it."; sees == all.size -> "All your friends see it."; else -> "Friends you left out of stories don't get it: $sees of ${all.size} see it." },
                    style = Fetch.type.small, color = c.textSecondary,
                )
            } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("How long it stays", style = Fetch.type.label, color = c.textSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    STAYS.forEach { (label, ms) -> Pill(label, m.stay == ms, { m.stay = ms }) }
                    Pill("Other", m.stay == null, { m.stay = null })
                }
                if (m.stay == null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Wheel(List(31) { if (it == 1) "1 day" else "$it days" }, m.days, { m.days = it; if (it == 30) m.hours = 0; if (it == 0 && m.hours == 0) m.hours = 1 }, "Days", Modifier.weight(1f))
                    Wheel(List(24) { if (it == 1) "1 hour" else "$it hours" }, m.hours, { m.hours = if (m.days == 30) 0 else if (m.days == 0) it.coerceAtLeast(1) else it }, "Hours", Modifier.weight(1f))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Who sees it", style = Fetch.type.label, color = c.textSecondary)
                val all = friends
                val out = all?.count { it.id in hidden } ?: 0
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surfaceHigh).clickable(enabled = !all.isNullOrEmpty()) { choosing = true }.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(FetchIcons.Users, null, tint = c.icon, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(when { all == null -> "Friends"; all.isEmpty() -> "Nobody yet"; out == 0 -> when (all.size) { 1 -> "Your one friend"; 2 -> "Both friends"; else -> "All ${all.size} friends" }; else -> "${all.size - out} of ${all.size} friends" }, style = Fetch.type.body, color = c.text)
                        Text(
                            when { all == null -> ""; all.isEmpty() -> "Friends you add while it is up will see it."; out == 0 -> "Leave somebody out"; else -> "Without " + all.filter { it.id in hidden }.joinToString(", ") { it.name } },
                            style = Fetch.type.small, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!all.isNullOrEmpty()) Icon(FetchIcons.ChevronRight, null, tint = c.icon, modifier = Modifier.size(14.dp))
                }
            }
            }
            Spacer(Modifier.height(4.dp))
        }
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            m.problem?.let { Text(it, style = Fetch.type.small, color = c.danger) }
            FetchButton(m.done?.takeIf { m.busy && it < 1f }?.let { "Preparing the video, ${(it * 100).toInt()} %" } ?: if (m.busy) "Sharing" else "Share", { vm.share(m, fonts) }, Modifier.fillMaxWidth(), enabled = !m.busy && friends != null, loading = m.busy)
        }
    }
    if (choosing) FetchSheet({ choosing = false }) {
        Text("Who sees it", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
        Text("Whoever is off isn't told that there is a story.", style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(friends.orEmpty(), key = { it.id }) { f ->
                val on = f.id !in hidden
                Person(f.name, null, f.avatar, Modifier.clickable(role = Role.Switch) { m.hidden = if (on) hidden + f.id else hidden - f.id }.semantics { stateDescription = if (on) "Sees it" else "Left out" }) { FetchSwitch(on, null) }
            }
        }
    }
}

/** Somebody in a list. */
@Composable
internal fun Person(name: String, note: String?, avatar: ByteArray?, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) = Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
    Avatar(name, avatar, size = 34.dp)
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)) {
        Text(name, style = Fetch.type.body, color = Fetch.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (note != null) Text(note, style = Fetch.type.meta, color = Fetch.colors.textMuted)
    }
    Box { trailing() }
}
