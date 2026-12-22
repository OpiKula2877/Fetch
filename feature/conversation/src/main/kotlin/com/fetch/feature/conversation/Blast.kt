package com.fetch.feature.conversation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.fetch.core.common.Synth
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.Sfx
import com.fetch.core.designsystem.Time
import com.fetch.core.designsystem.rememberPuffs
import com.fetch.core.designsystem.rememberTicker
import com.fetch.core.protocol.Blasts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay

/** Everything a nuke does to the screen, and up to when messages are blown away. */
@Stable
class BlastScene {
    /** -1 until known. */
    var gone by mutableLongStateOf(-1L)
    var red by mutableFloatStateOf(0f)
    var white by mutableFloatStateOf(0f)
    /** How hard the chat shakes, 0 to 1. */
    var shake by mutableFloatStateOf(0f)
    /** 0 to 1 while time runs backwards, else -1. */
    var rewind by mutableFloatStateOf(-1f)
    var rewindTo by mutableLongStateOf(0L)
    /** Counts down whole seconds before the blast, else 0. */
    var count by mutableIntStateOf(0)
}

private const val WARNING = 3_000L

/** Runs the show. Whoever wasn't looking when it went off finds only smoke. */
@Composable
fun rememberBlastScene(blasts: List<Blasts.Nuke>?, flash: Boolean): BlastScene {
    val scene = remember { BlastScene() }
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val life = LocalLifecycleOwner.current.lifecycle
    val bright by rememberUpdatedState(flash)
    LaunchedEffect(blasts) {
        blasts ?: return@LaunchedEffect
        fun looking() = life.currentState.isAtLeast(Lifecycle.State.RESUMED)
        val settled = Blasts.gone(blasts, System.currentTimeMillis())
        val before = scene.gone
        if (before > settled && looking()) {
            scene.rewindTo = before
            Sfx.play(context, Synth.rewind(), Synth.RATE)
            try {
                val start = withFrameMillis { it }
                while (true) {
                    val t = (withFrameMillis { it } - start) / 1_900f
                    if (t >= 1) break
                    scene.rewind = t
                    if (t > 0.42f) scene.gone = settled
                    scene.white = if (!bright) 0f else ((1 - kotlin.math.abs(t - 0.42f) / 0.16f).coerceIn(0f, 1f)) * 0.92f
                }
            } finally {
                scene.rewind = -1f; scene.white = 0f; scene.gone = settled
            }
        }
        scene.gone = settled
        while (true) {
            val next = blasts.filter { it.ticking(System.currentTimeMillis()) }.minByOrNull { it.at } ?: break
            delay((next.at - System.currentTimeMillis() - WARNING).coerceAtLeast(0))
            if (!looking()) {
                delay((next.at - System.currentTimeMillis()).coerceAtLeast(0))
                scene.gone = next.at
                continue
            }
            val alarm = Sfx.play(context, Synth.alarm(), Synth.RATE)
            try {
                while (true) {
                    withFrameMillis { }
                    val left = next.at - System.currentTimeMillis()
                    if (left <= 0) break
                    val n = ((left + 999) / 1000).toInt()
                    if (n != scene.count) { scene.count = n; haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                    // One slow pulse a second: strong enough to alarm, slow enough not to harm.
                    val phase = 1 - (left % 1000) / 1000f
                    scene.red = sin(phase * PI).toFloat() * if (bright) 0.62f else 0.22f
                    scene.shake = 0.12f * (4 - n) / 3
                }
            } finally {
                scene.red = 0f; scene.count = 0; scene.shake = 0f
                Sfx.stop(alarm)
            }
            // Woken much too late: the moment is gone.
            if (!looking() || System.currentTimeMillis() - next.at > 1_500) { scene.gone = next.at; continue }
            Sfx.play(context, Synth.blast(), Synth.RATE)
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            try {
                val start = withFrameMillis { it }
                while (true) {
                    val t = withFrameMillis { it } - start
                    if (bright) scene.white = if (t < 1_000) 1f else (1 - (t - 1_000) / 3_000f).coerceAtLeast(0f).let { it * it * (3 - 2 * it) }
                    if (t > 350) scene.gone = next.at
                    scene.shake = (1 - t / 2_600f).coerceAtLeast(0f)
                    if (t > 4_000) break
                }
            } finally {
                scene.white = 0f; scene.shake = 0f; scene.gone = next.at
            }
        }
    }
    return scene
}

/** Red alarm, white flash and running-back clock, over everything. */
@Composable
fun BlastLayer(scene: BlastScene, modifier: Modifier = Modifier) {
    val c = Fetch.colors
    if (scene.red > 0 || scene.count > 0) Box(modifier.testTag("alarm"), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color(0xFFE00012).copy(alpha = scene.red * 0.45f))
            drawRect(Brush.radialGradient(listOf(Color.Transparent, Color(0xFFFF1020).copy(alpha = scene.red)), radius = size.maxDimension * 0.62f))
        }
        if (scene.count > 0) Text("${scene.count}", style = Fetch.type.display.copy(fontSize = Fetch.type.display.fontSize * 5f, lineHeight = Fetch.type.display.lineHeight * 5f), color = Color.White.copy(alpha = 0.35f + scene.red))
    }
    if (scene.rewind >= 0) Box(modifier.testTag("rewind"), contentAlignment = Alignment.Center) {
        val t = scene.rewind
        Canvas(Modifier.fillMaxSize()) {
            val r = Random((t * 60).toInt())
            val strength = 1 - kotlin.math.abs(t - 0.45f) * 1.7f
            // Lines of a tape running back.
            repeat(22) {
                val y = ((r.nextFloat() - t * 3) % 1f + 1f) % 1f * size.height
                drawRect(Color.White.copy(alpha = r.nextFloat() * 0.16f * strength.coerceAtLeast(0f)), Offset(0f, y), Size(size.width, (1 + r.nextInt(14)).dp.toPx() * 0.4f))
            }
            drawRect(Color(0xFF00F0FF).copy(alpha = 0.05f * strength.coerceAtLeast(0f)))
        }
        val shown = scene.rewindTo - ((1 - t) * -4_000 + t * t * 86_400_000).toLong()
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("◂◂", style = Fetch.type.title, color = c.text.copy(alpha = (1 - t).coerceIn(0f, 1f)))
            Text(CLOCK.format(Date(shown)), style = Fetch.type.wordmark, color = c.text.copy(alpha = (1.2f - t).coerceIn(0f, 1f)))
        }
    }
    if (scene.white > 0) Box(modifier.background(Color.White.copy(alpha = scene.white.coerceIn(0f, 1f))).testTag("flash"))
}

private val CLOCK = SimpleDateFormat("HH:mm:ss", Locale.ROOT)

/** Messages stood here. Only the way back is left; the black and the smoke lie behind the whole chat. */
@Composable
fun Aftermath(at: Long, canSweep: Boolean, onSweep: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().semantics { contentDescription = "Blown up. Everything before ${Time.clock(at)} is gone from sight." }.testTag("aftermath")) {
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("<NUKE> · ${Time.day(at).lowercase()} ${Time.clock(at)}", style = Fetch.type.meta, color = Color.White.copy(alpha = 0.55f))
            if (canSweep) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "<SWEEP_TIME>", style = Fetch.type.mono, color = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).border(0.5.dp, Color.White.copy(alpha = 0.28f), CircleShape).clickable(onClickLabel = "Turn back time", onClick = onSweep).padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
}

private class Puff(val x: Float, val spread: Float, val period: Float, val phase: Float, val turn: Float, val spin: Float, val from: Float, val to: Float, val rise: Float, val art: Int, val dense: Float)

/** The burnt chat: black everywhere, smoke crawling up. [thin] once new messages have to stay readable. */
@Composable
fun Smoke(at: Long, thin: Boolean, modifier: Modifier = Modifier) {
    val now by rememberTicker(true)
    val art = rememberPuffs()
    val puffs = remember(at) {
        val r = Random(at)
        // A few places keep burning, the rest of the floor only fumes.
        val fires = List(3) { 0.15f + 0.35f * it + (r.nextFloat() - 0.5f) * 0.2f }
        List(46) { i ->
            val plume = i % 4 != 0
            Puff(
                x = if (plume) fires[i % 3] + (r.nextFloat() - 0.5f) * 0.08f else r.nextFloat(),
                spread = (r.nextFloat() - 0.35f) * 0.5f, period = 9_000f + r.nextFloat() * 9_000f, phase = r.nextFloat(), turn = r.nextFloat() * 360f, spin = (r.nextFloat() - 0.5f) * 70f,
                from = if (plume) 0.16f else 0.5f, to = 0.75f + r.nextFloat() * 0.65f, rise = if (plume) 0.8f + r.nextFloat() * 0.35f else 0.3f + r.nextFloat() * 0.25f, art = i % 4, dense = if (plume) 0.34f else 0.26f,
            )
        }
    }
    val strength by animateFloatAsState(if (thin) 0.45f else 1f, tween(900), label = "smoke")
    Canvas(modifier.background(Color.Black).clipToBounds().testTag("smoke")) {
        if (art.isEmpty()) return@Canvas
        val w = size.width
        val h = size.height
        puffs.forEachIndexed { i, p ->
            val life = (now / p.period + p.phase) % 1f
            // Quick off the ground, slower and wider the higher it gets.
            val up = 1 - (1 - life) * (1 - life) * (0.45f + 0.55f * (1 - life))
            val side = w * (p.from + (p.to - p.from) * up)
            val x = w * (p.x + p.spread * up * up + 0.045f * sin(now / 2_300f + i * 1.7f) * up)
            val y = h * (1.02f - p.rise * up)
            val alpha = p.dense * strength * (life / 0.12f).coerceAtMost(1f) * (1 - life) * (1 - life * 0.3f)
            if (alpha < 0.004f) return@forEachIndexed
            rotate(p.turn + p.spin * life, Offset(x, y)) {
                drawImage(art[p.art], dstOffset = IntOffset((x - side / 2).toInt(), (y - side / 2).toInt()), dstSize = IntSize(side.toInt(), side.toInt()), alpha = alpha, filterQuality = FilterQuality.Low)
            }
        }
    }
}
