package com.fetch.feature.conversation

import com.fetch.core.designsystem.plated
import android.net.Uri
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
import androidx.compose.foundation.layout.height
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
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) scope.launch { onPhoto(uri)?.let { set(now.copy(background = it)) } } }
    // On the way only the sample changes. A field tells its colour once, when it is let go.
    var trying by remember { mutableStateOf<ChatLook?>(null) }
    val all = if (isGroup) "Everybody here" else "Both of you"

    FetchSheet(onDismiss = onDismiss) {
        Text("Appearance", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (canShare) Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(all, everyone, { everyone = true })
            Pill("Just me", !everyone, { everyone = false })
        }
        ChatColours(now.copy(look = trying ?: now.look)) { LookSample(now.background ?: usual, now.background != null, trying ?: now.look, style) }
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

/** Two messages on the background, as they would stand in the chat. */
@Composable
private fun LookSample(background: String?, own: Boolean, look: ChatLook, style: BubbleStyle) {
    val c = Fetch.colors
    val paint = LocalChatPaint.current
    val minimal = style == BubbleStyle.MINIMAL
    val shape = RoundedCornerShape(when (style) { BubbleStyle.ROUNDED -> 18.dp; BubbleStyle.SHARP -> 4.dp; BubbleStyle.MINIMAL -> 10.dp })
    Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(132.dp).clip(RoundedCornerShape(12.dp)).border(0.5.dp, c.stroke, RoundedCornerShape(12.dp)).testTag("look_sample")) {
        ChatBackground(background, dim = if (own) look.dim else null)
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
            val got = Modifier.clip(shape)
            Text(
                "Did you change something?", style = Fetch.type.body, color = paint.theirs?.text ?: c.text,
                modifier = (paint.theirs?.let { got.background(it.brush) } ?: got.background(c.surfaceHigh).border(0.5.dp, c.stroke, shape)).padding(horizontal = 12.dp, vertical = 7.dp),
            )
            val sent = Modifier.align(Alignment.End).clip(shape)
            Text(
                "Maybe. Do you like it?", style = Fetch.type.body, color = paint.mine?.text ?: if (minimal) c.text else c.onAccent,
                modifier = (paint.mine?.let { sent.background(it.brush) } ?: if (minimal) sent.background(c.surfaceHighest) else sent.background(blend(c.accent, c.accent2))).padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
}
