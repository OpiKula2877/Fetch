package com.fetch.feature.stories

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import kotlin.math.pow

/** What a finger holds right now, and whether it is over the bin. */
private data class Held(val id: Int?, val bin: Boolean = false, val alone: Boolean = true)

private val BIN = 52.dp
private val BIN_EDGE = 20.dp

/** The story itself, to take hold of, to draw on and to take a colour from. */
@Composable
internal fun StoryCanvas(bench: Workbench, art: Art, hearing: Hearing, onHeld: (Boolean) -> Unit) {
    val c = Fetch.colors
    val touch = LocalHapticFeedback.current
    var lines by remember { mutableStateOf(false to false) }
    var held by remember { mutableStateOf<Held?>(null) }
    LaunchedEffect(held != null) { onHeld(held != null) }
    LaunchedEffect(held?.bin, lines) { if (held?.bin == true || lines.first || lines.second) touch.performHapticFeedback(HapticFeedbackType.TextHandleMove) }

    Box(Modifier.fillMaxSize().testTag("story_canvas").semantics { contentDescription = "Your story"; onClick("Write on it") { bench.write(); true } }) {
        hearing.film?.let { f -> art.spot(bench.shown).let { s -> Lying(f.file, f.state, s.x, s.y, s.wide, s.tall, s.turn, bench.shown.tint.takeIf { it !== Tint.NONE }?.m, base = bench.draft.photo.size) } }
        // A hole in it must not go through everything that is below.
        Canvas(Modifier.fillMaxSize().then(if (hearing.film == null) Modifier else Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen })) {
            val h = held
            // Over the bin it gets small, as if it already fell.
            val d = bench.shown.let { d -> if (h?.bin == true) d.placeOf(h.id).let { d.put(h.id, it.copy(size = it.size * 0.4f)) } else d }
            story(d, art, hearing.ms, hearing.part, hole = hearing.film?.state?.shown == true)
        }
        when {
            bench.picking != null -> Picking(bench, art)
            bench.tool == Tool.DRAW -> Box(Modifier.fillMaxSize().testTag("draw_layer").pointerInput(bench) {
                awaitEachGesture {
                    val down = awaitFirstDown(); down.consume()
                    val k = WIDE / size.width
                    bench.begin(down.position.x * k, down.position.y * k)
                    var moved = false
                    try {
                        while (true) {
                            val rest = if (moved) Long.MAX_VALUE else viewConfiguration.longPressTimeoutMillis
                            val e = withTimeoutOrNull(rest) { awaitPointerEvent() }
                            // Held still, the colour runs over everything.
                            if (e == null) { touch.performHapticFeedback(HapticFeedbackType.LongPress); bench.flood(); moved = true; continue }
                            val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                            ch.consume()
                            if (!ch.pressed) break
                            if (!moved && (ch.position - down.position).getDistance() < viewConfiguration.touchSlop / 2) continue
                            moved = true
                            ch.historical.forEach { bench.draw(it.position.x * k, it.position.y * k) }
                            bench.draw(ch.position.x * k, ch.position.y * k)
                        }
                    } finally { bench.lift() }
                }
            })
            else -> Box(Modifier.fillMaxSize().pointerInput(bench) {
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    val k = WIDE / size.width
                    fun at(p: Offset) = bench.draft.things.lastOrNull { art.holds(it, p * k) }
                    val hit = at(first.position)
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
                                    // Two fingers hardly fit on something small: they mean what one of them touches, or what is between them.
                                    if (down.size > 1 && target == null) target = (at(down[1].position) ?: at((down[0].position + down[1].position) / 2f))?.id
                                    raw = bench.draft.placeOf(target)
                                    target?.let { bench.raise(it, "$step:$it") }
                                }
                            }
                            raw?.let { r ->
                                val pan = e.calculatePan() * k
                                val now = r.moved(pan.x, pan.y, e.calculateZoom(), e.calculateRotation())
                                raw = now
                                val snapped = now.snapped()
                                lines = (snapped.x == WIDE / 2) to (snapped.y == TALL / 2)
                                bench.place(target, step) { snapped }
                                val bin = target != null && down.size < 2 && e.changes.first().position.let { p -> (p - Offset(size.width / 2f, size.height - (BIN_EDGE + BIN / 2).toPx())).getDistance() < BIN.toPx() }
                                held = Held(target, bin, down.size < 2)
                                e.changes.forEach { it.consume() }
                            }
                            if (down.isEmpty()) break
                        }
                        if (held?.bin == true) target?.let { bench.remove(it, "$step:$it") }
                    } finally { lines = false to false; held = null }
                    if (raw == null) when {
                        hit is Words -> bench.write(hit)
                        hit is Emoji || hit is Stuck && hit.cut == null -> bench.raise(hit.id)
                        hit != null -> bench.turn(hit.id)
                        bench.tool != null -> bench.tool = null
                        else -> bench.write()
                    }
                }
            }.pointerInput(bench) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type != PointerEventType.Scroll) continue
                        val ch = e.changes.first()
                        val by = ch.scrollDelta.let { if (it.y != 0f) it.y else it.x }
                        val id = bench.draft.things.lastOrNull { art.holds(it, ch.position * (WIDE / size.width)) }?.id
                        if (e.keyboardModifiers.isShiftPressed) bench.place(id, "wheel turn") { it.moved(0f, 0f, 1f, by * 3f) }
                        else bench.place(id, "wheel") { it.moved(0f, 0f, 1.08f.pow(-by)) }
                        e.changes.forEach { it.consume() }
                    }
                }
            })
        }
        // Only help: none of this is in the finished picture.
        Canvas(Modifier.fillMaxSize()) {
            if (lines.first) drawLine(Color.White.copy(alpha = 0.7f), Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1.dp.toPx())
            if (lines.second) drawLine(Color.White.copy(alpha = 0.7f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
        }
        held?.takeIf { it.id != null && it.alone }?.let { h ->
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = BIN_EDGE).scale(if (h.bin) 1.2f else 1f).size(BIN).clip(CircleShape).background(if (h.bin) c.danger else Color.Black.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center,
            ) { Icon(FetchIcons.Trash, "Drop it here to delete it", tint = Color.White, modifier = Modifier.size(22.dp)) }
        }
    }
}

/** Follows a finger and takes the colour under it. */
@Composable
private fun Picking(bench: Workbench, art: Art) {
    val picture = remember { render(bench.draft, art, 270).toPixelMap() }
    var at by remember { mutableStateOf<Offset?>(null) }
    fun colour(p: Offset, w: Int, h: Int) = picture[(p.x / w * picture.width).toInt().coerceIn(0, picture.width - 1), (p.y / h * picture.height).toInt().coerceIn(0, picture.height - 1)]
    Canvas(Modifier.fillMaxSize().testTag("pick_layer").pointerInput(bench) {
        awaitEachGesture {
            val down = awaitFirstDown(); down.consume(); at = down.position
            while (true) {
                val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                ch.consume(); at = ch.position
                if (!ch.pressed) { val pick = bench.picking; bench.picking = null; pick?.invoke(colour(ch.position, size.width, size.height).toArgb().toLong() and 0xFFFFFFFFL); break }
            }
            at = null
        }
    }) {
        val p = at ?: return@Canvas
        // Above the finger, where it can be seen.
        val o = p - Offset(0f, 62.dp.toPx()); val r = 26.dp.toPx()
        drawCircle(colour(p, size.width.toInt(), size.height.toInt()), r, o); drawCircle(Color.White, r, o, style = Stroke(3.dp.toPx())); drawCircle(Color.Black.copy(alpha = 0.5f), r + 2.dp.toPx(), o, style = Stroke(1.dp.toPx()))
        drawCircle(Color.White, 4.dp.toPx(), p, style = Stroke(1.5.dp.toPx()))
    }
}
