package com.fetch.feature.stories

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fetch.core.data.Story
import com.fetch.core.data.StoryNote
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.protocol.NoteW
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What everybody has written under a story, and a place to write. [typing]: the keyboard comes up with it. */
@Composable
internal fun Comments(story: Story, notes: List<StoryNote>, vm: StoriesViewModel, typing: Boolean, onDismiss: () -> Unit) = FetchSheet(onDismiss) {
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val field = remember { FocusRequester() }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun send() {
        val said = text.trim()
        if (said.isEmpty() || busy) return
        busy = true; problem = null
        scope.launch {
            try { vm.comment(story.id, said); text = "" } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.message ?: "Couldn't send it" }
            busy = false
        }
    }
    LaunchedEffect(notes.size) { if (notes.isNotEmpty()) list.animateScrollToItem(notes.lastIndex) }
    if (typing) LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    Column(Modifier.imePadding().testTag("comments")) {
        Text("Comments", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
        Text("Everybody who sees ${if (story.day != null) "this photo" else "this story"} can read them.", style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        LazyColumn(Modifier.heightIn(max = 340.dp), list) {
            items(notes, key = { it.id }) { n ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)) {
                    Avatar(n.name, n.avatar, size = 30.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (n.mine) "You" else n.name, style = Fetch.type.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            Text(age(n.at), style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(start = 8.dp))
                        }
                        Text(n.text, style = Fetch.type.body, color = c.textSecondary)
                    }
                    if (n.droppable) IconBtn(FetchIcons.Trash, "Delete this comment", { vm.dropComment(n.id) }, size = 34.dp, iconSize = 14.dp, tint = c.icon)
                }
            }
        }
        if (notes.isEmpty()) Text("Nobody has written anything yet.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
        FetchTextField(
            text, { text = it.take(NoteW.MAX) }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(field), placeholder = "Add a comment", singleLine = true,
            imeAction = ImeAction.Send, onDone = ::send, error = problem,
            trailing = { IconBtn(FetchIcons.Send, "Send the comment", ::send, size = 26.dp, iconSize = 15.dp, tint = if (text.isBlank()) c.icon else c.text, enabled = text.isNotBlank() && !busy) },
        )
    }
}
