package com.fetch.core.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import kotlin.math.exp

/** A tap that still travels through the scene. */
internal class Touch(val at: Offset, val born: Double)

/**
 * What moves behind the app. There is one for the whole window, with one clock: each screen paints its own piece of
 * it, so they fit together and one screen can slide over another without a seam.
 */
@Stable
class SceneState internal constructor() {
    internal var preset by mutableStateOf(Preset.NONE)
    internal var strength by mutableFloatStateOf(1f)
    internal var tinted by mutableStateOf(false)
    /** How much a [plate] hides, from 0 to 1. */
    internal var plate by mutableFloatStateOf(0.85f)
    internal var size by mutableStateOf(Size.Zero)
    internal var origin by mutableStateOf(Offset.Zero)
    /** Seconds as the scene counts them, and as a watch does. */
    internal var time by mutableDoubleStateOf(37.9)
    internal var watch by mutableDoubleStateOf(0.0)
    /** How far lists were scrolled, following softly. */
    internal var drift by mutableFloatStateOf(0f)
    internal var scrolled = 0f
    /** The mouse, away from the middle, from -1 to 1. */
    internal var lean by mutableStateOf(Offset.Zero)
    internal var pointer = Offset.Zero
    internal var touches by mutableStateOf(emptyList<Touch>())
    /** How many places show something that moves. Without any the clock rests, so the plain background costs nothing. */
    internal var shown by mutableIntStateOf(0)
}

val LocalScene = staticCompositionLocalOf<SceneState?> { null }

/**
 * Runs the scene for everything inside. [running] is false whenever nobody could see it or the battery is being saved;
 * the scene then stands still but stays drawn.
 */
@Composable
fun SceneHost(key: String, strength: Int, speed: Int, tinted: Boolean, plate: Int, running: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    fun set(s: SceneState) {
        s.preset = Preset.entries.firstOrNull { it.key == key && it.alive } ?: Preset.NONE
        s.strength = strength / 100f
        s.tinted = tinted
        s.plate = plate / 100f
    }
    // Known from the first moment: the frames around text depend on it, and they take up room.
    val s = remember { SceneState().also(::set) }
    SideEffect { set(s) }
    val moving = running && speed > 0 && s.shown > 0
    LaunchedEffect(moving, speed) {
        if (!moving) { s.touches = emptyList(); return@LaunchedEffect }
        var last = withFrameNanos { it }
        while (true) {
            beat(last / 1_000_000)
            withFrameNanos { now ->
                // After a break it goes on from where it stood instead of jumping ahead.
                val by = ((now - last) / 1e9).coerceIn(0.0, 0.1)
                last = now
                s.time += by * speed / 100
                s.watch += by
                val soft = (1 - exp(-by * 7)).toFloat()
                if (s.drift != s.scrolled) s.drift += (s.scrolled - s.drift) * soft
                if (s.lean != s.pointer) s.lean += (s.pointer - s.lean) * (soft * 0.4f)
                if (s.touches.isNotEmpty() && s.watch - s.touches.first().born > Waves.LAST) s.touches = s.touches.drop(1)
            }
        }
    }
    val scroll = remember(s) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset { s.scrolled += consumed.y; return Offset.Zero }
        }
    }
    val watching = Modifier.pointerInput(moving) {
        if (moving) awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val at = e.changes.firstOrNull()?.position ?: continue
                if (e.type == PointerEventType.Press) s.touches = (s.touches + Touch(at, s.watch)).takeLast(3)
                if (e.type == PointerEventType.Move && !e.changes.first().pressed && size.width > 0) s.pointer = Offset(at.x / size.width * 2 - 1, at.y / size.height * 2 - 1)
            }
        }
    }
    CompositionLocalProvider(LocalScene provides s) {
        Box(modifier.onSizeChanged { s.size = it.toSize() }.onGloballyPositioned { s.origin = it.positionInRoot() }.then(watching).nestedScroll(scroll)) { content() }
    }
}

/**
 * The app's background with its piece of the scene, for whatever covers a whole column or screen.
 * [quiet] is for pages full of text. [scene] and [tint] are for chats and servers with one of their own;
 * [small] squeezes a whole scene into a tile. [full] draws it as strong as it gets, whatever the strength in Appearance.
 */
fun Modifier.scenery(quiet: Boolean = false, scene: Preset? = null, tint: Color? = null, small: Boolean = false, full: Boolean = false): Modifier = composed {
    val c = Fetch.colors
    val s = LocalScene.current ?: remember { SceneState() }
    var at by remember { mutableStateOf(Offset.Zero) }
    val kit = remember { SceneKit() }
    val moves = (scene ?: s.preset).alive
    DisposableEffect(s, moves) { if (moves) s.shown++; onDispose { if (moves) s.shown-- } }
    // The outer layer keeps each tick from redrawing what is around, the inner one from redrawing what is on top.
    Modifier.onGloballyPositioned { if (!small) at = it.positionInRoot() }.graphicsLayer().drawBehind {
        drawRect(c.bg)
        val what = scene ?: s.preset
        if (what == Preset.NONE) return@drawBehind
        val ink = tint ?: if (s.tinted && scene == null) c.accent else null
        val power = (if (small || full) 1.1f else s.strength) * if (quiet) 0.55f else 1f
        clipRect {
            if (small) {
                val by = 0.42f
                scale(by, Offset.Zero) { with(kit) { scene(what, size / by, s, c, ink, power, still = true) } }
            } else {
                val world = if (s.size.width > 0) s.size else size
                translate(s.origin.x - at.x, s.origin.y - at.y) { with(kit) { scene(what, world, s, c, ink, power, still = false) } }
            }
        }
    }.graphicsLayer()
}
