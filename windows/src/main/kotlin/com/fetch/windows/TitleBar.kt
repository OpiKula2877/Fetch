package com.fetch.windows

import com.fetch.core.designsystem.scenery
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.Covers
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.LocalMotion
import com.fetch.core.designsystem.rgbSplit
import kotlinx.coroutines.delay
import kotlin.random.Random

/** Knows which pieces of the title bar can be dragged, and which are buttons. */
class Grip {
    @Volatile var bar: Rect = Rect.Zero
    private val buttons = java.util.concurrent.ConcurrentHashMap<Any, Rect>()
    /** What lies over the bar right now. A press there is meant for it. */
    val covers = Covers()
    fun free(x: Int, y: Int): Boolean { val p = Offset(x.toFloat(), y.toFloat()); return !covers.any && bar.contains(p) && buttons.values.none { it.contains(p) } }

    fun Modifier.button(): Modifier = composed {
        val key = remember { Any() }
        DisposableEffect(Unit) { onDispose { buttons.remove(key) } }
        onGloballyPositioned { buttons[key] = it.boundsInWindow() }
    }
}

/** What the title bar can do to the window. */
class WindowMoves(val minimize: () -> Unit, val maximize: () -> Unit, val close: () -> Unit, val maximized: Boolean)

@Composable
fun TitleBar(grip: Grip, moves: WindowMoves, left: Boolean?, onLeft: () -> Unit, right: Boolean?, onRight: () -> Unit) {
    val c = Fetch.colors
    val motion = LocalMotion.current
    var glitch by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(motion) {
        while (motion) {
            delay(9000L + Random.nextLong(9000))
            repeat(3) { glitch = 1.5f + Random.nextFloat() * 3f; delay(50) }
            glitch = 0f
        }
    }
    with(grip) {
        Column(Modifier.fillMaxWidth().scenery().onGloballyPositioned { bar = it.boundsInWindow() }) {
            Row(Modifier.fillMaxWidth().height(36.dp).background(c.veil), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(20.dp))
                Text("FETCH", style = Fetch.type.wordmark, color = c.text, modifier = Modifier.rgbSplit(glitch))
                Spacer(Modifier.width(10.dp))
                if (left != null) ColumnButton(left, true, if (left) "Hide the list · Ctrl+B" else "Show the list · Ctrl+B", Modifier.button(), onLeft)
                Spacer(Modifier.weight(1f))
                if (right != null) ColumnButton(right, false, if (right) "Hide the details · Ctrl+Shift+B" else "Show the details · Ctrl+Shift+B", Modifier.button(), onRight)
                Spacer(Modifier.width(8.dp))
                FrameButton("Minimize", Modifier.button(), moves.minimize) { drawLine(it, Offset(0f, center.y), Offset(size.width, center.y), 1.dp.toPx()) }
                FrameButton(if (moves.maximized) "Restore" else "Maximize", Modifier.button(), moves.maximize) {
                    val w = 1.dp.toPx()
                    if (!moves.maximized) drawRect(it, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w))
                    else {
                        val s = size.width * 0.78f
                        drawRect(it, Offset(w / 2, size.height - s), Size(s - w, s - w / 2), style = Stroke(w))
                        drawLine(it, Offset(size.width - s, w / 2), Offset(size.width, w / 2), w); drawLine(it, Offset(size.width - w / 2, 0f), Offset(size.width - w / 2, s), w)
                    }
                }
                FrameButton("Close", Modifier.button(), moves.close, danger = true) { drawLine(it, Offset.Zero, Offset(size.width, size.height), 1.dp.toPx()); drawLine(it, Offset(size.width, 0f), Offset(0f, size.height), 1.dp.toPx()) }
            }
            Hairline()
        }
    }
}

@Composable
private fun FrameButton(label: String, modifier: Modifier, onClick: () -> Unit, danger: Boolean = false, draw: DrawScope.(Color) -> Unit) {
    val c = Fetch.colors
    val source = remember { MutableInteractionSource() }
    val over by source.collectIsHoveredAsState()
    val back by animateColorAsState(if (!over) Color.Transparent else if (danger) c.danger else c.surfaceHighest, label = "frame")
    Box(modifier.width(44.dp).fillMaxHeight().background(back).hoverable(source).clickable(source, null, role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        val color = if (over) (if (danger) Color.White else c.text) else c.textSecondary
        Canvas(Modifier.size(10.dp)) { draw(color) }
    }
}

/** A little window with one of its columns filled in or empty. */
@Composable
private fun ColumnButton(open: Boolean, atLeft: Boolean, label: String, modifier: Modifier, onClick: () -> Unit) {
    val c = Fetch.colors
    val source = remember { MutableInteractionSource() }
    val over by source.collectIsHoveredAsState()
    Hint(label) {
        Box(modifier.width(34.dp).height(28.dp).hoverable(source).clickable(source, null, role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
            val color = if (over) c.text else c.textMuted
            Canvas(Modifier.size(15.dp, 12.dp)) {
                val w = 1.dp.toPx()
                drawRoundRect(color, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), androidx.compose.ui.geometry.CornerRadius(2.5.dp.toPx()), Stroke(w))
                val part = size.width * 0.34f
                val x = if (atLeft) part else size.width - part
                if (open) drawRect(color, Offset(if (atLeft) w * 1.5f else x, w * 1.5f), Size(part - w * 1.5f, size.height - w * 3), alpha = 0.55f)
                drawLine(color, Offset(x, w), Offset(x, size.height - w), w)
            }
        }
    }
}
