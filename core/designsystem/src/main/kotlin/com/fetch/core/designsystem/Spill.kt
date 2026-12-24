package com.fetch.core.designsystem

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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot

/** What a banner reaches out with, and where the banner is. */
internal class Reach(val scene: BannerScene, val a: Color?, val b: Color?, val now: State<Long>, val banner: Size)

/** Lets a banner's creature leave the scrolling part of a page: horns go behind the title above it. */
class Spill internal constructor() {
    internal var reach by mutableStateOf<Reach?>(null)
    internal var at by mutableStateOf(Offset.Zero)
    internal var host by mutableStateOf(Offset.Zero)
    /** The part that scrolls. In there the header draws for itself. */
    internal var page by mutableStateOf(Rect.Zero)
    /** Something is behind the title now, so the bar must not cover it. */
    val on: Boolean get() = reach != null
}

val LocalSpill = staticCompositionLocalOf<Spill?> { null }

/** Goes around a page with a [ProfileHeader] in it. Mark the scrolling part with [spills]. */
@Composable
fun SpillHost(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val s = remember { Spill() }
    val c = Fetch.colors
    CompositionLocalProvider(LocalSpill provides s) {
        Box(modifier.onGloballyPositioned { s.host = it.positionInRoot() }) {
            // Before the page, so it never lies over a word or takes a tap.
            if (s.on) Canvas(Modifier.matchParentSize().graphicsLayer()) {
                val r = s.reach ?: return@Canvas
                val page = s.page.translate(-s.host)
                clipRect(0f, 0f, size.width, size.height) {
                    clipRect(page.left, page.top, page.right, page.bottom, ClipOp.Difference) {
                        translate(s.at.x - s.host.x, s.at.y - s.host.y) { bannerScene(r.scene, r.banner, r.a, r.b, c.bg, r.now.value, inside = false) }
                    }
                }
            }
            content()
        }
    }
}

/** The scrolling part of a [SpillHost]. Goes before the scroll itself. */
@Composable
fun Modifier.spills(): Modifier { val s = LocalSpill.current ?: return this; return clipToBounds().onGloballyPositioned { s.page = it.boundsInRoot() } }
