package com.fetch.feature.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.clickableNoRipple
import kotlinx.coroutines.delay

/**
 * Words are written right where they will be, in the letters they will have. A tap beside them, or Done, is the end of it,
 * and if nothing was written nothing stays. [canvas] is how wide the picture is on this screen.
 */
@Composable
internal fun Writing(bench: Workbench, w: Words, canvas: Int, modifier: Modifier) {
    if (canvas <= 0) return
    val density = LocalDensity.current
    val k = canvas / WIDE
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var value by remember(w.id) { mutableStateOf(TextFieldValue(w.text, TextRange(w.text.length))) }
    var laid by remember(w.id) { mutableStateOf<TextLayoutResult?>(null) }
    val shape = remember(laid, k) { laid?.let { behind(it, k) } ?: Path() }
    val style = remember(w.hand, w.big, w.edge, k, density) { w.hand.style(with(density) { (w.big * k).toSp().value }).copy(textAlign = w.edge.align(), color = Color.Transparent) }
    fun px(v: Float) = with(density) { (v * k).toDp() }
    LaunchedEffect(w.id) { delay(60); runCatching { focus.requestFocus() }; keyboard?.show() }

    Box(modifier.background(Color.Black.copy(alpha = 0.5f)).clickableNoRipple(bench::written).imePadding().testTag("writing")) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Over(when (w.edge) { Edge.LEFT -> FetchIcons.AlignLeft; Edge.MIDDLE -> FetchIcons.AlignMiddle; Edge.RIGHT -> FetchIcons.AlignRight }, "Alignment: ${w.edge.label}") { bench.writing { it.copy(edge = it.edge.next()) } }
                Letter(w)  { bench.writing { it.copy(back = it.back.next()) } }
                Over(FetchIcons.Glow, "Effect: ${w.shine.label}", on = w.shine != Shine.PLAIN) { bench.writing { it.copy(shine = it.shine.next()) } }
                Spacer(Modifier.weight(1f))
                FetchButton("Done", bench::written)
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val room = maxHeight
                Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = room), contentAlignment = Alignment.Center) {
                    BasicTextField(
                        value, { v -> if (v.text.length <= Words.LONGEST) { value = v; bench.writing { it.copy(text = v.text) } } },
                        Modifier.widthIn(max = px(WIDE * LINE + 2 * PAD_X)).focusRequester(focus).testTag("story_text"),
                        textStyle = style, cursorBrush = SolidColor(Color.White), onTextLayout = { laid = it },
                        decorationBox = { field ->
                            // The field itself is see-through: the letters are painted by what will paint them later.
                            Box(Modifier.drawBehind { laid?.let { if (value.text.isNotEmpty()) words(w, it, shape, k) } }.padding(horizontal = px(PAD_X), vertical = px(PAD_Y)), contentAlignment = Alignment.Center) {
                                if (value.text.isEmpty()) Text("Type something", style = style, color = Color.White.copy(alpha = 0.45f), maxLines = 1)
                                field()
                            }
                        },
                    )
                }
                Sizer((w.big - Words.SMALLEST) / (Words.LARGEST - Words.SMALLEST), "Text size", Modifier.align(Alignment.CenterStart).padding(start = 4.dp).heightIn(max = room * 0.9f)) { v -> bench.writing { it.copy(big = Words.SMALLEST + v * (Words.LARGEST - Words.SMALLEST)) } }
            }
            Column(Modifier.fillMaxWidth().dusk(true).padding(top = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Several(8.dp) { Hand.entries.forEach { h ->
                    val on = w.hand == h
                    Box(
                        Modifier.clip(CircleShape).background(if (on) Color.White else Color.Black.copy(alpha = 0.5f)).border(0.5.dp, Color.White.copy(alpha = 0.3f), CircleShape).clickable(role = Role.RadioButton) { bench.writing { it.copy(hand = h) } }
                            .height(36.dp).padding(horizontal = 14.dp).semantics { selected = on },
                        contentAlignment = Alignment.Center,
                    ) { Text(h.label, style = h.style(15f).copy(lineHeight = 20.sp), color = if (on) Color.Black else Color.White, maxLines = 1) }
                } }
                Colours("Text colour", w.colour, bench) { v -> bench.writing { it.copy(colour = v) } }
            }
        }
    }
}

/** An A that shows what will be behind the words. */
@Composable
private fun Letter(w: Words, onClick: () -> Unit) {
    val shape = RoundedCornerShape(7.dp)
    Box(Modifier.size(42.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.42f)).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = "Background: ${w.back.label}" }, contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(22.dp).clip(shape).background(when (w.back) { Back.NONE -> Color.Transparent; Back.FULL -> Color.White; Back.GLASS -> Color.White.copy(alpha = 0.3f) }).border(1.3.dp, Color.White, shape),
            contentAlignment = Alignment.Center,
        ) { Text("A", style = Fetch.type.bodyStrong, color = if (w.back == Back.FULL) Color.Black else Color.White) }
    }
}

/** A slider that stands upright at the left edge, thin below and wide above. [value] runs from 0 to 1. */
@Composable
internal fun Sizer(value: Float, label: String, modifier: Modifier = Modifier, onChange: (Float) -> Unit) {
    val change by rememberUpdatedState(onChange)
    Box(
        modifier.width(44.dp).height(240.dp)
            .semantics { contentDescription = label; progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f); setProgress { change(it.coerceIn(0f, 1f)); true } }
            .pointerInput(Unit) {
                fun at(y: Float) { val r = 14.dp.toPx(); change((1 - (y - r) / (size.height - 2 * r)).coerceIn(0f, 1f)) }
                awaitEachGesture { val down = awaitFirstDown(); down.consume(); at(down.position.y); drag(down.id) { it.consume(); at(it.position.y) } }
            }
            .drawBehind {
                val r = 14.dp.toPx(); val x = 20.dp.toPx(); val top = r; val bottom = size.height - r
                // Dark around it, for bright photos.
                drawRoundRect(Color.Black.copy(alpha = 0.22f), Offset(x - 14.dp.toPx(), top - 14.dp.toPx()), androidx.compose.ui.geometry.Size(28.dp.toPx(), bottom - top + 28.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()))
                drawPath(Path().apply { moveTo(x - 8.dp.toPx(), top); lineTo(x + 8.dp.toPx(), top); lineTo(x + 1.dp.toPx(), bottom); lineTo(x - 1.dp.toPx(), bottom); close() }, Color.White.copy(alpha = 0.4f))
                val y = bottom - value.coerceIn(0f, 1f) * (bottom - top)
                drawCircle(Color.Black.copy(alpha = 0.35f), 13.dp.toPx(), Offset(x, y)); drawCircle(Color.White, 11.dp.toPx(), Offset(x, y))
            },
    )
}
