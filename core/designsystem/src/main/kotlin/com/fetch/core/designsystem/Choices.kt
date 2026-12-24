package com.fetch.core.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

/** A few short words to choose between. A line slides under the chosen one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Choices(options: List<T>, chosen: T?, label: (T) -> String, onPick: (T) -> Unit, modifier: Modifier = Modifier) {
    val c = Fetch.colors
    val places = remember { mutableStateMapOf<T, Rect>() }
    val line = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
    val goal = chosen?.let { places[it] }
    LaunchedEffect(goal) {
        if (goal == null) line.snapTo(Rect.Zero)
        else if (line.value.isEmpty) line.snapTo(goal)
        else line.animateTo(goal, spring(dampingRatio = 0.78f, stiffness = 520f))
    }
    FlowRow(
        modifier.selectableGroup().drawBehind {
            val r = line.value
            if (!r.isEmpty) drawRect(c.accent, Offset(r.left, r.bottom - 7.dp.toPx()), Size(r.width, 1.5.dp.toPx()))
        },
        horizontalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        options.forEach { o ->
            val on = o == chosen
            val ink by animateColorAsState(if (on) c.text else c.textMuted, label = "choice")
            Text(
                label(o), style = Fetch.type.body, color = ink,
                modifier = Modifier.onPlaced { places[o] = it.boundsInParent() }.selectable(on, interactionSource = null, indication = null, role = Role.RadioButton) { onPick(o) }.padding(vertical = 11.dp),
            )
        }
    }
}

/** A small living picture of a choice with its name under it. */
@Composable
fun Tile(label: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, size: DpSize = DpSize(76.dp, 104.dp), what: String? = null, content: @Composable BoxScope.() -> Unit) {
    val c = Fetch.colors
    val edge by animateColorAsState(if (on) c.accent else c.hairline, label = "tile")
    Column(modifier.clickable(interactionSource = null, indication = null, onClick = onClick).then(if (what != null) Modifier.semantics { contentDescription = "$what: $label" } else Modifier), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(c.bg).border(if (on) 1.5.dp else 0.5.dp, edge, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center, content = content)
        Text(label, style = Fetch.type.meta, color = if (on) c.text else c.textMuted, modifier = Modifier.padding(top = 5.dp))
    }
}

/** One background as a tile. Null means "what is usual here", which [usual] names. */
@Composable
fun BackdropTile(preset: Preset?, on: Boolean, onClick: () -> Unit, usual: String = "Default", tint: androidx.compose.ui.graphics.Color? = null) {
    Tile(preset?.label ?: usual, on, onClick, what = "Background") {
        if (preset == null) Icon(FetchIcons.Refresh, null, tint = Fetch.colors.textMuted, modifier = Modifier.size(16.dp))
        else ChatBackground("preset:${preset.key}", Modifier.fillMaxSize(), tint = tint, small = true)
    }
}
