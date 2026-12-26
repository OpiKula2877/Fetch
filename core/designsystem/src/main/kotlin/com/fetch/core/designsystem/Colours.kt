package com.fetch.core.designsystem

import androidx.compose.ui.unit.Dp
import kotlin.math.abs
import kotlin.math.hypot
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.flow.conflate
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.gestures.drag
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A stored colour made readable, or [fallback] for "none". */
fun Long.tint(fallback: Color): Color = if (this == 0L) fallback else Contrast.legible(Color(this))

fun Long.tintOrNull(): Color? = if (this == 0L) null else tint(Color.White)

/** From one colour to another, or a plain one. */
fun blend(a: Color, b: Color?): Brush = Brush.linearGradient(listOf(a, b ?: a))

/** A bubble in colours somebody picked, with a text that can be read on them. */
class BubblePaint private constructor(first: Color, second: Color?, val text: Color) {
    /** So dark that on a dark ground only a line round it shows where it ends. */
    val dark = listOfNotNull(first, second).any { Contrast.luminance(it) < 0.012f }
    val brush: Brush = blend(first, second)

    companion object {
        /** Null for 0, the usual bubble. */
        fun of(first: Long, second: Long = 0): BubblePaint? =
            if (first == 0L) null else Contrast.onto(Color(first), second.takeIf { it != 0L }?.let { Color(it) }).let { (a, b, t) -> BubblePaint(a, b, t) }
    }
}

/** A name in one colour or running between two. */
@Composable
fun NameText(name: String, style: TextStyle, modifier: Modifier = Modifier, first: Color = Fetch.colors.text, second: Color? = null) {
    BasicText(
        name, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = if (second == null) style.copy(color = first) else style.copy(brush = Brush.horizontalGradient(listOf(first, second))),
    )
}

/** Small mono tag beside a name, such as "bot". */
@Composable
fun Tag(text: String, modifier: Modifier = Modifier) {
    val c = Fetch.colors
    Text(text, style = Fetch.type.meta, color = c.textSecondary, modifier = modifier.border(0.5.dp, c.strokeStrong, CircleShape).padding(horizontal = 6.dp, vertical = 1.dp))
}

/**
 * Any colour, straight away: a field of dots, hues from left to right and paler towards the bottom, and its code to
 * type. [none] offers "no colour" as 0, which is also what an untouched field shows.
 *
 * The knob follows the finger on its own and [onChange] comes once, when it is let go: whoever saves the colour or
 * paints the whole app with it does so a single time. An [exact] colour can also be made darker, all the way to black. [onDrag] tells the colour on the way, at most once a frame, for
 * a preview that is cheap to draw.
 */
@Composable
fun ColourField(label: String, value: Long, onChange: (Long) -> Unit, modifier: Modifier = Modifier, none: Boolean = false, /** The colour is used as it is, not made lighter to be read as text. */ exact: Boolean = false, onDrag: ((Long) -> Unit)? = null) {
    val c = Fetch.colors
    val change by rememberUpdatedState(onChange)
    val tell by rememberUpdatedState(onDrag)
    // The knob's own place: greys can't tell their hue, and a saved colour comes back a moment later.
    var mine by remember { mutableStateOf<Long?>(null) }
    var hue by remember { mutableFloatStateOf(hsv(value)[0]) }
    var strength by remember { mutableFloatStateOf(hsv(value)[1]) }
    var light by remember { mutableFloatStateOf(if (exact && value != 0L) hsv(value)[2] else 1f) }
    var held by remember { mutableStateOf(false) }
    fun follow(v: FloatArray) {
        if (v[1] > 0.02f) hue = v[0]
        // Black has no colour of its own left; the knob stays where it was.
        if (v[2] > 0.02f) strength = v[1]
        if (exact) light = v[2]
    }
    LaunchedEffect(value) { if (!held && value != mine) { if (value == 0L) { strength = 0f; light = 1f } else follow(hsv(value)); mine = null } }
    // A mouse can move a thousand times a second; a preview is only seen once a frame.
    LaunchedEffect(held) { if (held) snapshotFlow { mine }.conflate().collect { v -> if (v != null) tell?.invoke(v); withFrameNanos { } } }
    val lens by animateFloatAsState(if (held) 1f else 0.55f, spring(dampingRatio = 0.6f, stiffness = 420f), label = "lens")
    val shown = if (held) mine ?: value else value
    val empty = shown == 0L && none
    val awake by animateFloatAsState(if (empty) 0.5f else 1f, label = "awake")
    fun place(h: Float, st: Float) { hue = h.coerceIn(0f, 359.9f); strength = st.coerceIn(0f, 1f); if (light < 0.1f) light = 1f; mine = argb(hue, strength, light) }
    fun pick(h: Float, st: Float) { place(h, st); mine?.let(change) }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Fetch.type.body, color = c.text, modifier = Modifier.weight(1f))
            if (none && !empty) Icon(FetchIcons.Close, "No colour", tint = c.textMuted, modifier = Modifier.clip(CircleShape).clickable { mine = 0; light = 1f; change(0) }.padding(10.dp).size(12.dp))
            Box(Modifier.size(12.dp).drawBehind { drawCircle(if (empty) c.surfaceHighest else shown.let { if (exact) Color(it) else it.tint(c.text) }); if (exact) drawCircle(c.strokeStrong, style = Stroke(1.dp.toPx())) })
            Spacer(Modifier.width(8.dp))
            ColourCode(label, if (empty) null else shown) { v -> follow(hsv(v)); mine = v; change(v) }
        }
        Spacer(
            Modifier.fillMaxWidth().height(104.dp)
                .semantics {
                    contentDescription = "$label: hue"
                    stateDescription = if (empty) "No colour" else hex(shown)
                    progressBarRangeInfo = ProgressBarRangeInfo(hue / 360f, 0f..1f)
                    setProgress { pick(it * 360f, strength.coerceAtLeast(0.45f)); true }
                    customActions = listOf(
                        CustomAccessibilityAction("Stronger") { pick(hue, strength + 0.15f); true },
                        CustomAccessibilityAction("Paler") { pick(hue, strength - 0.15f); true },
                    )
                }
                .pointerInput(Unit) {
                    fun at(p: Offset) { val r = 8.dp.toPx(); place((p.x - r) / (size.width - 2 * r) * 360f, 1 - (p.y - r) / (size.height - 2 * r)) }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        // A finger that moves on up or down at once wants the page, not a colour.
                        var ours = down.type == PointerType.Mouse
                        while (!ours) {
                            val e = withTimeoutOrNull(HOLD) { awaitPointerEvent() } ?: break
                            val now = e.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                            if (now.isConsumed) return@awaitEachGesture
                            if (!now.pressed) { now.consume(); at(now.position); mine?.let(change); return@awaitEachGesture }
                            val moved = now.position - down.position
                            // Slanted counts as ours, and has to be taken before the page sees it.
                            if (moved.getDistance() > viewConfiguration.touchSlop) { if (abs(moved.x) * 2 < abs(moved.y)) return@awaitEachGesture; now.consume(); ours = true }
                            if (now.uptimeMillis - down.uptimeMillis > HOLD) ours = true
                        }
                        held = true
                        down.consume(); at(down.position)
                        try { drag(down.id) { it.consume(); at(it.position) } } finally { mine?.let(change); held = false }
                    }
                }
                .graphicsLayer()
                .drawWithCache {
                    val r = 8.dp.toPx(); val wide = size.width - 2 * r; val tall = size.height - 2 * r
                    val columns = (wide / 9.dp.toPx()).toInt().coerceAtLeast(2); val rows = 11
                    val across = wide / (columns - 1); val down = tall / (rows - 1)
                    val colours = Array(columns * rows) { i -> Color.hsv(i % columns / (columns - 1f) * 359.9f, 1 - i / columns / (rows - 1f), 1f) }
                    fun DrawScope.dot(x: Int, y: Int, radius: Float, alpha: Float) = drawCircle(colours[y * columns + x], radius, Offset(r + x * across, r + y * down), alpha)
                    // Hundreds of dots that never change are painted once. Only those around the knob are drawn anew.
                    val sheet = ImageBitmap(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))
                    CanvasDrawScope().draw(this, layoutDirection, Canvas(sheet), size) { for (y in 0 until rows) for (x in 0 until columns) dot(x, y, 1.5f * density, 0.66f) }
                    val reach = 46.dp.toPx()
                    onDrawBehind {
                        val lit = awake * (0.3f + 0.7f * light)
                        drawImage(sheet, alpha = lit)
                        if (empty) return@onDrawBehind
                        val knob = Offset(r + hue / 360f * wide, r + (1 - strength) * tall)
                        for (y in ((knob.y - reach - r) / down).toInt().coerceAtLeast(0)..((knob.y + reach - r) / down).toInt().coerceAtMost(rows - 1))
                            for (x in ((knob.x - reach - r) / across).toInt().coerceAtLeast(0)..((knob.x + reach - r) / across).toInt().coerceAtMost(columns - 1)) {
                                val near = 1 - hypot(r + x * across - knob.x, r + y * down - knob.y) / reach
                                if (near > 0) dot(x, y, (1.5f + 3.8f * near * near * lens) * density, (0.66f + 0.34f * near) * lit)
                            }
                        val big = (7f + 5f * lens) * density
                        drawCircle(c.bg, big + 2.5f * density, knob)
                        drawCircle(Color(argb(hue, strength, light)), big, knob)
                        if (light < 0.35f) drawCircle(c.strokeStrong, big, knob, style = Stroke(1.dp.toPx()))
                    }
                },
        )
        if (exact && !empty) Slide(
            "Darkness", 1 - light, Brush.horizontalGradient(listOf(Color(argb(hue, strength)), Color.Black)), Color(argb(hue, strength, light)), says = "$label: darkness",
            onDone = { mine?.let(change); held = false },
        ) { light = 1 - it; mine = argb(hue, strength, light); held = true }
    }
}

/** How long a finger rests before the field is sure it is meant. */
private const val HOLD = 100L

/** The colour as six characters. Taken over as soon as all six are there. */
@Composable
private fun ColourCode(label: String, value: Long?, onChange: (Long) -> Unit) {
    val c = Fetch.colors
    val now = value?.let(::hex).orEmpty()
    var text by remember { mutableStateOf(now) }
    var typing by remember { mutableStateOf(false) }
    if (!typing && text != now) text = now
    BasicTextField(
        text,
        { t ->
            val clean = t.removePrefix("#").filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.uppercase().take(6)
            text = clean
            if (clean.length == 6) onChange(0xFF000000L or clean.toLong(16))
        },
        Modifier.width(66.dp).onFocusChanged { typing = it.isFocused }.semantics { contentDescription = "$label: code" },
        textStyle = Fetch.type.mono.copy(color = c.textSecondary), singleLine = true, cursorBrush = SolidColor(c.text),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        decorationBox = { field ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (typing || text.isNotEmpty()) Text("#", style = Fetch.type.mono, color = c.textMuted)
                Box { if (text.isEmpty()) Text(if (typing) "" else "none", style = Fetch.type.mono, color = c.textMuted); field() }
            }
        },
    )
}

private fun hex(value: Long) = "%06X".format(value and 0xFFFFFF)

private fun hsv(value: Long) = FloatArray(3).also { android.graphics.Color.colorToHSV(value.toInt(), it) }

private fun argb(hue: Float, saturation: Float, light: Float = 1f): Long = Color.hsv(hue.coerceIn(0f, 360f) % 360f, saturation.coerceIn(0f, 1f), light.coerceIn(0f, 1f)).toArgb().toLong() and 0xFFFFFFFFL

/** A slim slider on a coloured track. [value] runs from 0 to 1. [onDone] comes once it is let go. */
@Composable
fun Slide(label: String, value: Float, track: Brush, knob: Color, labelWidth: Dp = 64.dp, says: String = label, onDone: () -> Unit = {}, onChange: (Float) -> Unit) {
    val c = Fetch.colors
    val done by rememberUpdatedState(onDone)
    val change by rememberUpdatedState(onChange)
    // Under the finger the knob doesn't wait for what it changes.
    var live by remember { mutableStateOf<Float?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Fetch.type.label, color = c.textSecondary, modifier = Modifier.width(labelWidth))
        Canvas(
            Modifier.weight(1f).height(28.dp)
                .semantics {
                    contentDescription = says
                    progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
                    setProgress { change(it.coerceIn(0f, 1f)); done(); true }
                }
                .pointerInput(Unit) {
                    fun at(x: Float) = ((x - 11.dp.toPx()) / (size.width - 22.dp.toPx())).coerceIn(0f, 1f).let { live = it; change(it) }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume(); at(down.position.x)
                        try { horizontalDrag(down.id) { it.consume(); at(it.position.x) } } finally { live = null; done() }
                    }
                },
        ) {
            val h = 6.dp.toPx()
            drawRoundRect(track, Offset(0f, (size.height - h) / 2), androidx.compose.ui.geometry.Size(size.width, h), CornerRadius(h / 2))
            val x = 11.dp.toPx() + (live ?: value).coerceIn(0f, 1f) * (size.width - 22.dp.toPx())
            drawCircle(c.bg, 11.dp.toPx(), Offset(x, size.height / 2))
            drawCircle(knob, 8.dp.toPx(), Offset(x, size.height / 2))
            if (Contrast.luminance(knob) < 0.05f) drawCircle(c.strokeStrong, 8.dp.toPx(), Offset(x, size.height / 2), style = Stroke(1.dp.toPx()))
        }
    }
}
