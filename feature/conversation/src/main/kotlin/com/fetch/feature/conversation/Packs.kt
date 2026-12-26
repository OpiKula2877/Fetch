package com.fetch.feature.conversation

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.WholeScreen
import com.fetch.core.designsystem.rightClick
import com.fetch.core.model.DeliveryState
import com.fetch.core.model.Message
import com.fetch.core.model.MessageKind
import com.fetch.core.model.Reaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One place in the chat: a message, or several photos that were sent at once, the first one first. */
class Piece(val all: List<Message>) {
    /** What the bubble shows. Where there are several, it stands in for all of them under the id of the first. */
    val m: Message = if (all.size == 1) all[0] else all[0].let { first ->
        first.copy(
            body = all.map { it.body }.filter { it.isNotBlank() }.joinToString("\n"),
            state = all.map { it.state }.minBy { WORST.indexOf(it) },
            reactions = all.flatMap { it.reactions }.groupBy { it.emoji }.map { (e, r) -> Reaction(e, r.flatMap { it.senderIds }.distinct()) },
            threadCount = all.sumOf { it.threadCount },
            pinned = all.any { it.pinned },
        )
    }

    operator fun contains(id: String) = all.any { it.id == id }

    private companion object {
        val WORST = listOf(DeliveryState.FAILED, DeliveryState.SENDING, DeliveryState.SENT, DeliveryState.DELIVERED, DeliveryState.READ, DeliveryState.RECEIVED)
    }
}

/**
 * The messages of a chat, newest first, with photos that belong together in one place: where the first of them is, even
 * if somebody wrote in between. Photos that were deleted together say so once.
 */
internal fun pieces(list: List<Message>): List<Piece> {
    fun name(m: Message) = m.attachment?.pack?.takeIf { m.kind == MessageKind.IMAGE && !m.deleted && m.effect == null }?.let { Triple(m.senderId, it, m.forwarded) }
    val packs = list.filter { name(it) != null }.groupBy(::name)
    val out = ArrayList<Piece>(list.size)
    fun gone(m: Message) = m.deleted && m.kind == MessageKind.IMAGE && m.threadCount == 0
    for (m in list) {
        val pack = name(m)?.let { packs[it] }
        val last = out.lastOrNull()
        when {
            pack != null -> if (pack.last().id == m.id) out += Piece(pack.asReversed())
            last != null && gone(m) && gone(last.m) && last.m.senderId == m.senderId && last.all[0].createdAt - m.createdAt < 60_000 -> out[out.lastIndex] = Piece(listOf(m) + last.all)
            else -> out += Piece(listOf(m))
        }
    }
    return out
}

/** Two side by side, three with the last one below, and of more the first four. */
@Composable
internal fun PackBody(all: List<Message>, cb: BubbleCallbacks, onLongPress: () -> Unit) {
    val shown = all.take(4)
    val more = all.size - shown.size
    // Those behind the number come along too, before their senders are gone.
    LaunchedEffect(all.map { it.id }) { all.drop(4).forEach { cb.load(it) } }
    Column(Modifier.width(PACK).clip(RoundedCornerShape(15.dp)).semantics { contentDescription = "${all.size} photos" }, verticalArrangement = Arrangement.spacedBy(GAP)) {
        shown.chunked(2).forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth().height(if (shown.size == 2) 186.dp else if (row.size == 1) 164.dp else 139.5.dp), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                row.forEachIndexed { i, m ->
                    val at = r * 2 + i
                    val cover = more > 0 && at == 3
                    Box(Modifier.weight(1f)) {
                        PhotoTile(m, cb::load, Modifier.fillMaxSize(), if (cover) "All ${all.size} photos" else "Photo", { cb.onOpenPack(m, if (cover) null else at) }, onLongPress)
                        if (cover) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) { Text("+$more", style = Fetch.type.title, color = Color.White) }
                    }
                }
            }
        }
    }
}

private val PACK = 282.dp
private val GAP = 3.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhotoTile(m: Message, load: suspend (Message) -> File?, modifier: Modifier, label: String, onOpen: () -> Unit, onLongPress: () -> Unit) {
    val c = Fetch.colors
    var image by remember(m.id) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(m.id) { mutableStateOf(false) }
    LaunchedEffect(m.id, m.attachment?.localPath) {
        failed = false
        val f = load(m)
        if (f == null) failed = true else image = withContext(Dispatchers.IO) { decodeSampled(f, 700) }
    }
    Box(
        modifier.background(c.surfaceHighest).combinedClickable(onClick = onOpen, onLongClick = onLongPress).rightClick(onLongPress).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        val img = image
        if (img != null) Image(img, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        else Text(if (!failed) "decrypting…" else if (m.attachment?.remoteUrl != null) "not here yet" else "unavailable", style = Fetch.type.meta, color = c.textMuted)
    }
}

/** Every photo of a pack next to the others. */
@Composable
internal fun PackScreen(all: List<Message>, load: suspend (Message) -> File?, keepAll: suspend () -> String?, onOpen: (Int) -> Unit, onLongPress: (Message) -> Unit, onDismiss: () -> Unit) {
    var said by remember { mutableStateOf<String?>(null) }
    WholeScreen(onDismiss) {
        Box(Modifier.fillMaxSize().background(Fetch.colors.bg).testTag("pack")) {
            Column(Modifier.fillMaxSize()) {
                FetchTopBar(if (all.size == 1) "1 photo" else "${all.size} photos", subtitle = all.firstOrNull()?.let { if (it.mine) "from you" else "from ${it.senderName}" }, onBack = onDismiss, actions = { KeepBtn(keepAll, { said = it }) })
                LazyVerticalGrid(
                    GridCells.Adaptive(if (Device.PC) 170.dp else 112.dp), Modifier.fillMaxSize().navigationBarsPadding(),
                    contentPadding = PaddingValues(GAP), horizontalArrangement = Arrangement.spacedBy(GAP), verticalArrangement = Arrangement.spacedBy(GAP),
                ) {
                    itemsIndexed(all, key = { _, m -> m.id }) { i, m -> PhotoTile(m, load, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(6.dp)), "Photo ${i + 1} of ${all.size}", { onOpen(i) }, { onLongPress(m) }) }
                }
            }
            Said(said, { said = null }, Modifier.align(Alignment.BottomCenter))
        }
    }
}

/** A photo on the whole screen and those that can be reached from it. */
internal class Leaf(val key: String, val name: String? = null, val load: suspend () -> File?)

@Composable
internal fun ImageViewer(leaves: List<Leaf>, start: Int, keep: suspend (File, String?) -> String?, onDismiss: () -> Unit) {
    var said by remember { mutableStateOf<String?>(null) }
    val pager = rememberPagerState(start.coerceIn(0, leaves.lastIndex)) { leaves.size }
    val scope = rememberCoroutineScope()
    var big by remember { mutableStateOf(false) }
    fun move(by: Int) { val to = pager.targetPage + by; if (to in leaves.indices) { big = false; scope.launch { pager.animateScrollToPage(to) } } }
    WholeScreen(onDismiss) {
        val keys = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { keys.requestFocus() } }
        Box(
            Modifier.fillMaxSize().background(Color.Black).testTag("image_viewer").focusRequester(keys).onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) { Key.DirectionRight -> move(1); Key.DirectionLeft -> move(-1); else -> return@onPreviewKeyEvent false }
                true
            }.focusable(),
        ) {
            // One that was made bigger is moved about itself.
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !big && leaves.size > 1, key = { leaves.getOrNull(it)?.key ?: it }) { n ->
                leaves.getOrNull(n)?.let { Whole(it, n == pager.settledPage) { b -> big = b } }
            }
            // On its own dark ground: the picture behind it may be white.
            val ground = Modifier.background(Color.Black.copy(alpha = 0.55f), CircleShape)
            IconBtn(FetchIcons.Close, "Close", onDismiss, tint = Color.White, size = 44.dp, modifier = Modifier.statusBarsPadding().padding(10.dp).then(ground))
            if (leaves.size > 1) {
                Text(
                    "${pager.currentPage + 1} / ${leaves.size}", style = Fetch.type.meta, color = Color.White,
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 20.dp).then(ground).padding(horizontal = 12.dp, vertical = 5.dp),
                )
                if (Device.PC) {
                    if (pager.targetPage > 0) IconBtn(FetchIcons.ChevronRight, "Previous photo", { move(-1) }, Modifier.align(Alignment.CenterStart).padding(12.dp).then(ground).rotate(180f), tint = Color.White, size = 44.dp)
                    if (pager.targetPage < leaves.lastIndex) IconBtn(FetchIcons.ChevronRight, "Next photo", { move(1) }, Modifier.align(Alignment.CenterEnd).padding(12.dp).then(ground), tint = Color.White, size = 44.dp)
                }
            }
            leaves.getOrNull(pager.currentPage)?.let { leaf ->
                androidx.compose.runtime.key(leaf.key) {
                    KeepBtn({ keep(leaf.load() ?: error("it isn't here yet"), leaf.name) }, { said = it }, Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(10.dp).then(ground), size = 44.dp)
                }
            }
            Said(said, { said = null }, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun Whole(leaf: Leaf, here: Boolean, onBig: (Boolean) -> Unit) {
    var image by remember(leaf.key) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(leaf.key) { mutableStateOf(false) }
    LaunchedEffect(leaf.key) {
        val f = leaf.load()
        image = f?.let { withContext(Dispatchers.IO) { decodeSampled(it, 2400) } }
        failed = image == null
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(here) { if (!here) { scale = 1f; offset = Offset.Zero } }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        image?.let {
            Image(
                it, "Photo", contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val e = awaitPointerEvent()
                                // A single finger on a photo of its usual size turns the page.
                                if (scale > 1f || e.changes.count { it.pressed } > 1) {
                                    scale = (scale * e.calculateZoom()).coerceIn(1f, 5f)
                                    offset = if (scale == 1f) Offset.Zero else offset + e.calculatePan()
                                    onBig(scale > 1f)
                                    e.changes.forEach { ch -> if (ch.positionChanged()) ch.consume() }
                                }
                            } while (e.changes.any { it.pressed })
                        }
                    }
                    .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
            )
        }
        if (failed) Text("This photo isn't here yet", style = Fetch.type.small, color = Color.White.copy(alpha = 0.6f))
    }
}
