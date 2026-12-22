package com.fetch.feature.conversation

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.SwitchRow
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.Time
import com.fetch.core.model.Message
import com.fetch.core.protocol.Body

/** What a room's messages need from its server: pictures, names and colours. Null in private chats. */
class RoomLook(
    val emoji: Map<String, ByteArray>,
    val stickers: Map<String, ByteArray>,
    val names: List<String>,
    val avatar: (String) -> ByteArray?,
    val colors: (String) -> Pair<Long, Long>,
    val isBot: (String) -> Boolean = { false },
)

val LocalRoomLook = staticCompositionLocalOf<RoomLook?> { null }

/** Small server pictures, decoded once. */
private val pictures = LruCache<Int, ImageBitmap>(200)

@Composable
fun rememberPicture(bytes: ByteArray?): ImageBitmap? = remember(bytes) {
    if (bytes == null) return@remember null
    val key = bytes.contentHashCode()
    pictures.get(key) ?: runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()?.also { pictures.put(key, it) }
}

private val TOKEN = Regex(":([a-z0-9_]{2,24}):")

/** Text with the server's own `:emoji:` drawn as pictures and mentions set in bold. */
@Composable
fun RichText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val look = LocalRoomLook.current
    if (look == null) {
        Text(text, style = style, color = color, modifier = modifier)
        return
    }
    val found = remember(text, look.emoji) { TOKEN.findAll(text).filter { it.groupValues[1] in look.emoji }.toList() }
    // A message that is nothing but a few emoji shows them large.
    val only = found.size in 1..6 && TOKEN.replace(text, "").isBlank()
    val side = if (only) 36 else 19
    val annotated = remember(text, look.emoji, look.names) {
        buildAnnotatedString {
            fun plain(part: String) {
                var from = 0
                while (from < part.length) {
                    val at = part.indexOf('@', from)
                    val name = if (at < 0) null else (look.names + "everyone").filter { part.startsWith(it, at + 1, ignoreCase = true) }.maxByOrNull { it.length }
                    if (at < 0) { append(part.substring(from)); return }
                    append(part.substring(from, at))
                    if (name == null) { append('@'); from = at + 1 } else {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(part.substring(at, at + 1 + name.length)) }
                        from = at + 1 + name.length
                    }
                }
            }
            var last = 0
            found.forEach { m ->
                plain(text.substring(last, m.range.first))
                appendInlineContent(m.groupValues[1], m.value)
                last = m.range.last + 1
            }
            plain(text.substring(last))
        }
    }
    val inline = found.map { it.groupValues[1] }.distinct().associateWith { name ->
        InlineTextContent(Placeholder(side.sp, side.sp, PlaceholderVerticalAlign.TextCenter)) {
            rememberPicture(look.emoji[name])?.let { Image(it, name, Modifier.size(side.dp), contentScale = ContentScale.Fit) }
        }
    }
    Text(annotated, style = style, color = color, modifier = modifier, inlineContent = inline)
}

/** One reaction: a character, or a server emoji written as `:name:`. */
@Composable
fun ReactionGlyph(emoji: String, side: Int = 15) {
    val name = emoji.removeSurrounding(":")
    val picture = if (emoji.length > 2 && name != emoji) rememberPicture(LocalRoomLook.current?.emoji?.get(name)) else null
    if (picture != null) Image(picture, name, Modifier.size(side.dp), contentScale = ContentScale.Fit)
    else Text(emoji, style = Fetch.type.small, color = Fetch.colors.text)
}

@Composable
fun StickerBody(m: Message) {
    val c = Fetch.colors
    val picture = rememberPicture(LocalRoomLook.current?.stickers?.get(m.sticker))
    if (picture != null) Image(picture, "Sticker ${m.sticker}", Modifier.size(132.dp), contentScale = ContentScale.Fit)
    else Text(":${m.sticker}: sticker", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(12.dp))
}

@Composable
fun PollBody(m: Message, fg: Color, sub: Color, onVote: (List<Int>) -> Unit) {
    val p = m.poll ?: return
    val closed = p.closesAt in 1..System.currentTimeMillis()
    val mine = p.myChoices
    Column(Modifier.width(260.dp).padding(start = 12.dp, end = 12.dp, top = 10.dp)) {
        Text(p.question, style = Fetch.type.bodyStrong, color = fg)
        Spacer(Modifier.height(8.dp))
        p.options.forEachIndexed { i, o ->
            val share = if (p.voters == 0) 0f else o.votes.toFloat() / p.voters
            Row(
                Modifier.fillMaxWidth().padding(bottom = 5.dp).clip(RoundedCornerShape(9.dp))
                    .background(fg.copy(alpha = 0.06f))
                    .drawBehind { drawRect(fg.copy(alpha = 0.13f), size = Size(size.width * share, size.height)) }
                    .border(if (o.mine) 1.dp else 0.5.dp, fg.copy(alpha = if (o.mine) 0.8f else 0.16f), RoundedCornerShape(9.dp))
                    .clickable(enabled = !closed, role = if (p.multi) Role.Checkbox else Role.RadioButton) {
                        onVote(if (o.mine) mine - i else if (p.multi) mine + i else listOf(i))
                    }
                    .semantics(mergeDescendants = true) { contentDescription = "${o.text}, ${o.votes} votes" + if (o.mine) ", your vote" else "" }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RichText(o.text, Fetch.type.small, fg, Modifier.weight(1f))
                if (o.mine) { Icon(FetchIcons.Check, null, tint = fg, modifier = Modifier.size(12.dp)); Spacer(Modifier.width(6.dp)) }
                Text("${o.votes}", style = Fetch.type.meta, color = sub)
            }
        }
        val parts = listOfNotNull(
            if (p.voters == 1) "1 vote" else "${p.voters} votes",
            "several answers".takeIf { p.multi && !closed },
            when { closed -> "closed"; p.closesAt > 0 -> "until ${until(p.closesAt)}"; else -> null },
        )
        Text(parts.joinToString(" · "), style = Fetch.type.meta, color = sub)
    }
}

private fun until(at: Long) = if (Time.startOfDay(at) == Time.startOfDay(System.currentTimeMillis())) Time.clock(at) else "${Time.day(at)} ${Time.clock(at)}"

// ───────────────────────── sheets ─────────────────────────

@Composable
fun PlusSheet(canAttach: Boolean, canPoll: Boolean, look: RoomLook?, onPhoto: () -> Unit, onPoll: () -> Unit, onSticker: (String) -> Unit, onEmoji: (String) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    FetchSheet(onDismiss = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (canAttach) ListRow("Photo", icon = FetchIcons.Image, onClick = onPhoto)
            if (canPoll) ListRow("Poll", icon = FetchIcons.Poll, onClick = onPoll)
            if (look != null && look.emoji.isNotEmpty()) {
                Text("// emoji", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(start = 16.dp, top = 10.dp))
                FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    look.emoji.toSortedMap().forEach { (name, bytes) -> PictureButton(bytes, name, 30) { onEmoji(name) } }
                }
            }
            if (look != null && look.stickers.isNotEmpty()) {
                Text("// stickers", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(start = 16.dp, top = 10.dp))
                FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    look.stickers.toSortedMap().forEach { (name, bytes) -> PictureButton(bytes, name, 84) { onSticker(name) } }
                }
            }
            if (look != null && look.emoji.isEmpty() && look.stickers.isEmpty()) {
                Text("This server has no emoji or stickers of its own yet.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(16.dp))
            }
        }
    }
}

@Composable
fun PictureButton(bytes: ByteArray, name: String, side: Int, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = name, onClick = onClick).padding(6.dp).semantics { contentDescription = name }) {
        rememberPicture(bytes)?.let { Image(it, null, Modifier.size(side.dp), contentScale = ContentScale.Fit) }
    }
}

private const val HOUR = 3_600_000L

@Composable
fun PollSheet(onCreate: (Body.Poll) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    var question by remember { mutableStateOf("") }
    val options = remember { mutableStateListOf("", "") }
    var multi by remember { mutableStateOf(false) }
    var lasts by remember { mutableLongStateOf(0L) }
    val filled = options.map { it.trim() }.filter { it.isNotEmpty() }
    FetchSheet(onDismiss = onDismiss) {
        Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("New poll", style = Fetch.type.title, color = c.text)
            Spacer(Modifier.height(12.dp))
            FetchTextField(question, { question = it.take(200) }, label = "Question", placeholder = "What are we playing?")
            Spacer(Modifier.height(12.dp))
            Text("Answers", style = Fetch.type.label, color = c.textSecondary)
            options.forEachIndexed { i, o ->
                Spacer(Modifier.height(6.dp))
                FetchTextField(
                    o, { options[i] = it.take(80) }, placeholder = "Answer ${i + 1}",
                    trailing = if (options.size > 2) ({ IconBtn(FetchIcons.Close, "Remove answer ${i + 1}", { options.removeAt(i) }, size = 30.dp, iconSize = 14.dp) }) else null,
                )
            }
            if (options.size < 10) ListRow("Add an answer", icon = FetchIcons.Plus, onClick = { options.add("") })
            SwitchRow("Allow several answers", multi, { multi = it })
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0L to "No end", HOUR to "1 hour", 24 * HOUR to "1 day", 7 * 24 * HOUR to "1 week").forEach { (t, l) -> Pill(l, lasts == t, { lasts = t }) }
            }
            Spacer(Modifier.height(8.dp))
            FetchButton(
                "Start poll",
                { onCreate(Body.Poll(question.trim(), filled, multi, if (lasts == 0L) 0L else System.currentTimeMillis() + lasts)) },
                Modifier.fillMaxWidth(),
                enabled = question.isNotBlank() && filled.size >= 2 && filled.distinct().size == filled.size,
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
fun PinnedSheet(pinned: List<Message>, onJump: (Message) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    FetchSheet(onDismiss = onDismiss) {
        Text("Pinned messages", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (pinned.isEmpty()) Text("Nothing is pinned here. Hold a message to pin it.", style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.padding(16.dp))
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            pinned.forEach { m ->
                Column(Modifier.fillMaxWidth().clickable { onJump(m) }.padding(horizontal = 16.dp, vertical = 9.dp)) {
                    Text("${m.senderName} · ${Time.short(m.createdAt)}", style = Fetch.type.meta, color = c.textMuted)
                    RichText(describe(m), Fetch.type.body, c.text)
                }
            }
        }
    }
}

/** A message in a few words, for previews. */
fun describe(m: Message): String = when (m.kind) {
    com.fetch.core.model.MessageKind.VOICE -> "Voice message"
    com.fetch.core.model.MessageKind.IMAGE -> m.body.ifBlank { "Photo" }
    com.fetch.core.model.MessageKind.STICKER -> "Sticker"
    com.fetch.core.model.MessageKind.POLL -> "Poll: ${m.body}"
    else -> m.title ?: m.body
}

// ───────────────────────── suggestions ─────────────────────────

data class Suggestion(val insert: String, val label: String, val picture: ByteArray?)

/** Completes `:emo` and `@nam` at the cursor. */
fun suggest(word: String, look: RoomLook?, everyone: Boolean): List<Suggestion> {
    if (look == null || word.length < 2) return emptyList()
    val q = word.drop(1)
    return when (word[0]) {
        ':' -> look.emoji.filterKeys { it.contains(q, ignoreCase = true) }.toSortedMap().entries.take(8).map { Suggestion(":${it.key}: ", it.key, it.value) }
        '@' -> (look.names + listOfNotNull("everyone".takeIf { everyone })).filter { it.contains(q, ignoreCase = true) && !it.equals(q, ignoreCase = true) }.take(8).map { Suggestion("@$it ", "@$it", null) }
        else -> emptyList()
    }
}

@Composable
fun SuggestionStrip(items: List<Suggestion>, onPick: (Suggestion) -> Unit) {
    val c = Fetch.colors
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), maxLines = 2) {
        items.forEach { s ->
            Row(
                Modifier.clip(CircleShape).background(c.surfaceHigh).border(0.5.dp, c.stroke, CircleShape).clickable { onPick(s) }.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (s.picture != null) { rememberPicture(s.picture)?.let { Image(it, null, Modifier.size(16.dp)) }; Spacer(Modifier.width(6.dp)) }
                Text(s.label, style = Fetch.type.label, color = c.text)
            }
        }
    }
}
