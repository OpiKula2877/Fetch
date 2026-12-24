package com.fetch.core.designsystem

import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot

/** A banner with something in it that is too big for it, and where on the page it is. */
internal class Reach(val scene: BannerScene, val a: Color?, val b: Color?, val now: State<Long>, val banner: Size, /** Somebody's own picture in the banner. */ val photo: ImageBitmap?)

/**
 * Lets a banner go on where the scrolling part of a page ends: up behind the title, to the very top. The whole scene
 * is drawn here, once, instead of a part on the page and a part above it that would meet at an edge.
 */
class Spill internal constructor() {
    internal var reach by mutableStateOf<Reach?>(null)
    internal var at by mutableStateOf(Offset.Zero)
    internal var host by mutableStateOf(Offset.Zero)
    /** The part that scrolls. */
    internal var page by mutableStateOf(Rect.Zero)
    /** The banner is behind the title now, so the bar must not cover it. */
    val on: Boolean by derivedStateOf { reach?.let { at.y + it.banner.height * 0.75f > page.top } == true }
}

val LocalSpill = staticCompositionLocalOf<Spill?> { null }

/** The page is a column in the middle of a wide window. A banner melts away at its sides there, instead of being cut. */
val LocalOpenSides = staticCompositionLocalOf { false }

/** Takes away what was drawn so far towards the left and the right edge. Needs a layer of its own. */
internal fun DrawScope.fadeSides() = drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.16f to Color.Black, 0.84f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)

/** Goes around a page with a [ProfileHeader] in it. Mark the scrolling part with [spills]. */
@Composable
fun SpillHost(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val s = remember { Spill() }
    val c = Fetch.colors
    val open = LocalOpenSides.current
    CompositionLocalProvider(LocalSpill provides s) {
        Box(modifier.onGloballyPositioned { s.host = it.positionInRoot() }) {
            // Before the page, so it never lies over a word or takes a tap.
            if (s.reach != null) Box(Modifier.matchParentSize().clipToBounds().then(if (!open) Modifier else Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); fadeSides() })) {
                // Scrolling only moves this layer. It is drawn again when the scene itself moves.
                Canvas(Modifier.matchParentSize().graphicsLayer {
                    val at = s.at - s.host
                    translationX = at.x; translationY = at.y
                    // Scrolled away, with everything that hangs from it.
                    alpha = if (at.y + (s.reach?.banner?.height ?: 0f) * 2.4f < 0) 0f else 1f
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }) {
                    val r = s.reach ?: return@Canvas
                    filling(r, s.page.top - s.host.y, c.bg)
                    bannerScene(r.scene, r.banner, r.a, r.b, c.bg, r.now.value, inside = false)
                }
                // The title stays easy to read, and the shade ends before anybody could see where.
                Canvas(Modifier.matchParentSize().graphicsLayer()) {
                    val bar = s.page.top - s.host.y
                    if (bar > 0) drawRect(Brush.verticalGradient(0f to c.bg.copy(alpha = 0.7f), 0.55f to c.bg.copy(alpha = 0.45f), 1f to Color.Transparent, endY = bar), size = Size(size.width, bar))
                }
            }
            content()
        }
    }
}

/** What stands behind the creature, [above] pixels over the banner too, melting into the page below. */
private fun DrawScope.filling(r: Reach, above: Float, bg: Color) {
    val w = r.banner.width; val h = r.banner.height
    val all = Rect(0f, -above, w, h)
    val canvas = drawContext.canvas
    canvas.saveLayer(all, Paint())
    if (r.photo != null) {
        // A photo ends where it ends. Its mirror image fades out behind the title.
        val by = maxOf(w / r.photo.width, h / r.photo.height)
        val part = IntSize((w / by).toInt().coerceAtMost(r.photo.width), (h / by).toInt().coerceAtMost(r.photo.height))
        val from = IntOffset((r.photo.width - part.width) / 2, (r.photo.height - part.height) / 2)
        val to = IntSize(w.toInt(), h.toInt())
        drawImage(r.photo, from, part, IntOffset.Zero, to)
        if (above > 0) scale(1f, -1f, Offset.Zero) { drawImage(r.photo, from, part, IntOffset.Zero, to) }
        if (above > 0) drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), -above, 0f), all.topLeft, all.size, blendMode = BlendMode.DstIn)
    } else bannerScene(r.scene, r.banner, r.a, r.b, bg, r.now.value, inside = true, above = above)
    drawRect(Brush.verticalGradient(0f to Color.Black, 0.45f to Color.Black.copy(alpha = 0.8f), 1f to Color.Transparent, startY = 0f, endY = h), all.topLeft, all.size, blendMode = BlendMode.DstIn)
    canvas.restore()
}

/** For what scrolls up to the title over a banner that goes on behind it: it runs out there instead of being cut. Needs a layer of its own. */
internal fun Modifier.dimsUnderTitle(s: Spill) = drawWithContent {
    drawContent()
    val edge = s.page.top - s.at.y
    if (edge > 0) drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), edge, edge + 40.dp.toPx()), blendMode = BlendMode.DstIn)
}

/** The scrolling part of a [SpillHost]. Goes before the scroll itself. */
@Composable
fun Modifier.spills(): Modifier { val s = LocalSpill.current ?: return this; return clipToBounds().onGloballyPositioned { s.page = it.boundsInRoot() } }
