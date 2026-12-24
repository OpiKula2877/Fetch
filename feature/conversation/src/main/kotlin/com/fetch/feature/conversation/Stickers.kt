package com.fetch.feature.conversation

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fetch.core.data.LibraryRepository
import com.fetch.core.database.StickerEntity
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.StickerArt
import com.fetch.core.designsystem.StickerPicture
import com.fetch.core.protocol.Fx
import kotlin.math.roundToInt

/** Size of a sticker that was only tapped, in dp. */
const val STICKER_SIZE = 140

/** A sticker under the finger, growing until it is let go. */
class Growing(val name: String, val image: ByteArray, val sheet: ByteArray?, val send: (Int) -> Unit) {
    var size by mutableFloatStateOf(Fx.MIN_STICKER.toFloat())
    var cancelled by mutableStateOf(false)
}

internal fun pictureSize(bytes: ByteArray): Pair<Int, Int> {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    return o.outWidth.coerceAtLeast(1) to o.outHeight.coerceAtLeast(1)
}

/** A server's picture, re-packed if it is too big to travel inside a message. */
internal fun portable(bytes: ByteArray): ByteArray? =
    if (bytes.size <= StickerArt.MAX_BYTES) bytes else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let(StickerArt::pack)

private enum class Shelf(val label: String) { SERVER("This server"), FAVOURITE("Favourites"), MINE("Mine"), OTHERS("Others"), SERVERS("Servers") }

/** The sticker drawer under the message field. A tap sends, a hold lets the sticker grow first. */
@Composable
fun StickerPanel(
    stickers: List<StickerEntity>,
    look: RoomLook?,
    /** False in rooms where we may not send pictures; the server's own ones still work. */
    canSend: Boolean,
    onSend: (StickerEntity, Int) -> Unit,
    onServerSticker: (String) -> Unit,
    onEmoji: (String) -> Unit,
    onKeepServer: (String, ByteArray) -> Unit,
    onSendServer: (String, ByteArray, Int) -> Unit,
    onFavourite: (StickerEntity) -> Unit,
    onDrop: (StickerEntity) -> Unit,
    onCreate: (android.net.Uri) -> Unit,
    onGrow: (Growing?) -> Unit,
) {
    val c = Fetch.colors
    val shelves = remember(look != null) { Shelf.entries.filter { it != Shelf.SERVER || look != null } }
    var shelf by remember { mutableStateOf(if (look != null && (look.stickers.isNotEmpty() || look.emoji.isNotEmpty())) Shelf.SERVER else if (stickers.any { it.favourite }) Shelf.FAVOURITE else Shelf.MINE) }
    var managing by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf<StickerEntity?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) onCreate(it) }
    val images = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    val shown = when (shelf) {
        Shelf.SERVER -> emptyList()
        Shelf.FAVOURITE -> stickers.filter { it.favourite }
        Shelf.MINE -> stickers.filter { it.source == LibraryRepository.MINE }
        Shelf.OTHERS -> stickers.filter { it.source == LibraryRepository.OTHERS }
        Shelf.SERVERS -> stickers.filter { it.source == LibraryRepository.SERVER }
    }
    Column(Modifier.fillMaxWidth().height(316.dp).background(c.bg).navigationBarsPadding().testTag("sticker_panel")) {
        Hairline()
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { shelves.forEach { s -> Pill(s.label, shelf == s, { shelf = s }) } }
            Spacer(Modifier.size(4.dp))
            IconBtn(if (managing) FetchIcons.Check else FetchIcons.Edit, if (managing) "Done" else "Sort stickers", { managing = !managing }, size = 36.dp, iconSize = 17.dp)
            IconBtn(FetchIcons.Plus, "Make a sticker", { picker.launch(images) }, size = 36.dp, iconSize = 19.dp)
        }
        if (shelf == Shelf.SERVER && look != null) {
            val all = look.stickers.toSortedMap().map { Triple(it.key, it.value, true) } + look.emoji.toSortedMap().map { Triple(it.key, it.value, false) }
            if (all.isEmpty()) Empty("This server has no emoji or stickers of its own yet.", null) {}
            LazyVerticalGrid(GridCells.Adaptive(72.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                items(all, key = { (if (it.third) "s:" else "e:") + it.first }) { (name, bytes, sticker) ->
                    Tile(
                        name, bytes, null, if (sticker) 58 else 38, managing, "Save to your stickers",
                        onTap = { if (managing) onKeepServer(name, bytes) else if (sticker) onServerSticker(name) else onEmoji(name) },
                        growing = if (canSend && !managing) ({ Growing(name, bytes, null) { onSendServer(name, bytes, it) } }) else null, onGrow = onGrow,
                    )
                }
            }
        } else if (shown.isEmpty()) {
            when (shelf) {
                Shelf.FAVOURITE -> Empty("${Device.TAP} the pencil and then a sticker to keep it here.", null) {}
                Shelf.MINE -> Empty("Turn any picture or GIF into a sticker.", "Make one") { picker.launch(images) }
                Shelf.OTHERS -> Empty("${Device.HOLD} a sticker somebody sent you and save it.", null) {}
                else -> Empty("On a server, ${Device.HOLD.lowercase()} a message with its sticker or :emoji: and save it. Then you can use it anywhere.", null) {}
            }
        } else {
            LazyVerticalGrid(GridCells.Adaptive(76.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                items(shown, key = { it.id }) { s ->
                    Tile(
                        s.name, s.data, s.sheet, 62, managing, "Options", onTap = { if (managing) options = s else if (canSend) onSend(s, STICKER_SIZE) },
                        growing = if (canSend && !managing) ({ Growing(s.name, s.data, s.sheet) { onSend(s, it) } }) else null, onGrow = onGrow,
                    )
                }
            }
        }
    }
    options?.let { s ->
        FetchSheet(onDismiss = { options = null }) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                StickerPicture(s.data, s.sheet, s.name, Modifier.size(64.dp))
                Column(Modifier.padding(start = 14.dp)) {
                    Text(s.name, style = Fetch.type.title, color = c.text)
                    s.origin?.let { Text("from $it", style = Fetch.type.meta, color = c.textMuted) }
                }
            }
            ListRow(if (s.favourite) "Remove from favourites" else "Add to favourites", icon = FetchIcons.Star, onClick = { onFavourite(s); options = null })
            ListRow("Delete from this ${Device.NAME}", icon = FetchIcons.Trash, destructive = true, onClick = { onDrop(s); options = null })
        }
    }
}

@Composable
private fun Empty(text: String, action: String?, onAction: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(text, style = Fetch.type.small, color = Fetch.colors.textMuted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(12.dp)); FetchButton(action, onAction, secondary = true) }
    }
}

@Composable
private fun Tile(name: String, image: ByteArray, sheet: ByteArray?, side: Int, managing: Boolean, manageLabel: String, onTap: () -> Unit, growing: (() -> Growing)?, onGrow: (Growing?) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val tap by rememberUpdatedState(onTap)
    val grow by rememberUpdatedState(growing)
    Box(
        Modifier.size(76.dp).clip(RoundedCornerShape(12.dp)).background(if (managing) Fetch.colors.surfaceHigh.copy(alpha = 0.6f) else androidx.compose.ui.graphics.Color.Transparent)
            .semantics { contentDescription = if (managing) "$name, $manageLabel" else name; onClick { tap(); true } }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val held = try {
                        withTimeout(230) { waitForUpOrCancellation()?.let { it.consume(); tap() } }
                        false
                    } catch (_: PointerEventTimeoutCancellationException) {
                        true
                    }
                    val g = if (held) grow?.invoke() else null
                    if (g == null) return@awaitEachGesture
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onGrow(g)
                    var alive = true
                    try {
                        while (true) {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            if (ch == null) { alive = false; break }
                            g.cancelled = ch.position.y - down.position.y > 70.dp.toPx()
                            ch.consume()
                            if (!ch.pressed) break
                        }
                        if (alive && !g.cancelled) g.send(g.size.roundToInt())
                    } finally {
                        onGrow(null)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) { StickerPicture(image, sheet, name, Modifier.size(side.dp)) }
}

/** Fills the screen while a sticker is held. */
@Composable
fun GrowingSticker(g: Growing) {
    val c = Fetch.colors
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(g) {
        val start = withFrameMillis { it }
        var step = 0
        while (g.size < Fx.MAX_STICKER) {
            val t = ((withFrameMillis { it } - start) / 2_400f).coerceAtMost(1f)
            g.size = Fx.MIN_STICKER + (Fx.MAX_STICKER - Fx.MIN_STICKER) * t * (2 - t)
            // A tick now and then, so the size can be felt.
            val now = (g.size / 36).toInt()
            if (now != step) { step = now; haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        }
    }
    Box(Modifier.fillMaxSize().background(c.bg.copy(alpha = 0.78f)).testTag("growing"), contentAlignment = Alignment.Center) {
        StickerPicture(g.image, g.sheet, g.name, Modifier.size(g.size.dp).alpha(if (g.cancelled) 0.25f else 1f))
        Column(Modifier.align(Alignment.TopCenter).padding(top = 120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${g.size.roundToInt()}", style = Fetch.type.display, color = if (g.cancelled) c.danger else c.text)
            Text(if (g.cancelled) "let go to cancel" else "let go to send · slide down to cancel", style = Fetch.type.meta, color = c.textSecondary)
        }
    }
}
