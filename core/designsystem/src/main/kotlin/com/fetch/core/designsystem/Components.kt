package com.fetch.core.designsystem

import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fetch.core.model.PresenceStatus

val SquircleShape = RoundedCornerShape(14.dp)

/** Avatar: photo if there is one, otherwise mono initials on a raised surface. Groups are squircles. */
@Composable
fun Avatar(
    name: String,
    image: ByteArray?,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    square: Boolean = false,
    presence: PresenceStatus? = null,
    ring: Boolean = false,
) {
    val c = Fetch.colors
    val shape: Shape = if (square) RoundedCornerShape(size * 0.3f) else CircleShape
    val bitmap = remember(image?.contentHashCode()) {
        image?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
    }
    Box(modifier.size(size)) {
        Box(
            Modifier
                .size(size)
                .then(if (ring) Modifier.border(1.dp, c.text, shape).padding(2.5.dp) else Modifier)
                .clip(shape)
                .background(c.surfaceHigh)
                .border(0.5.dp, c.stroke, shape),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Text(
                    initials(name),
                    style = Fetch.type.meta.copy(fontSize = (size.value * 0.3f).coerceIn(9f, 22f).let { androidx.compose.ui.unit.TextUnit(it, androidx.compose.ui.unit.TextUnitType.Sp) }),
                    color = c.textSecondary,
                )
            }
        }
        if (presence != null && presence != PresenceStatus.INVISIBLE) {
            PresenceDot(presence, Modifier.align(Alignment.BottomEnd).offset(1.dp, 1.dp), size = (size.value * 0.3f).coerceIn(8f, 14f).dp)
        }
    }
}

fun initials(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(2).uppercase()
        else -> (parts[0].take(1) + parts[1].take(1)).uppercase()
    }
}

/**
 * Presence by shape, not colour: online is solid, idle is a crescent, do-not-disturb
 * is a ring with a bar, offline is an empty ring.
 */
@Composable
fun PresenceDot(status: PresenceStatus, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    val c = Fetch.colors
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2
        drawCircle(c.bg, r)
        val inner = r * 0.68f
        when (status) {
            PresenceStatus.ONLINE -> drawCircle(c.accent, inner)
            PresenceStatus.IDLE -> {
                drawCircle(c.textSecondary, inner)
                drawCircle(c.bg, inner * 0.72f, center = Offset(center.x - inner * 0.42f, center.y - inner * 0.42f))
            }
            PresenceStatus.DND -> {
                drawCircle(c.textSecondary, inner)
                drawRect(c.bg, topLeft = Offset(center.x - inner * 0.55f, center.y - inner * 0.16f), size = androidx.compose.ui.geometry.Size(inner * 1.1f, inner * 0.32f))
            }
            else -> drawCircle(c.textMuted, inner * 0.82f, style = Stroke(width = inner * 0.32f))
        }
    }
}

@Composable
fun FetchButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    secondary: Boolean = false,
    destructive: Boolean = false,
    icon: ImageVector? = null,
    loading: Boolean = false,
) {
    val c = Fetch.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(stiffness = 900f), label = "press")
    val bg = when {
        destructive -> Color.Transparent
        secondary -> c.surfaceHigh
        else -> c.accent
    }
    val fg = when {
        destructive -> c.danger
        secondary -> c.text
        else -> c.onAccent
    }
    Row(
        modifier
            .scale(scale)
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (enabled) bg else c.surfaceHigh)
            .then(if (secondary || destructive) Modifier.border(0.5.dp, if (destructive) c.danger.copy(alpha = 0.5f) else c.stroke, RoundedCornerShape(10.dp)) else Modifier)
            .clickable(interaction, ripple(), enabled = enabled && !loading, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (enabled) fg else c.textMuted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(if (loading) "$text…" else text, style = Fetch.type.bodyStrong, color = if (enabled) fg else c.textMuted)
    }
}

@Composable
fun IconBtn(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Fetch.colors.textSecondary,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = contentDescription, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, tint = if (enabled) tint else Fetch.colors.icon, modifier = Modifier.size(iconSize))
    }
}

/** Single-line or multi-line input with a hairline frame and a quiet label. */
@Composable
fun FetchTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "",
    singleLine: Boolean = true,
    password: Boolean = false,
    mono: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: androidx.compose.ui.text.input.ImeAction = androidx.compose.ui.text.input.ImeAction.Done,
    onDone: () -> Unit = {},
    error: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 6,
) {
    val c = Fetch.colors
    val style: TextStyle = (if (mono) Fetch.type.mono else Fetch.type.body).copy(color = c.text)
    val border by animateColorAsState(if (error != null) c.danger else c.stroke, label = "border")
    Column(modifier) {
        if (label != null) {
            Text(label, style = Fetch.type.label, color = c.textSecondary, modifier = Modifier.padding(bottom = 6.dp))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(c.surface)
                .border(0.5.dp, border, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) Text(placeholder, style = style, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    textStyle = style,
                    singleLine = singleLine,
                    minLines = minLines,
                    maxLines = maxLines,
                    cursorBrush = SolidColor(c.accent),
                    visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
                    keyboardActions = KeyboardActions(onAny = { onDone() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            trailing?.invoke()
        }
        if (error != null) {
            Text(error, style = Fetch.type.small, color = c.danger, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier, inset: Dp = 0.dp) {
    Box(modifier.padding(start = inset).fillMaxWidth().height(0.5.dp).background(Fetch.colors.hairline))
}

/** `// section` label in mono, the one deliberate terminal nod in lists. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: (@Composable RowScope.() -> Unit)? = null) {
    val framed = plated()
    // Framed, the words begin where the frames of the rows below do.
    Row(modifier.fillMaxWidth().padding(start = if (framed) 6.dp else 16.dp, end = if (framed) 6.dp else 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Text("// $text", style = Fetch.type.meta, color = Fetch.colors.textMuted, modifier = Modifier.plate(CircleShape, gap = false).then(if (framed) Modifier.padding(horizontal = 10.dp, vertical = 3.dp) else Modifier))
        }
        if (trailing != null) Row(Modifier.plate(CircleShape, gap = false), verticalAlignment = Alignment.CenterVertically) { trailing() }
    }
}

@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = Fetch.colors
    val bg by animateColorAsState(if (selected) c.text else Color.Transparent, label = "pill")
    val fg by animateColorAsState(if (selected) c.bg else c.textSecondary, label = "pillfg")
    Box(
        modifier
            .clip(CircleShape)
            .background(bg)
            .border(BorderStroke(0.5.dp, if (selected) c.text else c.stroke), CircleShape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
    ) {
        Text(text, style = Fetch.type.label, color = fg)
    }
}

/** Compact switch drawn to match the hairline style. */
@Composable
fun FetchSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = Fetch.colors
    val knob by animateFloatAsState(if (checked) 1f else 0f, spring(dampingRatio = 0.7f, stiffness = 600f), label = "knob")
    val track by animateColorAsState(if (checked) c.accent else c.surfaceHighest, label = "track")
    Box(
        modifier
            .size(36.dp, 20.dp)
            .clip(CircleShape)
            .background(track)
            .border(0.5.dp, if (checked) c.accent else c.stroke, CircleShape)
            .then(if (onCheckedChange != null) Modifier.toggleable(checked, enabled, Role.Switch, onValueChange = onCheckedChange) else Modifier),
    ) {
        Box(
            Modifier
                .padding(3.dp)
                .offset(x = (16 * knob).dp)
                .size(14.dp)
                .clip(CircleShape)
                .background(if (checked) c.onAccent else c.textSecondary),
        )
    }
}

/** A row that is one big switch: tapping the words works as well as tapping the knob. */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    extra: (@Composable () -> Unit)? = null,
) {
    ListRow(title, modifier.toggleable(checked, enabled, Role.Switch, onValueChange = onCheckedChange), subtitle, icon, trailing = {
        Row(Modifier.padding(start = 12.dp).alpha(if (enabled) 1f else 0.45f), verticalAlignment = Alignment.CenterVertically) {
            extra?.invoke()
            FetchSwitch(checked, null)
        }
    })
}

/** A settings-style row: icon, title, optional subtitle, trailing content. */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    destructive: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = Fetch.colors
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (destructive) c.danger else c.textSecondary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Fetch.type.body, color = if (destructive) c.danger else c.text)
            if (subtitle != null) Text(subtitle, style = Fetch.type.small, color = c.textSecondary)
        }
        trailing?.invoke()
    }
}

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.padding(12.dp).plate(gap = false).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = Fetch.type.title, color = Fetch.colors.text)
        Spacer(Modifier.height(6.dp))
        Text(body, style = Fetch.type.small, color = Fetch.colors.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(16.dp))
            action()
        }
    }
}

val ScreenPadding = PaddingValues(horizontal = 16.dp)

/** Reactions one tap away in every chat. Rules that wait for a reaction offer the same ones. */
val QUICK_REACTIONS = listOf("👍", "❤️", "😂", "😮", "😢", "🔥", "👀", "💀")
