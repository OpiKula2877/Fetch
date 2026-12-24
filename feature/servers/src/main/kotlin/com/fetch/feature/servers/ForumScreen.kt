package com.fetch.feature.servers

import com.fetch.core.designsystem.plated
import com.fetch.core.designsystem.framedPage
import com.fetch.core.designsystem.scenery
import com.fetch.core.protocol.ServerStateW
import com.fetch.core.designsystem.ChatBackground
import com.fetch.core.designsystem.AccentScope
import com.fetch.core.designsystem.tintOrNull
import com.fetch.core.designsystem.NameText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.RoomView
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.EmptyState
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSnackbarHost
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.Time
import com.fetch.core.model.DeliveryState
import com.fetch.core.model.Message
import com.fetch.core.protocol.Perm

/** A forum room: one card per topic, the talk happens inside. */
@Composable
fun ForumScreen(onBack: () -> Unit, onOpenPost: (String) -> Unit, onOpenServer: () -> Unit, vm: ForumViewModel = hiltViewModel()) {
    val room by vm.room.collectAsStateWithLifecycle()
    val looks by vm.looks.collectAsStateWithLifecycle()
    val state = room?.server?.state?.takeIf { looks }
    AccentScope(state?.accent ?: 0, state?.look?.accent2 ?: 0) { Forum(room, state, onBack, onOpenPost, onOpenServer, vm) }
}

@Composable
private fun Forum(room: RoomView?, look: ServerStateW?, onBack: () -> Unit, onOpenPost: (String) -> Unit, onOpenServer: () -> Unit, vm: ForumViewModel) {
    val posts by vm.posts.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val c = Fetch.colors
    var writing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.visible(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vm.visible(false) }
    if (writing) {
        NewPost(room?.room?.name ?: "", onBack = { writing = false }) { title, text -> vm.post(title, text) { writing = false } }
        return
    }
    Box(Modifier.fillMaxSize().scenery(quiet = true)) {
        ChatBackground(look?.look?.background(), picture = room?.server?.backdrop, tint = look?.accent?.tintOrNull())
        Column(Modifier.fillMaxSize()) {
            FetchTopBar(room?.room?.name ?: "", subtitle = room?.server?.name, onBack = onBack, onTitleClick = onOpenServer)
            val list = posts
            if (list != null && list.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    EmptyState("Nothing here yet", room?.room?.topic?.ifBlank { null } ?: "Start the first topic.")
                }
            } else {
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(list.orEmpty(), key = { it.id }) { m -> PostCard(m, room, Modifier.animateItem()) { onOpenPost(m.id) } }
                }
            }
            if (room?.can(Perm.SEND) == true) {
                FetchButton("New post", { writing = true }, Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding(), icon = FetchIcons.Edit)
            }
        }
        FetchSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp))
    }
}

@Composable
private fun PostCard(m: Message, room: RoomView?, modifier: Modifier, onClick: () -> Unit) {
    val c = Fetch.colors
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(c.surface).border(0.5.dp, c.hairline, shape).clickable(onClick = onClick).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (m.pinned) { Icon(FetchIcons.Pin, "Pinned", tint = c.textSecondary, modifier = Modifier.size(12.dp)); Spacer(Modifier.width(6.dp)) }
            Text(if (m.deleted) "Deleted post" else m.title ?: m.body, style = Fetch.type.title, color = if (m.deleted) c.textMuted else c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (!m.deleted && m.title != null) {
            Spacer(Modifier.height(4.dp))
            Text(m.body, style = Fetch.type.small, color = c.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(m.senderName, room?.server?.avatar(m.senderId), size = 18.dp)
            Spacer(Modifier.width(7.dp))
            Row(Modifier.weight(1f)) {
                val (first, second) = room?.server?.colors(m.senderId) ?: (0L to 0L)
                NameText(m.senderName, Fetch.type.meta, Modifier.weight(1f, fill = false), first = first.toAccent(c.textSecondary), second = second.tintOrNull())
                Text("  ·  ${Time.short(m.lastReplyAt ?: m.createdAt)}", style = Fetch.type.meta, color = c.textMuted)
            }
            Spacer(Modifier.width(8.dp))
            when (m.state) {
                DeliveryState.FAILED -> Text("not posted", style = Fetch.type.meta, color = c.danger)
                DeliveryState.SENDING, DeliveryState.SENT -> Text("waiting for host", style = Fetch.type.meta, color = c.textMuted)
                else -> {
                    val likes = m.reactions.sumOf { it.senderIds.size }
                    if (likes > 0) Text("${m.reactions.joinToString("") { if (it.emoji.startsWith(":")) "" else it.emoji }} $likes   ", style = Fetch.type.meta, color = c.textSecondary)
                    Icon(FetchIcons.Thread, null, tint = c.icon, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("${m.threadCount}", style = Fetch.type.meta, color = c.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun NewPost(room: String, onBack: () -> Unit, onPost: (String, String) -> Unit) {
    val c = Fetch.colors
    var title by rememberSaveable { mutableStateOf("") }
    var text by rememberSaveable { mutableStateOf("") }
    androidx.activity.compose.BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().scenery(quiet = true).imePadding()) {
        FetchTopBar("New post", subtitle = room, onBack = onBack)
        Column(Modifier.weight(1f).framedPage().padding(vertical = if (plated()) 8.dp else 16.dp)) {
            FetchTextField(title, { title = it.take(120) }, label = "Title", placeholder = "What is it about?", imeAction = androidx.compose.ui.text.input.ImeAction.Next)
            Spacer(Modifier.height(14.dp))
            FetchTextField(text, { text = it.take(8_000) }, label = "Text", placeholder = "Say more…", singleLine = false, minLines = 6, maxLines = 14, imeAction = androidx.compose.ui.text.input.ImeAction.Default)
        }
        FetchButton("Post", { onPost(title, text) }, Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding(), enabled = title.isNotBlank() && text.isNotBlank())
    }
}
