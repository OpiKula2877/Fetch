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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fetch.core.data.Story
import com.fetch.core.data.StoryNote
import com.fetch.core.data.Taggable
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.protocol.NoteW
import com.fetch.core.protocol.TagW
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * What everybody has written under a story, and a place to write. [typing]: the keyboard comes up with it.
 * [over]: its day is over, so there is nobody left to write to.
 */
@Composable
internal fun Comments(story: Story, notes: List<StoryNote>, vm: StoriesViewModel, typing: Boolean, over: Boolean = false, onDismiss: () -> Unit) = FetchSheet(onDismiss) {
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val field = remember { FocusRequester() }
    var text by remember { mutableStateOf(TextFieldValue()) }
    val people by produceState(emptyList<Taggable>(), notes.size) { value = vm.taggable(story.id) }
    // Who was picked, for people who go by the same name.
    val picked = remember { mutableStateMapOf<String, String>() }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun send() {
        val said = text.text
        if (said.isBlank() || busy) return
        busy = true; problem = null
        scope.launch {
            try { vm.comment(story.id, said, named(said, people, picked)); text = TextFieldValue(); picked.clear(); runCatching { field.requestFocus() } } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = e.message ?: "Couldn't send it" }
            busy = false
        }
    }
    LaunchedEffect(notes.size) { if (notes.isNotEmpty()) list.animateScrollToItem(notes.lastIndex) }
    if (typing) LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    Column(Modifier.imePadding().testTag("comments")) {
        Text("Comments", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
        Text(if (over) "They stay here with your photo. Only you can read them now." else "Everybody who sees ${if (story.day != null) "this photo" else "this story"} can read them.", style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        LazyColumn(Modifier.heightIn(max = 340.dp), list) {
            items(notes, key = { it.id }) { n ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)) {
                    Avatar(n.name, n.avatar, size = 30.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (n.mine) "You" else n.name, style = Fetch.type.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            Text(if (over) clockIn(n.at) else age(n.at), style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(start = 8.dp))
                        }
                        Text(remember(n, c) { marked(n.text, n.names.map { it.from to it.to }, c.text, n.names.filter { it.me }.map { it.from to it.to }, c.accent.copy(alpha = 0.18f)) }, style = Fetch.type.body, color = c.textSecondary)
                    }
                    if (n.droppable) IconBtn(FetchIcons.Trash, "Delete this comment", { vm.dropComment(n.id) }, size = 34.dp, iconSize = 14.dp, tint = c.icon)
                }
            }
        }
        if (notes.isEmpty()) Text("Nobody has written anything yet.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
        if (over) { Spacer(Modifier.padding(top = 12.dp)); return@Column }
        val at = asked(text)
        val offers = if (at == null) emptyList() else offers(text.text.substring(at + 1, text.selection.end), people)
        fun take(p: Taggable) {
            val insert = "@${p.name} "
            val whole = text.text.replaceRange(at ?: return, text.selection.end, insert)
            if (whole.length > NoteW.MAX) return
            picked[p.name.lowercase()] = p.tag
            text = TextFieldValue(whole, TextRange(at + insert.length))
            // A click with the mouse takes it away.
            runCatching { field.requestFocus() }
        }
        if (offers.isNotEmpty()) LazyRow(Modifier.fillMaxWidth().padding(top = 6.dp).testTag("taggable"), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(offers, key = { it.tag }) { p ->
                Row(
                    Modifier.clip(CircleShape).background(c.surfaceHigh).border(0.5.dp, c.stroke, CircleShape).clickable { take(p) }.semantics { contentDescription = "Mention ${p.shown}" }.padding(start = 4.dp, end = 11.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(p.shown, p.avatar, size = 22.dp)
                    Spacer(Modifier.width(7.dp))
                    Text(p.shown, style = Fetch.type.label, color = c.text, maxLines = 1)
                }
            }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.surface).border(0.5.dp, if (problem != null) c.danger else c.stroke, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (text.text.isEmpty()) Text("Add a comment, @ to mention somebody", style = Fetch.type.body, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicTextField(
                        text, { if (it.text.length <= NoteW.MAX) text = it },
                        Modifier.fillMaxWidth().focusRequester(field).onPreviewKeyEvent { e -> if (e.key == Key.Tab && offers.isNotEmpty()) { if (e.type == KeyEventType.KeyDown) take(offers.first()); true } else false },
                        textStyle = Fetch.type.body.copy(color = c.text), singleLine = true, cursorBrush = SolidColor(c.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onAny = { send() }),
                        // Only the look changes, every letter stays where it is.
                        visualTransformation = { t -> TransformedText(marked(t.text, named(t.text, people, picked).map { it.from to it.to }, c.accent), OffsetMapping.Identity) },
                    )
                }
                IconBtn(FetchIcons.Send, "Send the comment", ::send, size = 26.dp, iconSize = 15.dp, tint = if (text.text.isBlank()) c.icon else c.text, enabled = text.text.isNotBlank() && !busy)
            }
            problem?.let { Text(it, style = Fetch.type.small, color = c.danger, modifier = Modifier.padding(top = 5.dp)) }
        }
    }
}

/** Where the @ stands whose name is being written at the cursor. */
private fun asked(v: TextFieldValue): Int? {
    if (!v.selection.collapsed) return null
    val at = v.text.lastIndexOf('@', v.selection.end - 1)
    return at.takeIf { it >= 0 && v.selection.end - it <= 40 && (it == 0 || !v.text[it - 1].isLetterOrDigit()) }
}

/** Everybody after a bare @, and nobody any more once a name is complete. */
private fun offers(word: String, people: List<Taggable>): List<Taggable> =
    if (people.any { it.name.equals(word, ignoreCase = true) }) emptyList() else people.filter { it.name.contains(word, ignoreCase = true) || it.shown.contains(word, ignoreCase = true) }.sortedByDescending { word.isNotEmpty() && (it.shown.startsWith(word, ignoreCase = true) || it.name.startsWith(word, ignoreCase = true)) }.take(20)

/** Whom [text] names, whether they were picked or written out. */
internal fun named(text: String, people: List<Taggable>, picked: Map<String, String>): List<TagW> {
    val found = ArrayList<TagW>()
    var i = text.indexOf('@')
    while (i >= 0 && found.size < TagW.MOST) {
        val here = if (i > 0 && text[i - 1].isLetterOrDigit()) emptyList() else people.filter { p ->
            val end = i + 1 + p.name.length
            text.regionMatches(i + 1, p.name, 0, p.name.length, ignoreCase = true) && (end >= text.length || !text[end].isLetterOrDigit())
        }
        // "Ann Lee" before "Ann", and of two with the same name the one that was picked.
        val most = here.maxOfOrNull { it.name.length } ?: 0
        val who = here.filter { it.name.length == most }.let { all -> all.firstOrNull { it.tag == picked[it.name.lowercase()] } ?: all.firstOrNull() }
        if (who != null) found += TagW(who.tag, i, i + 1 + most)
        i = text.indexOf('@', i + 1 + most)
    }
    return found
}

private fun marked(text: String, names: List<Pair<Int, Int>>, color: Color, own: List<Pair<Int, Int>> = emptyList(), behind: Color = Color.Unspecified) = buildAnnotatedString {
    append(text)
    names.forEach { (a, b) -> addStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold), a, b) }
    own.forEach { (a, b) -> addStyle(SpanStyle(background = behind), a, b) }
}
