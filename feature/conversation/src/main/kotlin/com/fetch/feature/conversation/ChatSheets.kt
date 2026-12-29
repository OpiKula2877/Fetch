package com.fetch.feature.conversation

import com.fetch.core.designsystem.plate
import com.fetch.core.designsystem.scenery
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fetch.core.data.FoundMessage
import com.fetch.core.database.ScheduledEntity
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.FoundRow
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.MomentPicker
import com.fetch.core.designsystem.Time
import com.fetch.core.designsystem.digits
import com.fetch.core.model.ConversationType
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Composable
fun UnsealDialog(hint: String, onTry: suspend (String) -> Boolean, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    fun go() {
        if (busy || password.isBlank()) return
        busy = true
        scope.launch { if (onTry(password)) onDismiss() else wrong = true; busy = false }
    }
    FetchSheet(onDismiss = onDismiss) {
        Column(Modifier.imePadding().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text("Sealed message", style = Fetch.type.title, color = c.text)
            if (hint.isNotBlank()) Text("Hint: $hint", style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(14.dp))
            FetchTextField(password, { password = it.take(64); wrong = false }, placeholder = "Password", onDone = ::go, error = if (wrong) "That isn't it" else null)
            Spacer(Modifier.height(14.dp))
            FetchButton("Open", ::go, Modifier.fillMaxWidth(), enabled = password.isNotBlank(), loading = busy)
        }
    }
}

// ───────────────────────── forward ─────────────────────────

@Composable
fun ForwardSheet(targets: Flow<List<Target>>, onSend: (List<Target>) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val all by targets.collectAsState(emptyList())
    val picked = remember { mutableStateListOf<String>() }
    var query by remember { mutableStateOf("") }
    FetchSheet(onDismiss = onDismiss) {
        Column(Modifier.imePadding()) {
            Text("Forward to", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            FetchTextField(query, { query = it }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), placeholder = "Search chats and rooms")
            TargetList(all, query, picked, "forward_list", Modifier.heightIn(max = 380.dp))
            FetchButton(if (picked.size > 1) "Send to ${picked.size}" else "Send", { onSend(all.filter { it.id in picked }) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), enabled = picked.isNotEmpty())
        }
    }
}

/** Chats to tick, up to ten of them. */
@Composable
internal fun TargetList(all: List<Target>, query: String, picked: SnapshotStateList<String>, tag: String, modifier: Modifier) {
    val c = Fetch.colors
    val shown = all.filter { t -> query.isBlank() || t.title.contains(query.trim(), true) || t.place?.contains(query.trim(), true) == true }
    LazyColumn(modifier.testTag(tag)) {
        items(shown, key = { it.id }) { t ->
            val on = t.id in picked
            Row(Modifier.fillMaxWidth().clickable { if (on) picked -= t.id else if (picked.size < 10) picked += t.id }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (t.type == ConversationType.SELF) Box(Modifier.size(34.dp).clip(CircleShape).background(c.surfaceHighest), contentAlignment = Alignment.Center) { Icon(FetchIcons.Bookmark, null, tint = c.text, modifier = Modifier.size(16.dp)) }
                else Avatar(t.place ?: t.title, t.avatar, size = 34.dp, square = t.type != ConversationType.DIRECT)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (t.type == ConversationType.ROOM) "# ${t.title}" else t.title, style = Fetch.type.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (t.place != null) Text(t.place, style = Fetch.type.meta, color = c.textMuted, maxLines = 1)
                }
                Box(Modifier.size(20.dp).clip(CircleShape).background(if (on) c.accent else c.surface).border(0.5.dp, if (on) c.accent else c.strokeStrong, CircleShape), contentAlignment = Alignment.Center) {
                    if (on) Icon(FetchIcons.Check, "Picked", tint = c.onAccent, modifier = Modifier.size(11.dp))
                }
            }
        }
    }
}

// ───────────────────────── later ─────────────────────────

@Composable
fun ScheduleSheet(onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    FetchSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text("Send later", style = Fetch.type.title, color = c.text)
            Text("It waits on this ${Device.NAME}, so the ${Device.NAME} has to be on and online then.", style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp, bottom = 14.dp))
            MomentPicker("Schedule", onPick)
        }
    }
}

@Composable
fun ScheduledSheet(items: List<ScheduledEntity>, onEdit: (ScheduledEntity) -> Unit, onDrop: (ScheduledEntity) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    LaunchedEffect(items.isEmpty()) { if (items.isEmpty()) onDismiss() }
    FetchSheet(onDismiss = onDismiss) {
        Text("Waiting to be sent", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            items.forEach { s ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${Time.day(s.at)}, ${Time.clock(s.at)}", style = Fetch.type.meta, color = c.textMuted)
                        Text(s.text, style = Fetch.type.body, color = c.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    IconBtn(FetchIcons.Edit, "Take back and edit", { onEdit(s) }, iconSize = 16.dp)
                    IconBtn(FetchIcons.Trash, "Don't send", { onDrop(s) }, iconSize = 16.dp)
                }
            }
        }
    }
}

// ───────────────────────── search ─────────────────────────

/** Search inside one chat, laid over it. */
@Composable
fun SearchOverlay(search: suspend (String) -> List<FoundMessage>, onOpen: (FoundMessage) -> Unit, onClose: () -> Unit) {
    val c = Fetch.colors
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<FoundMessage>?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(query) { delay(180); found = if (query.trim().length < 2) null else search(query) }
    Column(Modifier.fillMaxSize().scenery(quiet = true).statusBarsPadding().imePadding().testTag("search_overlay")) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(FetchIcons.Back, "Close search", onClose, tint = c.text)
            FetchTextField(query, { query = it }, Modifier.weight(1f).focusRequester(focus), placeholder = "Search this chat")
        }
        val list = found
        if (list != null && list.isEmpty()) Text("Nothing found. Sealed and timed messages are never searched.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(6.dp).plate(gap = false).padding(10.dp))
        LazyColumn(Modifier.fillMaxSize()) { items(list.orEmpty(), key = { it.id }) { f -> FoundRow(f.author, f.text, f.at, query) { onOpen(f) } } }
    }
}

/** Round pictures of the choices behind the plus. */
data class PlusItem(val label: String, val icon: ImageVector, val onClick: () -> Unit)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PlusSheet(items: List<PlusItem>, onDismiss: () -> Unit) {
    val c = Fetch.colors
    FetchSheet(onDismiss = onDismiss) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { p ->
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(onClick = p.onClick).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).background(c.surfaceHighest).border(0.5.dp, c.stroke, RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) { Icon(p.icon, null, tint = c.text, modifier = Modifier.size(19.dp)) }
                            Spacer(Modifier.height(6.dp))
                            Text(p.label, style = Fetch.type.label, color = c.textSecondary)
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
