package com.fetch.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

/** Where the mouse was last pressed, so that menus open next to it. */
object Mouse {
    var at: Offset? = null

    /** Goes on whatever fills a window. It only looks, and takes nothing away from what is below. */
    fun Modifier.watched(): Modifier = pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type == PointerEventType.Press) at = e.changes.first().position
            }
        }
    }
}

/** Menus and small forms, next to where the mouse was pressed. A press anywhere else or Escape closes them. */
@Composable
fun FetchSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (LocalLocked.current) return
    val c = Fetch.colors
    val at = remember { Mouse.at }
    val come = remember { Animatable(0f) }
    LaunchedEffect(Unit) { come.animateTo(1f, tween(130)) }
    LocalCovers.current.Cover()
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, usePlatformInsets = false, scrimColor = Color.Black.copy(alpha = 0.28f))) {
        with(Mouse) {
            Box(Modifier.fillMaxSize().watched().pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(); if (e.type == PointerEventType.Press && e.changes.none { it.isConsumed }) onDismiss() } } }) {
                Near(at) {
                    val shape = RoundedCornerShape(14.dp)
                    Column(
                        Modifier.graphicsLayer { alpha = come.value; val s = 0.96f + 0.04f * come.value; scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0.1f, 0f) }
                            .shadow(24.dp, shape).clip(shape).background(c.surfaceHigh).border(0.5.dp, c.stroke, shape)
                            // A press on the menu's own empty space is not a press beside it.
                            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { if (it.pressed != it.previousPressed) it.consume() } } }
                            .width(360.dp).padding(vertical = 10.dp),
                    ) { CompositionLocalProvider(LocalContentColor provides c.text) { OnPlate { content() } } }
                }
            }
        }
    }
}

/** Puts its content's corner at [at], and moves it only as far as it takes to fit in the window. In the middle without a place. */
@Composable
private fun Near(at: Offset?, content: @Composable () -> Unit) = Layout(content, Modifier.fillMaxSize()) { all, limits ->
    val edge = 12.dp.roundToPx()
    val inside = all.first().measure(Constraints(maxWidth = (limits.maxWidth - 2 * edge).coerceAtLeast(0), maxHeight = (limits.maxHeight - 2 * edge).coerceAtLeast(0)))
    val x = at?.x?.roundToInt() ?: ((limits.maxWidth - inside.width) / 2)
    val y = at?.y?.roundToInt() ?: ((limits.maxHeight - inside.height) / 2)
    layout(limits.maxWidth, limits.maxHeight) {
        inside.place(x.coerceIn(edge, maxOf(edge, limits.maxWidth - inside.width - edge)), y.coerceIn(edge, maxOf(edge, limits.maxHeight - inside.height - edge)))
    }
}
