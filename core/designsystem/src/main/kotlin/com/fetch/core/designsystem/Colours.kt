package com.fetch.core.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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

private val RAINBOW = List(13) { Color.hsv(it * 30f % 360f, 0.55f, 1f) }

/** Swatches plus a mixer for any other colour. [none] offers "no colour" as 0. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColourField(value: Long, palette: List<Long>, onChange: (Long) -> Unit, modifier: Modifier = Modifier, none: Boolean = false) {
    val c = Fetch.colors
    val known = value in palette || value == 0L && none
    var mixing by remember { mutableStateOf(!known && hsv(value)[1] > 0f) }
    // The slider's own place: near-greys can't tell their hue, and a saved colour comes back a moment later.
    var hue by remember { mutableStateOf(hsv(value)[0]) }
    Column(modifier) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (none) Swatch(null, "No colour", value == 0L) { mixing = false; onChange(0) }
            palette.filter { it != 0L }.forEachIndexed { i, p -> Swatch(Brush.linearGradient(listOf(p.tint(c.text), p.tint(c.text))), "Colour ${i + 1}", p == value) { mixing = false; onChange(p) } }
            Swatch(Brush.sweepGradient(RAINBOW), "Your own colour", mixing || !known) {
                mixing = true
                hue = if (known) 210f else hsv(value)[0]
                if (known) onChange(argb(hue, 0.45f))
            }
        }
        AnimatedVisibility(mixing) {
            val strength = remember(value) { hsv(value)[1] }
            Column(Modifier.padding(top = 14.dp)) {
                Slide("Hue", hue / 360f, Brush.horizontalGradient(RAINBOW), Color.hsv(hue.coerceIn(0f, 360f) % 360f, 0.55f, 1f)) { hue = it * 360f; onChange(argb(hue, strength.coerceAtLeast(0.02f))) }
                Spacer(Modifier.height(10.dp))
                Slide("Strength", strength, Brush.horizontalGradient(listOf(Color.White, Color.hsv(hue % 360f, 1f, 1f))), value.tint(c.text)) { onChange(argb(hue, it.coerceAtLeast(0.02f))) }
            }
        }
    }
}

private fun hsv(value: Long) = FloatArray(3).also { android.graphics.Color.colorToHSV(value.toInt(), it) }

private fun argb(hue: Float, saturation: Float): Long = Color.hsv(hue.coerceIn(0f, 360f) % 360f, saturation.coerceIn(0f, 1f), 1f).toArgb().toLong() and 0xFFFFFFFFL

@Composable
private fun Swatch(fill: Brush?, label: String, on: Boolean, onClick: () -> Unit) {
    val c = Fetch.colors
    Box(
        Modifier.size(32.dp).clip(CircleShape).border(if (on) 1.5.dp else 0.5.dp, if (on) c.text else c.stroke, CircleShape)
            .clickable(onClick = onClick).padding(4.dp).clip(CircleShape)
            .then(if (fill != null) Modifier.background(fill) else Modifier.background(c.surfaceHigh)).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { if (fill == null) Icon(FetchIcons.Close, null, tint = c.textMuted, modifier = Modifier.size(12.dp)) }
}

/** A slim slider on a coloured track. [value] runs from 0 to 1. */
@Composable
fun Slide(label: String, value: Float, track: Brush, knob: Color, onChange: (Float) -> Unit) {
    val c = Fetch.colors
    val change by rememberUpdatedState(onChange)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Fetch.type.label, color = c.textSecondary, modifier = Modifier.width(64.dp))
        Canvas(
            Modifier.weight(1f).height(28.dp)
                .semantics {
                    contentDescription = label
                    progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f)
                    setProgress { change(it.coerceIn(0f, 1f)); true }
                }
                .pointerInput(Unit) {
                    fun at(x: Float) = change(((x - 11.dp.toPx()) / (size.width - 22.dp.toPx())).coerceIn(0f, 1f))
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume(); at(down.position.x)
                        horizontalDrag(down.id) { it.consume(); at(it.position.x) }
                    }
                },
        ) {
            val h = 6.dp.toPx()
            drawRoundRect(track, Offset(0f, (size.height - h) / 2), androidx.compose.ui.geometry.Size(size.width, h), CornerRadius(h / 2))
            val x = 11.dp.toPx() + value.coerceIn(0f, 1f) * (size.width - 22.dp.toPx())
            drawCircle(c.bg, 11.dp.toPx(), Offset(x, size.height / 2))
            drawCircle(knob, 8.dp.toPx(), Offset(x, size.height / 2))
        }
    }
}
