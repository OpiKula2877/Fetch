package com.fetch.feature.conversation

import com.fetch.core.designsystem.plated
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import com.fetch.core.designsystem.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fetch.core.data.ChatDress
import com.fetch.core.designsystem.BackdropTile
import com.fetch.core.designsystem.BubblePaint
import com.fetch.core.designsystem.ChatBackground
import com.fetch.core.designsystem.ColourField
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchColors
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.LocalFetchColors
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.Preset
import com.fetch.core.designsystem.SectionLabel
import com.fetch.core.designsystem.Slide
import com.fetch.core.designsystem.Tile
import com.fetch.core.designsystem.accented
import com.fetch.core.designsystem.blend
import com.fetch.core.designsystem.presetOf
import com.fetch.core.model.BubbleStyle
import com.fetch.core.protocol.ChatLook
import kotlinx.coroutines.launch

/** The bubbles of a chat that has colours of its own. Null is the usual kind. */
data class ChatPaint(val mine: BubblePaint? = null, val theirs: BubblePaint? = null)

internal val LocalChatPaint = compositionLocalOf { ChatPaint() }
/** The chat has a background of its own, shown as strong as it is: words that lie on it bare need something under them. */
internal val LocalOverPicture = compositionLocalOf { false }
/** The colours from before the chat's own. */
private val LocalUsual = staticCompositionLocalOf<FetchColors?> { null }

internal fun ChatLook.place() = Place(zoom, x, y)

private fun ChatDress.covers() = background != null && presetOf(background) != Preset.NONE

/** Everything inside wears the look of this chat. */
@Composable
internal fun ChatColours(dress: ChatDress, content: @Composable () -> Unit) {
    val usual = LocalUsual.current ?: Fetch.colors
    val look = dress.look
    val over = dress.covers()
    val colors = remember(usual, look, over) {
        val c = if (look.mine == 0L) usual else usual.accented(Color(look.mine), look.mine2.takeIf { it != 0L }?.let { Color(it) })
        if (over) c.copy(cover = 0.84f) else c
    }
    val paint = remember(look) { ChatPaint(BubblePaint.of(look.mine, look.mine2), BubblePaint.of(look.theirs)) }
    CompositionLocalProvider(LocalUsual provides usual, LocalFetchColors provides colors, LocalChatPaint provides paint, LocalOverPicture provides over, content = content)
}

/** A thin dark ground for a line that would otherwise lie on the picture or the scene itself. */
@Composable
internal fun Modifier.grounded(): Modifier =
    if (!LocalOverPicture.current && !plated()) this else clip(RoundedCornerShape(8.dp)).background(Fetch.colors.bg.copy(alpha = 0.85f)).padding(horizontal = 6.dp, vertical = 2.dp)

/**
 * How this chat looks: the background and how dark it is, and the colours of the messages. Nothing leaves before Save,
 * so trying things out doesn't show up at the other end.
 */
@Composable
internal fun LookSheet(
    own: ChatDress, ours: ChatDress?, usesOurs: Boolean, canShare: Boolean, isGroup: Boolean, style: BubbleStyle,
    /** What is behind chats that have no background of their own. */
    usual: String?,
    /** How wide the chat is for its height: a photo is cut to that, so the sample has the same shape. */
    frame: Float,
    onPhoto: suspend (Uri) -> String?,
    onSave: (everyone: Boolean, ChatDress) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    // Together is what most people come for, unless they once chose to go their own way here.
    var everyone by remember { mutableStateOf(canShare && (usesOurs || own == ChatDress())) }
    var forMe by remember { mutableStateOf(own) }
    var forAll by remember { mutableStateOf(ours ?: ChatDress()) }
    val now = if (everyone) forAll else forMe
    fun set(d: ChatDress) { if (everyone) forAll = d else forMe = d }
    fun look(f: (ChatLook) -> ChatLook) = set(now.copy(look = f(now.look)))
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) scope.launch { onPhoto(uri)?.let { set(now.copy(background = it, look = now.look.copy(zoom = 100, x = 500, y = 500))) } } }
    // On the way only the sample changes. A field tells its colour once, when it is let go.
    var trying by remember { mutableStateOf<ChatLook?>(null) }
    val isPhoto = now.background?.let { !it.startsWith("preset:") } == true
    val all = if (isGroup) "Everybody here" else "Both of you"

    FetchSheet(onDismiss = onDismiss) {
        Text("Appearance", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (canShare) Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(all, everyone, { everyone = true })
            Pill("Just me", !everyone, { everyone = false })
        }
        ChatColours(now.copy(look = trying ?: now.look)) { LookSample(now.background ?: usual, now.background != null, trying ?: now.look, style, frame, onPlace = if (!isPhoto) null else { p, over -> val l = now.look.copy(zoom = p.zoom, x = p.x, y = p.y); if (over) { trying = null; look { l } } else trying = l }) }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).testTag("look_choices")) {
            SectionLabel("background", Modifier.padding(top = 6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val photo = now.background?.takeIf { !it.startsWith("preset:") }
                Tile("Photo", photo != null, { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    if (photo != null) ChatBackground(photo, dim = 0)
                    else Icon(FetchIcons.Image, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
                }
                // Null means "whatever is usual here": the server's background or the one from Appearance.
                (listOf<Preset?>(null) + Preset.entries).forEach { p ->
                    val value = p?.let { "preset:${it.key}" }
                    BackdropTile(p, now.background == value, { set(now.copy(background = value)) })
                }
            }
            if (now.covers()) Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Slide("Darker", now.look.dim / ChatLook.MAX_DIM.toFloat(), Brush.horizontalGradient(listOf(c.strokeStrong, Color.Black)), c.text) { v ->
                        val dim = (v * ChatLook.MAX_DIM / 5 + 0.5f).toInt() * 5
                        if (dim != now.look.dim) look { it.copy(dim = dim) }
                    }
                }
                Text("${now.look.dim} %", style = Fetch.type.meta, color = c.textSecondary, textAlign = TextAlign.End, modifier = Modifier.width(40.dp))
            }
            if (isPhoto) {
                Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    val zoom = (trying ?: now.look).zoom
                    Box(Modifier.weight(1f)) {
                        Slide("Size", zoom / ChatLook.MAX_ZOOM.toFloat(), Brush.horizontalGradient(listOf(c.strokeStrong, c.strokeStrong)), c.text, says = "Size of the photo", onDone = { trying?.let { l -> trying = null; look { l } } }) { v ->
                            // Where it just fills the chat is easy to hit.
                            val z = (v * ChatLook.MAX_ZOOM).toInt().let { if (it in 90..110) 100 else it }
                            if (z != (trying ?: now.look).zoom) trying = (trying ?: now.look).copy(zoom = z)
                        }
                    }
                    Text(if (zoom == 0) "whole" else if (zoom == 100) "fills" else "$zoom %", style = Fetch.type.meta, color = c.textSecondary, textAlign = TextAlign.End, modifier = Modifier.width(40.dp))
                }
                Text("Drag the photo in the sample to move it.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            }
            SectionLabel("messages", Modifier.padding(top = 8.dp))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                fun drop(f: (ChatLook) -> ChatLook) { trying = null; look(f) }
                ColourField("Sent", now.look.mine, { v -> drop { it.copy(mine = v, mine2 = if (v == 0L) 0 else it.mine2) } }, none = true, exact = true, onDrag = { trying = now.look.copy(mine = it) })
                if (now.look.mine != 0L) ColourField("Fades into", now.look.mine2, { v -> drop { it.copy(mine2 = v) } }, none = true, exact = true, onDrag = { trying = now.look.copy(mine2 = it) })
                ColourField("Received", now.look.theirs, { v -> drop { it.copy(theirs = v) } }, none = true, exact = true, onDrag = { trying = now.look.copy(theirs = it) })
            }
            if (everyone) Text(
                "Each of you sees your own messages in the first colour. Whoever picked a look just for themselves keeps it.",
                style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FetchButton("Reset", { trying = null; set(ChatDress()) }, Modifier.weight(1f), secondary = true, enabled = now != ChatDress())
            FetchButton(if (!canShare) "Save" else if (!everyone) "Save for me" else if (isGroup) "Save for everybody" else "Save for both", { onSave(everyone, now) }, Modifier.weight(1.6f))
        }
    }
}

/** The chat in small, in the shape it has on this screen, so that a photo is cut the same way. [onPlace] moves the photo; its last call says so. */
@Composable
private fun LookSample(background: String?, own: Boolean, look: ChatLook, style: BubbleStyle, frame: Float, onPlace: ((Place, over: Boolean) -> Unit)?) {
    val c = Fetch.colors
    val paint = LocalChatPaint.current
    val minimal = style == BubbleStyle.MINIMAL
    val shape = RoundedCornerShape(when (style) { BubbleStyle.ROUNDED -> 11.dp; BubbleStyle.SHARP -> 3.dp; BubbleStyle.MINIMAL -> 7.dp })
    val path = background?.takeIf { it.startsWith("image:") }?.removePrefix("image:")?.substringBefore("?v=")
    val photo by produceState<IntSize?>(null, path) { value = path?.let { withContext(Dispatchers.IO) { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(it, o); if (o.outWidth > 0 && o.outHeight > 0) IntSize(o.outWidth, o.outHeight) else null } } }
    val now by rememberUpdatedState(look.place())
    val place by rememberUpdatedState(onPlace)
    Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.heightIn(max = 250.dp).aspectRatio(frame.coerceIn(0.4f, 2.4f), matchHeightConstraintsFirst = frame < 1.2f).clip(RoundedCornerShape(12.dp)).border(0.5.dp, c.strokeStrong, RoundedCornerShape(12.dp)).testTag("look_sample")
                .then(if (onPlace == null) Modifier else Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(); down.consume()
                        var p = now
                        // Kept as they are: rounded at every step, slow fingers would get nowhere.
                        var x = p.x.toFloat(); var y = p.y.toFloat(); var zoom = p.zoom.toFloat()
                        do {
                            val e = awaitPointerEvent()
                            val (pw, ph) = photo ?: continue
                            val pan = e.calculatePan()
                            zoom = (zoom * e.calculateZoom()).coerceIn(if (e.calculateZoom() == 1f) 0f else 1f, ChatLook.MAX_ZOOM.toFloat())
                            val s = Place(zoom.roundToInt()).size(pw, ph, size.width.toFloat(), size.height.toFloat())
                            val freeX = size.width - s.width; val freeY = size.height - s.height
                            if (abs(freeX) > 1) x = (x + pan.x / freeX * 1000).coerceIn(0f, 1000f)
                            if (abs(freeY) > 1) y = (y + pan.y / freeY * 1000).coerceIn(0f, 1000f)
                            p = Place(zoom.roundToInt(), x.roundToInt(), y.roundToInt())
                            place?.invoke(p, false)
                            e.changes.forEach { it.consume() }
                        } while (e.changes.any { it.pressed })
                        place?.invoke(p, true)
                    }
                }.semantics { contentDescription = "The chat in small: drag to move the photo" }),
        ) {
            ChatBackground(background, dim = if (own) look.dim else null, place = if (own) look.place() else Place())
            // The bars above and below lie on the picture there too.
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().fillMaxHeight(0.1f).background(c.bg.copy(alpha = c.cover)))
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.09f).background(c.bg.copy(alpha = c.cover)))
            Column(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
                val got = Modifier.widthIn(max = 150.dp).clip(shape)
                fun Modifier.edge(p: BubblePaint?) = if (p?.dark == true) border(0.5.dp, c.stroke, shape) else this
                Text(
                    "Did you change something?", style = Fetch.type.meta, color = paint.theirs?.text ?: c.text,
                    modifier = (paint.theirs?.let { got.background(it.brush).edge(it) } ?: got.background(c.surfaceHigh).border(0.5.dp, c.stroke, shape)).padding(horizontal = 8.dp, vertical = 4.dp),
                )
                val sent = Modifier.align(Alignment.End).widthIn(max = 150.dp).clip(shape)
                Text(
                    "Do you like it?", style = Fetch.type.meta, color = paint.mine?.text ?: if (minimal) c.text else c.onAccent,
                    modifier = (paint.mine?.let { sent.background(it.brush).edge(it) } ?: if (minimal) sent.background(c.surfaceHighest) else sent.background(blend(c.accent, c.accent2))).padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}
