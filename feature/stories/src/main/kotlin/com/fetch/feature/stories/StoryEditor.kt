package com.fetch.feature.stories

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.NoticeDialog
import com.fetch.core.designsystem.WholeScreen
import kotlin.math.pow

enum class Tool(val label: String, val icon: ImageVector) {
    FILTERS("Filters", FetchIcons.Wand), TEXT("Text", FetchIcons.Edit), STICKERS("Stickers", FetchIcons.Sticker), SOUND("Sound", FetchIcons.Music),
}

/** Turns a photo into a story, from the first look at it to the moment friends have it. */
@Composable
internal fun StoryEditor(m: Making, vm: StoriesViewModel) {
    val c = Fetch.colors
    var leaving by remember { mutableStateOf(false) }
    // Out here, where it still hears the answer when the app got locked in the meantime.
    val song = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) vm.song(m, it) }
    val back = { if (m.finishing) { if (!m.busy) m.finishing = false } else if (m.bench?.canUndo == true) leaving = true else vm.leave() }
    WholeScreen(back) {
        val a = m.art; val b = m.bench
        Box(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().imePadding().testTag("story_editor")) {
            if (a == null || b == null) CircularProgressIndicator(Modifier.align(Alignment.Center).size(22.dp), color = c.textMuted, strokeWidth = 1.5.dp)
            else {
                val tune = rememberTune()
                if (m.finishing) StoryDetails(m, b.draft, a, vm) { m.finishing = false }
                else Editing(m, b, a, vm, tune, { song.launch(arrayOf("audio/*", "video/*", "application/ogg")) }, onClose = back) { tune.stop(); b.chosen = null; m.problem = null; m.finishing = true }
            }
        }
        if (leaving) ConfirmDialog("Throw this story away?", "What you made of the photo is lost.", "Throw away", destructive = true, onConfirm = { leaving = false; vm.leave() }, onDismiss = { leaving = false })
    }
}

@Composable
internal fun rememberTune(): Tune {
    val context = LocalContext.current
    val tune = remember { Tune(context) }
    DisposableEffect(Unit) { onDispose { tune.stop() } }
    return tune
}

@Composable
private fun Editing(m: Making, bench: Workbench, art: Art, vm: StoriesViewModel, tune: Tune, onSong: () -> Unit, onClose: () -> Unit, onNext: () -> Unit) {
    val c = Fetch.colors
    var tool by remember { mutableStateOf<Tool?>(null) }
    val thing = bench.chosenThing
    // What is chosen says which tools make sense.
    LaunchedEffect(thing?.id) { if (thing is Words) tool = Tool.TEXT else if (thing != null) tool = Tool.STICKERS else if (tool == Tool.TEXT) tool = null }

    @Composable
    fun Tools(modifier: Modifier) = Row(modifier, horizontalArrangement = Arrangement.SpaceEvenly) {
        Tool.entries.forEach { t ->
            val on = tool == t
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(role = Role.Tab) {
                    when {
                        t == Tool.TEXT -> { if (thing !is Words) bench.add { Words(it, Place(y = TALL * 0.42f), "") }; tool = t }
                        on -> { tool = null; bench.chosen = null }
                        else -> { if (thing is Words || t != Tool.STICKERS) bench.chosen = null; tool = t }
                    }
                }.padding(vertical = 9.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(t.icon, null, tint = if (on) c.text else c.textSecondary, modifier = Modifier.size(19.dp))
                Text(t.label, style = Fetch.type.meta, color = if (on) c.text else c.textMuted)
            }
        }
    }

    @Composable
    fun Settings() = when (tool) {
        Tool.FILTERS -> FilterPanel(bench, art)
        Tool.TEXT -> (thing as? Words)?.let { TextPanel(bench, it) { bench.chosen = null; tool = null } } ?: Unit
        Tool.STICKERS -> if (thing != null && thing !is Words) ThingPanel(bench, thing) else StickersPanel(bench, vm)
        Tool.SOUND -> SoundPanel(m, bench, vm, tune, onSong)
        null -> Unit
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > 760.dp
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(FetchIcons.Close, "Close the editor", onClose, tint = c.text)
                IconBtn(FetchIcons.Undo, "Undo", bench::undo, tint = c.text, enabled = bench.canUndo)
                Spacer(Modifier.weight(1f))
                bench.draft.song?.let { s ->
                    Row(Modifier.clip(CircleShape).background(c.surfaceHigh).clickable { bench.chosen = null; tool = Tool.SOUND }.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(FetchIcons.Music, null, tint = c.textSecondary, modifier = Modifier.size(11.dp))
                        Text(s.name, style = Fetch.type.label, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp).widthIn(max = 130.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                }
                FetchButton("Next", onNext)
                Spacer(Modifier.width(4.dp))
            }
            if (wide) Row(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.weight(1f).fillMaxHeight().padding(bottom = 16.dp), contentAlignment = Alignment.Center) { StoryCanvas(bench, art) { tool = Tool.TEXT } }
                Column(Modifier.width(384.dp).fillMaxHeight().padding(end = 12.dp, bottom = 16.dp).clip(RoundedCornerShape(18.dp)).background(c.surface)) {
                    Tools(Modifier.fillMaxWidth().padding(6.dp))
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) { if (tool == null) Hint() else CompositionLocalProvider(LocalBeside provides true) { Settings() } }
                }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { StoryCanvas(bench, art) { tool = Tool.TEXT } }
                if (tool != null) Column(Modifier.fillMaxWidth().heightIn(max = 290.dp).verticalScroll(rememberScrollState()).padding(top = 10.dp)) { Settings() }
                Tools(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
    }
    m.problem?.let { NoticeDialog("That didn't work", it) { m.problem = null } }
}

@Composable
private fun Hint() = Text(
    "Drag the photo to move it. The wheel makes it larger, with Shift it turns. The same goes for everything you put on it.",
    style = Fetch.type.small, color = Fetch.colors.textMuted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
)

/** The story itself, to take hold of. */
@Composable
private fun StoryCanvas(bench: Workbench, art: Art, onText: () -> Unit) {
    val c = Fetch.colors
    var lines by remember { mutableStateOf(false to false) }
    Box(
        Modifier.aspectRatio(WIDE / TALL).clip(RoundedCornerShape(16.dp)).background(c.surface).testTag("story_canvas").semantics { contentDescription = "Your story" }
            .pointerInput(bench) {
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    val k = WIDE / size.width
                    val hit = bench.draft.things.lastOrNull { art.holds(it, first.position * k) }
                    var target = hit?.id
                    var raw: Place? = null
                    val step = bench.gesture()
                    try {
                        while (true) {
                            val e = awaitPointerEvent()
                            val down = e.changes.filter { it.pressed }
                            if (raw == null) {
                                val far = e.changes.firstOrNull { it.id == first.id }?.let { (it.position - first.position).getDistance() > viewConfiguration.touchSlop } ?: false
                                if (far || down.size > 1) {
                                    // Two fingers hardly fit on something small: they mean what is chosen, wherever they are.
                                    if (down.size > 1) target = bench.chosen ?: target
                                    bench.chosen = target
                                    raw = bench.draft.placeOf(target)
                                }
                            }
                            raw?.let { r ->
                                val pan = e.calculatePan() * k
                                val now = r.moved(pan.x, pan.y, e.calculateZoom(), e.calculateRotation())
                                raw = now
                                val snapped = now.snapped()
                                lines = (snapped.x == WIDE / 2) to (snapped.y == TALL / 2)
                                bench.place(target, step) { snapped }
                                e.changes.forEach { it.consume() }
                            }
                            if (down.isEmpty()) break
                        }
                    } finally { lines = false to false }
                    if (raw == null) { val was = bench.chosen; bench.chosen = hit?.id; if (hit is Words && was == hit.id) onText() }
                }
            }
            .pointerInput(bench) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type != PointerEventType.Scroll) continue
                        val by = e.changes.first().scrollDelta.let { if (it.y != 0f) it.y else it.x }
                        if (e.keyboardModifiers.isShiftPressed) bench.place(bench.chosen, "wheel turn") { it.moved(0f, 0f, 1f, by * 3f) }
                        else bench.place(bench.chosen, "wheel") { it.moved(0f, 0f, 1.08f.pow(-by)) }
                        e.changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) { story(bench.draft, art) }
        // Only help: none of this is in the finished picture.
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / WIDE
            if (lines.first) drawLine(Color.White.copy(alpha = 0.7f), Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1.dp.toPx())
            if (lines.second) drawLine(Color.White.copy(alpha = 0.7f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
            bench.chosenThing?.let { t ->
                val s = art.size(t) * (t.place.size * k); val edge = 5.dp.toPx()
                withTransform({ translate(t.place.x * k, t.place.y * k); rotate(t.place.turn, Offset.Zero) }) {
                    val box = Size(s.width + 2 * edge, s.height + 2 * edge); val at = Offset(-box.width / 2, -box.height / 2)
                    drawRoundRect(Color.Black.copy(alpha = 0.4f), at, box, CornerRadius(8.dp.toPx()), style = Stroke(2.dp.toPx()))
                    drawRoundRect(Color.White, at, box, CornerRadius(8.dp.toPx()), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
                }
            }
        }
    }
}
