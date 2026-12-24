package com.fetch.core.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Row of PIN dots. [errorKey] changes on every wrong entry, which shakes the row. */
@Composable
fun PinDots(length: Int, filled: Int, errorKey: Int, modifier: Modifier = Modifier) {
    val c = Fetch.colors
    val shake = remember { Animatable(0f) }
    LaunchedEffect(errorKey) {
        if (errorKey == 0) return@LaunchedEffect
        listOf(14f, -12f, 9f, -6f, 3f, 0f).forEach { shake.animateTo(it, spring(stiffness = 4000f)) }
    }
    Row(
        modifier
            .offset { IntOffset(shake.value.dp.roundToPx(), 0) }
            .rgbSplit(if (shake.value != 0f) 2f else 0f),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        repeat(length) { i ->
            val on = i < filled
            val color by animateColorAsState(if (on) c.text else c.bg, label = "dot")
            Box(Modifier.size(10.dp).clip(CircleShape).background(color).border(1.dp, if (on) c.text else c.strokeStrong, CircleShape))
        }
    }
}

/**
 * Hairline numeric keypad. [extra] sits bottom-left (biometric, for example). A real keyboard types into it as well,
 * with the row above the letters or the block beside them, and Enter does [onEnter].
 */
@Composable
fun PinPad(
    onDigit: (Char) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    extra: (@Composable () -> Unit)? = null,
    onEnter: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    val rows = listOf("123", "456", "789")
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val typed = { e: KeyEvent ->
        val digit = digit(e.key)
        when {
            e.type != KeyEventType.KeyDown || e.isCtrlPressed || e.isAltPressed || e.isMetaPressed -> false
            digit != null -> { onDigit(digit); true }
            e.key == Key.Backspace || e.key == Key.Delete -> { onDelete(); true }
            onEnter != null && (e.key == Key.Enter || e.key == Key.NumPadEnter) -> { onEnter(); true }
            else -> false
        }
    }
    Column(modifier.onKeyEvent(typed).focusRequester(focus).focusable(), horizontalAlignment = Alignment.CenterHorizontally) {
        rows.forEach { r ->
            Row {
                r.forEach { d ->
                    Key(d.toString(), { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onDigit(d) })
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(84.dp, 68.dp), contentAlignment = Alignment.Center) { extra?.invoke() }
            Key("0", { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onDigit('0') })
            Box(
                Modifier.size(84.dp, 68.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Delete", onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) {
                Icon(FetchIcons.Back, "Delete", tint = Fetch.colors.textSecondary, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** By the place of the key and not by what it writes: a Czech keyboard has ě, š and č up there. */
private fun digit(k: Key): Char? = when (k) {
    Key.Zero, Key.NumPad0 -> '0'
    Key.One, Key.NumPad1 -> '1'
    Key.Two, Key.NumPad2 -> '2'
    Key.Three, Key.NumPad3 -> '3'
    Key.Four, Key.NumPad4 -> '4'
    Key.Five, Key.NumPad5 -> '5'
    Key.Six, Key.NumPad6 -> '6'
    Key.Seven, Key.NumPad7 -> '7'
    Key.Eight, Key.NumPad8 -> '8'
    Key.Nine, Key.NumPad9 -> '9'
    else -> null
}

@Composable
private fun Key(label: String, onClick: () -> Unit) {
    val c = Fetch.colors
    Box(Modifier.size(84.dp, 68.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(60.dp)
                .clip(CircleShape)
                .border(0.5.dp, c.stroke, CircleShape)
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = Fetch.type.title.copy(fontFamily = GeistMono), color = c.text)
        }
    }
}
