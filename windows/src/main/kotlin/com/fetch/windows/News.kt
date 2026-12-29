package com.fetch.windows

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import com.fetch.core.call.CallRecord
import com.fetch.core.data.Notifier
import com.fetch.core.data.PlannedEvent
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.UPDATE_LATER
import com.fetch.core.designsystem.UPDATE_READY
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One thing to be told about, on a small card in the corner of the screen. */
data class Item(
    val account: String, val key: String, val title: String, val lines: List<String>, val avatar: ByteArray?, val goal: Goal,
    /** The chat a reply goes to. */
    val chat: String? = null, val at: Long = System.nanoTime(),
) {
    override fun equals(other: Any?) = other is Item && other.account == account && other.key == key && other.at == at
    override fun hashCode() = key.hashCode()
}

/** Collects what all accounts have to say while nobody is looking. */
class News(private val tones: Tones, private val free: () -> Boolean = Win::undisturbed) {
    private val _items = MutableStateFlow<List<Item>>(emptyList())
    val items: StateFlow<List<Item>> = _items.asStateFlow()

    fun tell(i: Item) { show(i) }

    /** False when nobody could see it right now. */
    private fun show(i: Item): Boolean {
        val ways = Computer.ways.value
        // A game, a film or a talk on the whole screen isn't covered. What came waits in the app.
        if (!ways.popups || !free()) return false
        _items.update { all ->
            val before = all.firstOrNull { it.account == i.account && it.key == i.key }
            val now = if (before != null && i.chat != null) i.copy(lines = (before.lines - i.lines.toSet() + i.lines).takeLast(3), goal = if (before.goal == i.goal) i.goal else Goal.Chat(i.chat)) else i
            (all.filter { it !== before } + now).takeLast(MOST)
        }
        if (ways.sound) tones.ping()
        return true
    }

    fun drop(account: String, key: String) = _items.update { all -> all.filterNot { it.account == account && it.key == key } }
    fun dropAll(account: String) = _items.update { all -> all.filterNot { it.account == account } }

    fun notifier(account: String) = object : Notifier {
        override fun message(conversationId: String, title: String, text: String, avatar: ByteArray?, thread: String?) = tell(Item(account, conversationId, title, listOf(text), avatar, Goal.Chat(conversationId, thread), conversationId))
        override fun contactRequest(contactId: String, name: String) = tell(Item(account, contactId, "Contact request", listOf("$name wants to connect"), null, Goal.Contacts))
        override fun joinRequest(serverId: String, serverName: String, name: String) = tell(Item(account, serverId, "$name wants to join", listOf(serverName), null, Goal.Server(serverId)))
        override fun serverNews(serverId: String, title: String, text: String) = tell(Item(account, serverId, title, listOf(text), null, Goal.Server(serverId)))
        override fun story(id: String, title: String, text: String, heart: Boolean) = tell(Item(account, "story:$id$title", title, listOf(text), null, Goal.Story(id, heart)))
        override fun cancelStory(id: String, hearts: Boolean) = _items.update { all -> all.filterNot { it.account == account && it.goal == Goal.Story(id, hearts) } }
        override fun cancel(conversationId: String) { drop(account, conversationId); drop(account, "missed:$conversationId") }
        override fun cancelServer(serverId: String) = drop(account, serverId)
    }

    fun missed(account: String, r: CallRecord) =
        tell(Item(account, "missed:${r.conversationId}", if (r.video) "Missed video call" else "Missed call", listOf(r.callerName.ifEmpty { "Someone" } + " called you"), null, Goal.Chat(r.conversationId)))

    /** Something we said we would come to. [secret]: notifications may not say what. */
    fun event(account: String, e: PlannedEvent, now: Long, secret: Boolean) {
        val min = ((e.event.at - now + 30_000) / 60_000).toInt()
        val starts = when { min > 1 -> "Starts in $min min"; min >= -1 -> "Starts now"; else -> "Has started" }
        tell(Item(account, "event:${e.messageId}", if (secret) "An event" else e.event.title, listOf(if (secret || e.event.place.isBlank()) starts else "$starts · ${e.event.place}"), null, Goal.Chat(e.conversationId, e.threadRoot, e.messageId)))
    }

    /** A new version lies here ready. The card has two buttons, see [Card]. */
    fun update(account: String): Boolean = show(Item(account, "update", UPDATE_READY, emptyList(), null, Goal.Update))

    private companion object { const val MOST = 3 }
}

/** The cards themselves, above the clock. [onOpen] brings up the app at the right place. */
@Composable
fun NewsWindow(desk: Desk, news: News, onOpen: (String, Goal) -> Unit) {
    val items by news.items.collectAsState()
    if (items.isEmpty()) return
    var typing by remember { mutableStateOf(false) }
    // Exactly as large as the cards: what is beside them stays clickable.
    val state = remember { DpSize(372.dp, 120.dp).let { WindowState(position = corner(it), size = it) } }
    val density = LocalDensity.current
    Window(
        onCloseRequest = {}, state = state,
        title = "Fetch", icon = AppMark, undecorated = true, transparent = true, resizable = false, alwaysOnTop = true, focusable = typing,
    ) {
        LaunchedEffect(Unit) { Shield.apply() }
        LaunchedEffect(typing) { if (typing) { window.toFront(); window.requestFocus() } }
        Box(Modifier.fillMaxSize().wrapContentHeight(Alignment.Bottom, unbounded = true)) {
            Box(Modifier.onSizeChanged { s ->
                val size = DpSize(372.dp, with(density) { s.height.toDp() })
                if (s.height > 0 && size != state.size) { state.size = size; state.position = corner(size) }
            }.padding(12.dp)) { NewsCards(desk, news, { typing = it }, onOpen) }
        }
    }
}

@Composable
internal fun NewsCards(desk: Desk, news: News, onType: (Boolean) -> Unit, onOpen: (String, Goal) -> Unit) {
    val items by news.items.collectAsState()
    val accounts by desk.accounts.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { i ->
            val a = accounts.firstOrNull { it.id == i.account } ?: return@forEach
            key(i.account, i.key) { Frame(a) { Card(i, a, several = accounts.size > 1, news, onType) { onOpen(i.account, i.goal) } } }
        }
    }
}

@Composable
private fun Card(i: Item, account: Account, several: Boolean, news: News, onType: (Boolean) -> Unit, onOpen: () -> Unit) {
    val c = Fetch.colors
    val source = remember { MutableInteractionSource() }
    val over by source.collectIsHoveredAsState()
    var reply by remember { mutableStateOf<String?>(null) }
    fun away() { onType(false); news.drop(i.account, i.key) }
    // The time starts again with every new line, and stands still under the mouse or while a reply is written.
    LaunchedEffect(i.at, over, reply != null) { if (!over && reply == null) { delay(if (i.goal == Goal.Update) 20_000 else 7_000); away() } }
    val come = remember { MutableTransitionState(false).apply { targetState = true } }
    val shape = RoundedCornerShape(16.dp)
    AnimatedVisibility(come, enter = fadeIn(tween(160)) + slideInHorizontally(tween(220)) { it / 5 }, exit = fadeOut(tween(120))) {
        Column(
            Modifier.fillMaxWidth().clip(shape).background(c.surfaceHigh).border(0.5.dp, c.strokeStrong, shape).hoverable(source)
                .clickable(role = Role.Button, onClickLabel = "Open") { away(); onOpen() }.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 12.dp).testTag("news"),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Row(Modifier.weight(1f).padding(top = 7.dp)) {
                    if (i.goal != Goal.Update) {
                        Avatar(i.title, i.avatar, size = 36.dp)
                        Spacer(Modifier.width(12.dp))
                    }
                    Column {
                        Text(i.title, style = Fetch.type.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        i.lines.forEach { Text(it, style = Fetch.type.small, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        if (several && i.goal != Goal.Update) account.parts.identity.identity.value?.profile?.displayName?.let { Text("for $it", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(top = 3.dp)) }
                    }
                }
                if (i.chat != null && reply == null) IconBtn(FetchIcons.Reply, "Reply", { reply = ""; onType(true) }, size = 30.dp, iconSize = 15.dp)
                if (i.goal != Goal.Update) IconBtn(FetchIcons.Close, "Dismiss", ::away, size = 30.dp, iconSize = 14.dp)
            }
            if (i.goal == Goal.Update) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FetchButton("Update", { away(); account.parts.updates.install() })
                FetchButton(UPDATE_LATER, { away(); account.parts.updates.askLater() }, secondary = true)
            }
            val r = reply
            if (r != null && i.chat != null) {
                val field = remember { FocusRequester() }
                LaunchedEffect(Unit) { delay(120); runCatching { field.requestFocus() } }
                fun send() {
                    val text = r.trim()
                    if (text.isNotEmpty()) account.scope.launch { runCatching { account.parts.engine.sendText(i.chat, text); account.parts.engine.markRead(i.chat) } }
                    away()
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp, end = 8.dp).clip(RoundedCornerShape(12.dp)).background(c.surface).border(0.5.dp, c.stroke, RoundedCornerShape(12.dp)), verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(
                        r, { reply = it }, maxLines = 4, textStyle = Fetch.type.body.copy(color = c.text), cursorBrush = SolidColor(c.text),
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 9.dp).focusRequester(field).testTag("news_reply").onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) false
                            else when (e.key) { Key.Enter, Key.NumPadEnter -> { send(); true }; Key.Escape -> { reply = null; onType(false); true }; else -> false }
                        },
                    )
                    IconBtn(FetchIcons.Send, "Send", ::send, size = 34.dp, iconSize = 15.dp, tint = c.text)
                }
            }
        }
    }
}
