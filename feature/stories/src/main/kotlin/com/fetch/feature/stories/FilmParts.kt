package com.fetch.feature.stories

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fetch.core.data.FilmFile
import com.fetch.core.data.Films
import com.fetch.core.designsystem.Fetch
import com.fetch.core.protocol.Body
import com.fetch.feature.conversation.Film
import com.fetch.feature.conversation.FilmState
import kotlin.math.abs

/** A film that is being worked with, and what it is doing. */
internal class Running(val file: java.io.File, val state: FilmState = FilmState())

/**
 * A film where a story has it: its middle at [x], [y] and [wide] to [tall] large, measured like everything on a story.
 * [base]: how much larger than usual it is already. It is laid out without that, so that pulling it larger costs nothing.
 */
@Composable
internal fun Lying(file: java.io.File, state: FilmState, x: Float, y: Float, wide: Float, tall: Float, turn: Float, tint: FloatArray?, base: Float = 1f, loop: Boolean = true, onEnd: () -> Unit = {}) =
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val one = maxWidth / WIDE
        Film(
            file, state,
            Modifier.graphicsLayer {
                val k = one.toPx(); translationX = (x - WIDE / 2) * k; translationY = (y - TALL / 2) * k
                scaleX = base; scaleY = base; rotationZ = turn
            }.requiredSize(one * (wide / base), one * (tall / base)),
            loop = loop, tint = tint, onEnd = onEnd,
        )
    }

private const val PIECES = 9

/** Which part of a film goes along. */
@Composable
internal fun CutPanel(film: FilmFile, bench: Workbench, vm: StoriesViewModel, at: () -> Float) {
    val c = Fetch.colors
    val d by rememberUpdatedState(bench.draft)
    val pieces = remember(film) { mutableStateMapOf<Int, ImageBitmap>() }
    LaunchedEffect(film) { vm.frames(film, List(PIECES) { film.ms * (2 * it + 1) / (2 * PIECES) }) { i, p -> pieces[i] = p } }
    Column(Modifier.padding(horizontal = EDGE).testTag("cut_panel"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${seconds(d.from)} to ${seconds(d.from + d.ms)}", style = Fetch.type.meta, color = c.textSecondary, modifier = Modifier.weight(1f))
            Text(seconds(d.ms), style = Fetch.type.meta, color = c.text)
        }
        Box(Modifier.fillMaxWidth().height(62.dp)) {
            Row(Modifier.fillMaxSize().padding(horizontal = GRIP, vertical = 3.dp).clip(RoundedCornerShape(6.dp)).background(c.surfaceHighest)) {
                repeat(PIECES) { i -> Canvas(Modifier.weight(1f).height(56.dp).clipToBounds()) { pieces[i]?.let { fitted(it, Rect(Offset.Zero, size)) } } }
            }
            // The right end lies where Android would take a drag for going back.
            Canvas(Modifier.fillMaxSize().systemGestureExclusion().testTag("cut_strip").semantics { contentDescription = "Part of the video" }.pointerInput(film) {
                val grip = GRIP.toPx()
                fun ms(px: Float) = (px / (size.width - 2 * grip) * film.ms).toLong()
                awaitEachGesture {
                    val down = awaitFirstDown(); down.consume()
                    val one = (size.width - 2 * grip) / film.ms
                    val left = grip + d.from * one; val right = grip + (d.from + d.ms) * one
                    val step = bench.gesture()
                    val from = d.from; val to = d.from + d.ms; val x = down.position.x
                    // Close to an end one means the end, in between all of it.
                    val near = grip * 1.6f
                    val which = when { abs(x - left) <= abs(x - right) && x < left + near -> -1; x > right - near -> 1; else -> 0 }
                    horizontalDrag(down.id) { ch ->
                        ch.consume()
                        val by = ms(ch.position.x - x)
                        bench.change(step) { now ->
                            when (which) {
                                -1 -> { val f = (from + by).coerceIn(maxOf(0L, to - Body.Story.MAX_FILM_MS), to - Films.SHORTEST); now.copy(from = f, ms = to - f) }
                                1 -> now.copy(ms = (to + by).coerceIn(from + Films.SHORTEST, minOf(film.ms, from + Body.Story.MAX_FILM_MS)) - from)
                                else -> now.copy(from = (from + by).coerceIn(0L, film.ms - now.ms))
                            }
                        }
                    }
                }
            }) {
                val grip = GRIP.toPx(); val one = (size.width - 2 * grip) / film.ms
                val left = d.from * one; val right = 2 * grip + (d.from + d.ms) * one
                val shade = Color.Black.copy(alpha = 0.62f); val edge = 3.dp.toPx()
                if (left > 0) drawRect(shade, Offset(grip, edge), Size(left, size.height - 2 * edge))
                if (right < size.width) drawRect(shade, Offset(right - grip, edge), Size(size.width - right, size.height - 2 * edge))
                drawRoundRect(c.text, Offset(left + edge / 2, edge / 2), Size(right - left - edge, size.height - edge), CornerRadius(8.dp.toPx()), style = Stroke(edge))
                for (x in floatArrayOf(left, right - grip)) {
                    drawRoundRect(c.text, Offset(x, 0f), Size(grip, size.height), CornerRadius(8.dp.toPx()))
                    drawRoundRect(c.bg, Offset(x + grip / 2 - edge / 4, size.height * 0.36f), Size(edge / 2, size.height * 0.28f), CornerRadius(edge))
                }
                val now = grip + at().coerceIn(0f, 1f) * film.ms * one
                if (now in left + grip..right - grip) drawRect(Color.White, Offset(now - edge / 4, edge), Size(edge / 2, size.height - 2 * edge))
            }
        }
        if (film.ms > Body.Story.MAX_FILM_MS) Text("A story shows up to a minute. Drag the part you want.", style = Fetch.type.small, color = c.textMuted)
    }
}

private val GRIP = 14.dp
private fun seconds(ms: Long) = "%d:%04.1f".format(java.util.Locale.ENGLISH, ms / 60_000, ms % 60_000 / 1000f)
