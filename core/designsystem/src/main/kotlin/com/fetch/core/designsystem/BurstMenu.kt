package com.fetch.core.designsystem

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.fetch.core.model.CallSide
import com.fetch.core.model.Unfold
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * One control. [on] fills it and rounds it off, [ends] makes it wide and red, [voice] lets its edge move with somebody
 * talking and [key] is what does the same on a keyboard.
 */
class MenuItem(
    val icon: ImageVector, val label: String, val on: Boolean = false, val enabled: Boolean = true, val ends: Boolean = false,
    val voice: Boolean = false, val key: String? = null, val onClick: () -> Unit,
)

/** How tall a [BurstMenu] is, so that a page can leave room for it. */
val BurstHeight: Dp = if (Device.PC) 70.dp else 48.dp

/**
 * A single button that bursts into a row of [items] and swallows them again. It goes to the near end of the row, the
 * rest unfolds to the right of it, or to the left if it sits on the right.
 *
 * [quiet] fades it, for when it lies over a picture. Folded it still tells that we are [muted] or [sharing].
 * Unless it [folds], there is no such button and the items simply stand in a row, from left to right.
 */
@Composable
fun BurstMenu(
    items: List<MenuItem>, open: Boolean, onOpen: (Boolean) -> Unit, side: CallSide, style: Unfold, modifier: Modifier = Modifier,
    quiet: Boolean = false, muted: Boolean = false, sharing: Boolean = false, folds: Boolean = true,
) {
    val c = Fetch.colors
    val motion = LocalMotion.current
    val shown = open || !folds
    val at = remember { Animatable(if (shown) 1f else 0f) }
    LaunchedEffect(shown, folds, motion) {
        val goal = if (shown) 1f else 0f
        // The way back is the same film backwards, only faster.
        if (motion && folds) at.animateTo(goal, tween(((if (open) 620 else 400) * abs(goal - at.value)).roundToInt(), easing = LinearEasing)) else at.snapTo(goal)
    }
    // A row that doesn't fold is there at once, also in the one frame before [at] hears of it.
    fun now(): Float = if (folds) at.value else 1f
    val some by remember(folds) { derivedStateOf { now() > 0f } }
    val still by animateFloatAsState(if (!quiet) 1f else if (shown) 0.5f else 0.4f, tween(if (quiet) 700 else 140), label = "quiet")
    BoxWithConstraints(modifier.fillMaxWidth().height(BurstHeight)) {
        val gap = if (Device.PC) 12.dp else 6.dp
        val wide = 1.4f
        val hubs = if (folds) 1 else 0
        val gaps = gap * (items.size - 1 + hubs)
        val units = hubs + items.sumOf { (if (it.ends) wide else 1f).toDouble() }.toFloat()
        val cell = ((maxWidth - gaps) / units).coerceAtMost(48.dp)
        val all = cell * units + gaps
        val way = if (folds && side == CallSide.RIGHT) -1 else 1
        val start = when (side) { CallSide.LEFT -> 0.dp; CallSide.MIDDLE -> (maxWidth - all) / 2; CallSide.RIGHT -> maxWidth - all }
        val folded = when (side) { CallSide.LEFT -> cell / 2; CallSide.MIDDLE -> maxWidth / 2; CallSide.RIGHT -> maxWidth - cell / 2 }
        val unfolded = if (way > 0) start + cell / 2 else start + all - cell / 2
        val centres = buildList {
            var x = if (folds) unfolded + (cell / 2 + gap) * way else start
            items.forEach { val w = if (it.ends) cell * wide else cell; add(x + w / 2 * way); x += (w + gap) * way }
        }
        val density = LocalDensity.current
        // Read only while drawing and placing, so nothing composes again with every frame.
        fun hub(): Float = with(density) { lerp(folded.toPx(), unfolded.toPx(), smooth((now() / 0.42f).coerceIn(0f, 1f))) }
        fun part(i: Int): Float = ((now() - 0.14f - 0.34f * i / (items.size - 1).coerceAtLeast(1)) / 0.52f).coerceIn(0f, 1f)

        if (some) {
            val glue = c.surfaceHighest
            if (folds) Canvas(Modifier.matchParentSize().graphicsLayer { alpha = still }) {
                val y = cell.toPx() / 2; val r = cell.toPx() / 2
                when (style) {
                    // Whatever comes off stays on a string until it tears.
                    Unfold.DROP -> {
                        var from = hub()
                        centres.forEachIndexed { i, x ->
                            val q = part(i); val to = lerp(hub(), x.toPx(), over(q))
                            val thick = r * 0.86f * (1 - q / 0.86f)
                            if (q > 0f && thick > 0.4f * this.density) {
                                val waist = thick * (1 - 0.55f * q)
                                val mid = (from + to) / 2
                                drawPath(Path().apply {
                                    moveTo(from, y - thick); quadraticTo(mid, y - waist * 0.55f, to, y - thick)
                                    lineTo(to, y + thick); quadraticTo(mid, y + waist * 0.55f, from, y + thick); close()
                                }, glue)
                            }
                            from = to
                        }
                    }
                    Unfold.CRT -> {
                        val line = smooth((at.value / 0.42f).coerceIn(0f, 1f)); val rest = ((at.value - 0.42f) / 0.3f).coerceIn(0f, 1f)
                        val end = lerp(hub(), centres.last().toPx() + way * cell.toPx() * wide / 2, line)
                        if (rest < 1f && line > 0f) {
                            drawLine(c.text.copy(alpha = 0.22f * (1 - rest)), Offset(hub(), y), Offset(end, y), 9 * this.density, StrokeCap.Round)
                            drawLine(c.text.copy(alpha = 1 - rest), Offset(hub(), y), Offset(end, y), 1.6f * this.density, StrokeCap.Round)
                        }
                    }
                    else -> Unit
                }
            }
            items.forEachIndexed { i, item ->
                val w = if (item.ends) cell * wide else cell
                val x = centres[i]
                Box(
                    Modifier.offset { IntOffset((x - w / 2).roundToPx(), 0) }.width(w).graphicsLayer {
                        val q = part(i); val away = hub() - x.toPx()
                        // Names and the moving edge reach over the button; a layer of its own would cut them off.
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        alpha = still * when (style) { Unfold.FAN -> (q * 3).coerceAtMost(1f); Unfold.DROP -> if (q > 0f) 1f else 0f; else -> 1f }
                        when (style) {
                            Unfold.DROP -> {
                                val pull = sin(q * PI).toFloat()
                                translationX = away * (1 - over(q)); scaleX = lerp(0.62f, 1f, q) * (1 + 0.34f * pull); scaleY = lerp(0.62f, 1f, q) * (1 - 0.2f * pull)
                            }
                            // Swings down like a hand of cards.
                            Unfold.FAN -> {
                                val turn = (1 - over(q)) * 100f; val rad = turn * PI.toFloat() / 180
                                translationX = away - away * cos(rad); translationY = -abs(away) * sin(rad); rotationZ = -turn * way
                            }
                            else -> Unit
                        }
                    }.bursts(style, { part(i) }, { hub() - with(density) { x.toPx() } }, i),
                ) { Piece(item, w, cell, enabled = shown) { ((part(i) - 0.8f) / 0.2f).coerceIn(0f, 1f) } }
            }
        }

        if (folds) Box(Modifier.offset { IntOffset((hub() - cell.toPx() / 2).roundToInt(), ((BurstHeight - cell).toPx() * (1 - smooth(at.value))).roundToInt()) }.size(cell)) {
            val state = listOfNotNull("Microphone off".takeIf { muted }, "Sharing your screen".takeIf { sharing }, if (open) "Unfolded" else "Folded").joinToString(", ")
            Box(
                Modifier.matchParentSize().graphicsLayer { alpha = still }.clip(CircleShape).background(c.surface.copy(alpha = 0.92f)).border(0.5.dp, c.strokeStrong, CircleShape)
                    .clickable(role = Role.Button, onClickLabel = if (open) "Fold" else "Unfold") { onOpen(!open) }
                    .semantics { contentDescription = "Call controls"; stateDescription = state }
                    // Three dots, as in the app's mark, that turn into a cross.
                    .drawBehind {
                        val t = smooth((at.value / 0.5f).coerceIn(0f, 1f)); val d = this.density
                        val gone = 5.2f * d * t; val out = 6f * d * (1 - t)
                        val thick = lerp(3.4f, 1.8f, t) * d
                        for (s in intArrayOf(-1, 1)) drawLine(c.text, center + Offset(s * out - gone, -s * gone), center + Offset(s * out + gone, s * gone), thick, StrokeCap.Round)
                        if (t < 1f) drawCircle(c.text, 1.7f * d * (1 - t), center)
                    },
            )
            // Never fades: talking into a dead microphone is worse than a small mark on a picture.
            if (muted) Mark(FetchIcons.MicOff, Modifier.align(Alignment.TopEnd)) { 1 - at.value }
            if (sharing) Mark(FetchIcons.ScreenShare, Modifier.align(Alignment.TopStart)) { 1 - at.value }
        }
    }
}

@Composable
private fun Mark(icon: ImageVector, modifier: Modifier, shown: () -> Float) {
    val c = Fetch.colors
    Box(modifier.offset(y = (-3).dp).graphicsLayer { val s = shown(); alpha = s; scaleX = s; scaleY = s }.size(19.dp).clip(CircleShape).background(c.text), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = c.bg, modifier = Modifier.size(11.dp))
    }
}

@Composable
private fun Piece(item: MenuItem, w: Dp, h: Dp, enabled: Boolean, named: () -> Float) {
    val c = Fetch.colors
    val press = remember { MutableInteractionSource() }
    val down by press.collectIsPressedAsState()
    val can = enabled && item.enabled
    // Off is a soft square, on is round.
    val round by animateFloatAsState(if (down) 0.2f else if (item.on || item.ends) 0.5f else 0.32f, spring(dampingRatio = 0.55f, stiffness = 420f), label = "round")
    val fill by animateColorAsState(if (item.ends) c.danger else if (item.on) c.text else c.surface.copy(alpha = 0.92f), tween(180), label = "fill")
    val ink by animateColorAsState(if (item.ends) Color.White else if (!item.enabled) c.icon else if (item.on) c.bg else c.text, tween(180), label = "ink")
    val shape = RoundedCornerShape(h * round.coerceIn(0f, 0.5f))
    Box(Modifier.width(w)) {
        Box(
            Modifier.size(w, h).then(if (item.voice) Modifier.voice(c.text, round) else Modifier).clip(shape).background(fill)
                .then(if (item.ends || item.on) Modifier else Modifier.border(0.5.dp, c.strokeStrong, shape))
                .clickable(press, androidx.compose.foundation.LocalIndication.current, enabled = can, role = Role.Button, onClickLabel = item.label, onClick = item.onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(item.icon, item.label, tint = ink, modifier = Modifier.size(h * 0.42f)) }
        if (Device.PC) Row(Modifier.align(Alignment.TopCenter).padding(top = h + 6.dp).wrapContentWidth(unbounded = true).graphicsLayer { alpha = named() }) {
            Text(item.label, style = Fetch.type.label, color = if (item.enabled) c.text else c.textMuted, maxLines = 1, softWrap = false)
            if (item.key != null) Text(" ${item.key}", style = Fetch.type.meta, color = c.textMuted, maxLines = 1, softWrap = false)
        }
    }
}

/** An edge that shivers around the button while somebody talks. */
@Composable
private fun Modifier.voice(colour: Color, round: Float): Modifier {
    val now = rememberSlowTicker()
    return drawBehind {
        val t = now.value / 1000f; val r = size.height / 2; val d = density
        repeat(2) { ring ->
            val path = Path()
            repeat(49) { k ->
                val a = k / 48f * 2 * PI.toFloat()
                // Between a circle and a soft square, as the button itself is.
                val square = 1 / (abs(cos(a)).let { it * it * it * it } + abs(sin(a)).let { it * it * it * it }).let { Math.pow(it.toDouble(), 0.25).toFloat() }
                val far = r * lerp(1 + (square - 1) * 0.72f, 1f, ((round - 0.32f) / 0.18f).coerceIn(0f, 1f)) + d * (3f + ring * 2.6f + 1.9f * sin(3 * a + t * 7 + ring) * sin(5 * a - t * 5.3f + ring * 2))
                val o = center + Offset(far * cos(a), far * sin(a))
                if (k == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
            }
            drawPath(path, colour.copy(alpha = if (ring == 0) 0.75f else 0.3f), style = androidx.compose.ui.graphics.drawscope.Stroke(d))
        }
    }
}

/** The styles that take a control apart instead of only moving it. */
private fun Modifier.bursts(style: Unfold, part: () -> Float, away: () -> Float, i: Int): Modifier = when (style) {
    Unfold.GLITCH -> drawWithContent {
        val q = part(); val d = density
        if (q >= 1f) drawContent()
        else if (q > 0f) {
            val step = (q * 13).toInt() + i * 40; val strips = 7
            repeat(strips) { s ->
                if (noise(step, s) > q * 1.5f + 0.1f) return@repeat
                val tall = size.height / strips; val top = s * tall
                val slip = (noise(step + 7, s) - 0.5f) * 70 * d * (1 - q)
                clipRect(-size.width * 3, top, size.width * 4, top + tall) { withTransform({ translate(slip, 0f) }) { this@drawWithContent.drawContent() } }
                val bar = tall * (0.18f + 0.3f * noise(step, s + 20)); val long = size.width * (0.3f + 0.7f * noise(step, s + 30)) * (1 - q * 0.6f)
                drawRect(Color(0xFFFF2A6D).copy(alpha = 0.85f * (1 - q)), Offset(slip - 5 * d, top), Size(long, bar))
                drawRect(Color(0xFF00F0FF).copy(alpha = 0.85f * (1 - q)), Offset(slip + size.width - long + 5 * d, top + tall - bar), Size(long, bar))
            }
        }
    }
    Unfold.SHATTER -> drawWithContent {
        val q = part()
        if (q >= 1f) drawContent()
        else if (q > 0f) {
            val e = 1 - (1 - q) * (1 - q) * (1 - q); val shards = 7; val far = size.width + size.height
            val heart = center + Offset((noise(i, 3) - 0.5f) * size.width * 0.4f, (noise(i, 4) - 0.5f) * size.height * 0.3f)
            repeat(shards) { s ->
                val a = (s + 0.5f * noise(i, s)) / shards * 2 * PI.toFloat(); val b = (s + 1 + 0.5f * noise(i, (s + 1) % shards)) / shards * 2 * PI.toFloat()
                val wedge = Path().apply { moveTo(heart.x, heart.y); lineTo(heart.x + far * cos(a), heart.y + far * sin(a)); lineTo(heart.x + far * cos(b), heart.y + far * sin(b)); close() }
                val apart = sin(e * PI).toFloat() * density
                withTransform({
                    translate(away() * (1 - e) + (noise(i, s + 40) - 0.5f) * 90 * apart, (noise(i, s + 50) - 0.62f) * 110 * apart)
                    rotate((noise(i, s + 60) - 0.5f) * 420 * (1 - e), heart)
                }) { clipPath(wedge) { this@drawWithContent.drawContent() } }
            }
        }
    }
    // The line of light opens into a picture.
    Unfold.CRT -> drawWithContent {
        val q = ((part() - 0.35f) / 0.65f).coerceIn(0f, 1f)
        if (q >= 1f) drawContent()
        else if (q > 0f) {
            val tall = size.height * smooth(q) / 2
            clipRect(-size.width, center.y - tall, size.width * 2, center.y + tall) {
                this@drawWithContent.drawContent()
                var y = 0f; while (y < size.height) { drawRect(Color.Black.copy(alpha = 0.5f * (1 - q)), Offset(0f, y), Size(size.width, density)); y += 3 * density }
            }
        }
    }
    else -> this
}

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun smooth(t: Float) = t * t * (3 - 2 * t)
/** Goes a little too far and comes back. */
private fun over(t: Float): Float { val u = t - 1; return 1 + 2.2f * u * u * u + 1.2f * u * u }
