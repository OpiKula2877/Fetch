package com.fetch.feature.conversation

import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.tintOrNull
import com.fetch.core.designsystem.tint
import com.fetch.core.designsystem.blend
import com.fetch.core.designsystem.Tag
import com.fetch.core.designsystem.NameText
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.fetch.core.common.Links
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.rightClick
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.Time
import com.fetch.core.designsystem.soundLength
import com.fetch.core.model.BubbleStyle
import com.fetch.core.model.DeliveryState
import com.fetch.core.model.Message
import com.fetch.core.model.MessageKind
import com.fetch.core.model.Reaction
import com.fetch.core.model.SystemEvent
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.Rsvp
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** Position of a message within a run of messages from the same sender. */
data class RunPosition(val first: Boolean, val last: Boolean)

interface BubbleCallbacks {
    fun onLongPress(m: Message)
    fun onSwipeReply(m: Message)
    fun onReaction(m: Message, emoji: String)
    fun onOpenThread(m: Message)
    fun onRetry(m: Message)
    fun onOpenImage(file: File)
    /** One of the photos sent together with [m], or all of them. */
    fun onOpenPack(m: Message, at: Int?)
    fun onJumpTo(id: String)
    fun onToggleVoice(m: Message, file: File)
    fun onVote(m: Message, options: List<Int>)
    fun onOpenFile(m: Message, file: File)
    fun onKeepSound(m: Message)
    suspend fun load(m: Message): File?
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageItem(
    m: Message,
    pos: RunPosition,
    isGroup: Boolean,
    style: BubbleStyle,
    playing: Boolean,
    progress: Float,
    highlighted: Boolean,
    cb: BubbleCallbacks,
    /** Every message [m] stands for. */
    all: List<Message> = listOf(m),
) {
    val c = Fetch.colors
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val drag = remember { Animatable(0f) }
    var fired by remember { mutableStateOf(false) }
    val threshold = 64f
    // A reaction that arrives while we watch does something to the bubble.
    val bursts = LocalBursts.current
    var place by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val reactors = m.reactions.flatMap { r -> r.senderIds.map { r.emoji to it } }.toSet()
    val seen = remember { arrayOf(reactors) }
    LaunchedEffect(reactors) {
        (reactors - seen[0]).map { it.first }.distinct().take(3).forEach { bursts?.react(it, m.id) { place } }
        seen[0] = reactors
    }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = if (pos.first) 6.dp else 1.5.dp)
            .background(if (highlighted) c.text.copy(alpha = 0.06f) else Color.Transparent)
            .pointerInput(m.id) {
                if (m.deleted) return@pointerInput
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (fired) cb.onSwipeReply(m)
                        fired = false
                        scope.launch { drag.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 700f)) }
                    },
                    onDragCancel = { scope.launch { drag.animateTo(0f) } },
                ) { _, dx ->
                    val next = (drag.value + dx / density).coerceIn(0f, 90f)
                    scope.launch { drag.snapTo(next) }
                    if (!fired && next > threshold) {
                        fired = true
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
            },
    ) {
        if (drag.value > 4f) {
            Icon(
                FetchIcons.Reply, null, tint = c.textSecondary,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 14.dp).size(18.dp)
                    .graphicsLayer { alpha = (drag.value / threshold).coerceIn(0f, 1f); scaleX = alpha; scaleY = alpha },
            )
        }
        val look = LocalRoomLook.current
        val pictured = look != null && !m.mine
        if (look != null && pictured && pos.first) {
            Box(Modifier.offset { IntOffset((drag.value * density).roundToInt(), 0) }.padding(start = 10.dp, top = 2.dp)) {
                Avatar(m.senderName, look.avatar(m.senderId), size = 28.dp)
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .offset { IntOffset((drag.value * density).roundToInt(), 0) }
                .padding(start = if (pictured) 45.dp else 12.dp, end = 12.dp),
            horizontalAlignment = if (m.mine) Alignment.End else Alignment.Start,
        ) {
            if (isGroup && !m.mine && pos.first) {
                val (first, second) = look?.colors?.invoke(m.senderId) ?: (0L to 0L)
                Row(Modifier.padding(start = if (pictured) 4.dp else 12.dp, bottom = 3.dp).grounded(), verticalAlignment = Alignment.CenterVertically) {
                    NameText(m.senderName, Fetch.type.meta, first = first.tint(c.textSecondary), second = second.tintOrNull())
                    if (look?.isBot?.invoke(m.senderId) == true) { Spacer(Modifier.width(6.dp)); Tag("bot") }
                    look?.marks?.invoke(m.senderId)?.let { (badges, level) ->
                        badges.take(3).forEach { Spacer(Modifier.width(5.dp)); Text(it.icon, style = Fetch.type.meta, color = it.color.tint(c.text)) }
                        if (level > 0) { Spacer(Modifier.width(6.dp)); Text("lv $level", style = Fetch.type.meta, color = c.textMuted) }
                    }
                }
            }
            if (m.forwarded && !m.deleted) Row(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 2.dp).grounded(), verticalAlignment = Alignment.CenterVertically) {
                Icon(FetchIcons.Forward, null, tint = c.textMuted, modifier = Modifier.size(10.dp))
                Spacer(Modifier.width(4.dp))
                Text("forwarded", style = Fetch.type.meta, color = c.textMuted)
            }
            Bubble(m, all, pos, style, playing, progress, cb, Modifier.offset { bursts?.push(m.id)?.let { IntOffset((it.x * density).roundToInt(), (it.y * density).roundToInt()) } ?: IntOffset.Zero }.onGloballyPositioned { place = it.boundsInRoot() }.combinedClickable(
                onClick = { if (m.state == DeliveryState.FAILED) cb.onRetry(m) },
                onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); cb.onLongPress(m) },
            ).rightClick { cb.onLongPress(m) })
            // An event shows its answers itself.
            val loose = if (m.effect is Fx.Event) m.reactions.filter { it.emoji !in Rsvp.all } else m.reactions
            if (loose.isNotEmpty()) Reactions(m, loose, cb)
            if (m.threadCount > 0) {
                Text(
                    "↳ ${m.threadCount} ${if (m.threadCount == 1) "reply" else "replies"}",
                    style = Fetch.type.meta,
                    color = c.textSecondary,
                    modifier = Modifier.padding(top = if (LocalOverPicture.current) 3.dp else 0.dp).grounded().clip(RoundedCornerShape(6.dp)).clickable { cb.onOpenThread(m) }.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (m.state == DeliveryState.FAILED) {
                Text("Not sent · ${Device.TAP.lowercase()} to retry", style = Fetch.type.meta, color = c.danger, modifier = Modifier.padding(top = 2.dp, end = 4.dp).grounded())
            }
        }
    }
}

private fun shapeFor(mine: Boolean, pos: RunPosition, style: BubbleStyle): Shape {
    val big = when (style) {
        BubbleStyle.ROUNDED -> 18.dp
        BubbleStyle.SHARP -> 4.dp
        BubbleStyle.MINIMAL -> 10.dp
    }
    val small = when (style) {
        BubbleStyle.ROUNDED -> 5.dp
        BubbleStyle.SHARP -> 2.dp
        BubbleStyle.MINIMAL -> 10.dp
    }
    return if (mine) {
        RoundedCornerShape(big, if (pos.first) big else small, if (pos.last) small else small, big)
    } else {
        RoundedCornerShape(if (pos.first) big else small, big, big, if (pos.last) small else small)
    }
}

@Composable
private fun Bubble(m: Message, all: List<Message>, pos: RunPosition, style: BubbleStyle, playing: Boolean, progress: Float, cb: BubbleCallbacks, modifier: Modifier) {
    val c = Fetch.colors
    val shape = shapeFor(m.mine, pos, style)
    val paint = LocalChatPaint.current.let { if (m.mine) it.mine else it.theirs }
    val minimal = style == BubbleStyle.MINIMAL
    val fx = (m.effect as? Fx)?.takeUnless { m.deleted }
    val sticker = !m.deleted && (m.kind == MessageKind.STICKER || fx is Fx.Sticker || fx is Fx.Round)
    val bg = when {
        m.deleted && LocalOverPicture.current -> c.bg.copy(alpha = 0.85f)
        m.deleted || sticker -> Color.Transparent
        m.mine && !minimal -> c.accent
        m.mine -> c.surfaceHighest
        else -> c.surfaceHigh
    }
    // The chat's own colours, wherever a bubble is drawn at all.
    val own = paint?.takeIf { !m.deleted && !sticker }
    val onAccent = own == null && m.mine && !minimal && !m.deleted && !sticker
    val fg = own?.text ?: if (onAccent) c.onAccent else c.text
    val sub = own?.text?.copy(alpha = 0.85f) ?: if (onAccent) c.onAccent.copy(alpha = 0.62f) else c.textMuted
    val isImage = m.kind == MessageKind.IMAGE && !m.deleted && !sticker
    Column(
        modifier
            .widthIn(max = 300.dp)
            .width(IntrinsicSize.Max) // children can then fill the widest line, so the time sits in the corner
            .clip(shape)
            .then(if (own != null) Modifier.background(own.brush) else if (onAccent) Modifier.background(blend(c.accent, c.accent2)) else Modifier.background(bg))
            .then(if (own?.dark == true || own == null && (!m.mine || m.deleted || minimal) && !sticker) Modifier.border(0.5.dp, c.stroke, shape) else Modifier)
            .padding(if (isImage) 3.dp else 0.dp),
    ) {
        if (m.replyToId != null && !m.deleted) {
            ReplyQuote(m, fg, sub, onClick = { cb.onJumpTo(m.replyToId!!) })
        }
        when {
            m.deleted -> Text(
                if (all.size > 1) "${all.size} photos deleted" else "message deleted",
                style = Fetch.type.small.copy(fontStyle = FontStyle.Italic),
                color = c.textMuted,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
            fx is Fx.Sticker -> SentSticker(m, fx, cb::load)
            fx is Fx.Round -> RoundBody(m, cb)
            fx is Fx.File -> FileBody(m, fx, fg, sub, cb)
            fx is Fx.Clip -> ClipBody(m, fx, fg, sub, playing, progress, cb)
            fx != null && fx.drawn -> EffectBody(m, fx, fg, sub)
            m.kind == MessageKind.VOICE -> VoiceBody(m, fg, sub, playing, progress, cb)
            m.kind == MessageKind.IMAGE -> if (all.size > 1) PackBody(all, cb) { cb.onLongPress(m) } else ImageBody(m, cb)
            m.kind == MessageKind.POLL -> PollBody(m, fg, sub) { cb.onVote(m, it) }
            m.kind == MessageKind.STICKER -> StickerBody(m)
            m.title != null -> Text(m.title!!, style = Fetch.type.title, color = fg, modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 9.dp))
            else -> {}
        }
        val text = if (fx != null && (fx.drawn || sticker || fx is Fx.File || fx is Fx.Clip)) null else if (m.kind == MessageKind.TEXT || (m.kind == MessageKind.IMAGE && m.body.isNotBlank())) m.body else null
        if (!m.deleted) {
            // An edit may have taken the address away, and a card must never lead anywhere the words don't.
            val card = (fx as? Fx.Link)?.takeIf { text != null && it.url in remember(text) { Links.open(text) } }
            TextWithMeta(text, card, m, fg, sub, { cb.onLongPress(m) }, Modifier.padding(start = 12.dp, end = 10.dp, top = if (text == null) 0.dp else 7.dp, bottom = 6.dp))
        }
    }
}

/**
 * Body text with the time and ticks tucked into the last line when there is room,
 * the way good messengers do it, instead of always taking a new line.
 */
@Composable
private fun ColumnScope.TextWithMeta(text: String?, card: Fx.Link?, m: Message, fg: Color, sub: Color, onLongPress: () -> Unit, modifier: Modifier) {
    val meta = @Composable { Meta(m, sub) }
    if (text == null) {
        Row(modifier.align(Alignment.End)) { meta() }
        return
    }
    val short = card == null && text.length < 28 && !text.contains('\n')
    if (short) {
        Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            RichText(text, Fetch.type.body, fg, Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.padding(bottom = 1.dp)) { meta() }
        }
    } else {
        Column(modifier.fillMaxWidth()) {
            RichText(text, Fetch.type.body, fg)
            if (card != null) LinkCard(card, fg, sub, Modifier.padding(top = 6.dp, bottom = 2.dp).width(278.dp), onLongPress)
            Row(Modifier.align(Alignment.End).padding(top = 1.dp)) { meta() }
        }
    }
}

@Composable
private fun Meta(m: Message, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (m.expiresAt != null) {
            Icon(FetchIcons.Timer, "Disappearing", tint = color, modifier = Modifier.size(10.dp))
            Spacer(Modifier.width(3.dp))
        }
        if (m.pinned) {
            Icon(FetchIcons.Pin, "Pinned", tint = color, modifier = Modifier.size(10.dp))
            Spacer(Modifier.width(3.dp))
        }
        if (m.editedAt != null) {
            Text("edited ", style = Fetch.type.meta, color = color)
        }
        Text(Time.clock(m.createdAt), style = Fetch.type.meta, color = color)
        if (m.mine) {
            Spacer(Modifier.width(3.dp))
            val (icon, label) = when (m.state) {
                DeliveryState.SENDING -> FetchIcons.Clock to "Sending"
                DeliveryState.SENT -> FetchIcons.Check to "Sent"
                DeliveryState.DELIVERED -> FetchIcons.CheckDouble to "Delivered"
                DeliveryState.READ -> FetchIcons.CheckDouble to "Read"
                DeliveryState.FAILED -> FetchIcons.Info to "Failed"
                DeliveryState.RECEIVED -> FetchIcons.Check to "Sent"
            }
            // Read is the only state drawn at full strength.
            Icon(icon, label, tint = if (m.state == DeliveryState.READ) color.copy(alpha = 1f) else color.copy(alpha = color.alpha * 0.8f), modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
private fun ReplyQuote(m: Message, fg: Color, sub: Color, onClick: () -> Unit) {
    Row(
        Modifier
            .padding(start = 8.dp, end = 8.dp, top = 8.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(fg.copy(alpha = 0.07f))
            .clickable(onClick = onClick)
            .height(IntrinsicSize.Min),
    ) {
        Box(Modifier.width(2.dp).fillMaxHeight().background(fg.copy(alpha = 0.6f)))
        Column(Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
            Text(m.replyAuthor ?: "", style = Fetch.type.label, color = fg, maxLines = 1)
            Text(m.replyPreview ?: "Message unavailable", style = Fetch.type.small, color = sub, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Reactions(m: Message, list: List<Reaction>, cb: BubbleCallbacks) {
    val c = Fetch.colors
    Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        list.forEach { r ->
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(c.surfaceHigh)
                    .border(0.5.dp, c.stroke, CircleShape)
                    .clickable { cb.onReaction(m, r.emoji) }
                    .padding(horizontal = 7.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReactionGlyph(r.emoji)
                if (r.senderIds.size > 1) {
                    Spacer(Modifier.width(3.dp))
                    Text("${r.senderIds.size}", style = Fetch.type.meta, color = c.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun VoiceBody(m: Message, fg: Color, sub: Color, playing: Boolean, progress: Float, cb: BubbleCallbacks) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    val wave = m.attachment?.waveform?.takeIf { it.isNotEmpty() } ?: List(40) { 8 }
    val duration = m.attachment?.durationMs ?: 0
    Row(Modifier.padding(start = 6.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(fg.copy(alpha = 0.1f)).clickable {
                if (loading) return@clickable
                scope.launch {
                    loading = true
                    cb.load(m)?.let { cb.onToggleVoice(m, it) }
                    loading = false
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (playing) FetchIcons.Pause else FetchIcons.Play, if (playing) "Pause" else "Play", tint = fg, modifier = Modifier.size(15.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Canvas(Modifier.width(150.dp).height(26.dp)) {
                val n = wave.size
                val gap = size.width / n
                val bar = gap * 0.55f
                wave.forEachIndexed { i, v ->
                    val h = (v / 100f).coerceIn(0.08f, 1f) * size.height
                    val played = playing && i.toFloat() / n <= progress
                    drawRoundRect(
                        if (played) fg else fg.copy(alpha = 0.35f),
                        Offset(i * gap, (size.height - h) / 2),
                        Size(bar, h),
                        CornerRadius(bar / 2),
                    )
                }
            }
            Text(
                clock(if (playing) (duration * progress).toLong() else duration),
                style = Fetch.type.meta,
                color = sub,
            )
        }
    }
}

/** A sound from somebody's board: a big button to press, and one to keep it. */
@Composable
private fun ClipBody(m: Message, fx: Fx.Clip, fg: Color, sub: Color, playing: Boolean, progress: Float, cb: BubbleCallbacks) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    fun press() {
        if (loading) return
        scope.launch { loading = true; cb.load(m)?.let { cb.onToggleVoice(m, it) }; loading = false }
    }
    Row(Modifier.width(232.dp).padding(start = 8.dp, end = 10.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(fg.copy(alpha = 0.1f)).clickable(onClick = ::press)
                .drawBehind { drawRect(fg.copy(alpha = 0.16f), size = Size(size.width * (if (playing) progress else 0f), size.height)) },
            contentAlignment = Alignment.Center,
        ) { Icon(if (playing) FetchIcons.Pause else FetchIcons.Volume, if (playing) "Stop" else "Play", tint = fg, modifier = Modifier.size(18.dp)) }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(fx.name, style = Fetch.type.bodyStrong, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("sound · ${soundLength(m.attachment?.durationMs ?: 0)}", style = Fetch.type.meta, color = sub)
        }
        if (!m.mine) Text("Save", style = Fetch.type.label, color = fg, modifier = Modifier.clip(CircleShape).background(fg.copy(alpha = 0.1f)).clickable { cb.onKeepSound(m) }.padding(horizontal = 11.dp, vertical = 6.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ImageBody(m: Message, cb: BubbleCallbacks) {
    val c = Fetch.colors
    var image by remember(m.id) { mutableStateOf<ImageBitmap?>(null) }
    var file by remember(m.id) { mutableStateOf<File?>(null) }
    var failed by remember(m.id) { mutableStateOf(false) }
    LaunchedEffect(m.id, m.attachment?.localPath) {
        failed = false
        val f = cb.load(m)
        if (f == null) { failed = true; return@LaunchedEffect }
        file = f
        image = withContext(Dispatchers.IO) { decodeSampled(f, 900) }
    }
    val w = m.attachment?.width ?: 4
    val h = m.attachment?.height ?: 3
    val ratio = (w.toFloat() / h).coerceIn(0.5f, 2f)
    Box(
        Modifier
            .width(240.dp)
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(15.dp))
            .background(c.surfaceHighest)
            .combinedClickable(onClick = { file?.let(cb::onOpenImage) }, onLongClick = { cb.onLongPress(m) }),
        contentAlignment = Alignment.Center,
    ) {
        val img = image
        when {
            img != null -> Image(img, "Photo", contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            failed -> Text(if (m.attachment?.remoteUrl != null) "waiting for someone who has it" else "Photo unavailable", style = Fetch.type.meta, color = c.textMuted)
            else -> Text("decrypting…", style = Fetch.type.meta, color = c.textMuted)
        }
    }
}

fun decodeSampled(file: File, maxSide: Int): ImageBitmap? = runCatching {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, o)
    var s = 1
    while (maxOf(o.outWidth, o.outHeight) / s > maxSide) s *= 2
    BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
}.getOrNull()

/** Centered system line: screenshots, timer changes, members joining. */
@Composable
fun SystemLine(m: Message) {
    val c = Fetch.colors
    val icon = when (m.system) {
        SystemEvent.SCREENSHOT -> FetchIcons.Camera
        SystemEvent.DISAPPEARING_CHANGED -> FetchIcons.Timer
        SystemEvent.KEY_CHANGED -> FetchIcons.Key
        SystemEvent.VERIFIED -> FetchIcons.Shield
        SystemEvent.MEMBER_ADDED, SystemEvent.MEMBER_REMOVED, SystemEvent.MEMBER_LEFT, SystemEvent.GROUP_CREATED -> FetchIcons.Users
        SystemEvent.CALL, SystemEvent.CALL_MISSED -> FetchIcons.Phone
        SystemEvent.BACKGROUND -> FetchIcons.Image
        SystemEvent.LEVEL_UP -> FetchIcons.Crown
        null -> FetchIcons.Info
    }
    val warn = m.system == SystemEvent.SCREENSHOT || m.system == SystemEvent.KEY_CHANGED || m.system == SystemEvent.CALL_MISSED
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
    Box(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .clip(shape)
                .background(c.bg.copy(alpha = 0.85f))
                .border(0.5.dp, if (warn) c.strokeStrong else c.hairline, shape)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = if (warn) c.text else c.textSecondary, modifier = Modifier.size(11.dp))
            Spacer(Modifier.width(6.dp))
            Text(m.body, style = Fetch.type.meta, color = if (warn) c.text else c.textSecondary, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(6.dp))
            Text(Time.clock(m.createdAt), style = Fetch.type.meta, color = c.textMuted)
        }
    }
}

/** Whether a message's effect replaces its words, rather than dressing them. */
private val Fx.drawn: Boolean get() = secret || this is Fx.Event || this is Fx.Game || this is Fx.Theme

@Composable
fun DaySeparator(ts: Long) {
    val c = Fetch.colors
    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(
            "// ${Time.day(ts)}",
            style = Fetch.type.meta,
            color = c.textSecondary,
            modifier = Modifier.clip(CircleShape).background(c.bg.copy(alpha = 0.85f)).padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

