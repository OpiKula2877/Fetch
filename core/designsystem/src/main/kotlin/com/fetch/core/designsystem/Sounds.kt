package com.fetch.core.designsystem

import android.media.AudioTrack
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** One short sound to press. */
data class SoundItem(val id: String, val name: String, val durationMs: Long = 0)

/** A server keeps its sounds under plain keys like `air_horn`. */
fun sharedSound(key: String) = SoundItem(key, key.replace('_', ' ').replaceFirstChar { it.uppercase() })

fun soundLength(ms: Long): String = "%.1f s".format(java.util.Locale.ROOT, ms / 1000f)

/** A board of sounds, three in a row. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SoundPads(items: List<SoundItem>, onTap: (SoundItem) -> Unit, modifier: Modifier = Modifier, onHold: ((SoundItem) -> Unit)? = null) {
    val c = Fetch.colors
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { s ->
                    // Lights up for as long as it sounds.
                    var lit by remember(s.id) { mutableStateOf(0) }
                    LaunchedEffect(lit) { if (lit > 0) { delay(s.durationMs.coerceIn(300, 5_000)); lit = 0 } }
                    val shape = RoundedCornerShape(14.dp)
                    Column(
                        Modifier.weight(1f).height(66.dp).clip(shape).background(if (lit > 0) c.surfaceHighest else c.surfaceHigh).border(if (lit > 0) 1.dp else 0.5.dp, if (lit > 0) c.text else c.stroke, shape)
                            .combinedClickable(role = Role.Button, onLongClick = onHold?.let { { it(s) } }) { lit++; onTap(s) }.rightClick(onHold?.let { { it(s) } }).padding(10.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(FetchIcons.Volume, null, tint = if (lit > 0) c.text else c.textMuted, modifier = Modifier.size(12.dp))
                            if (s.durationMs > 0) { Spacer(Modifier.width(5.dp)); Text(soundLength(s.durationMs), style = Fetch.type.meta, color = c.textMuted) }
                        }
                        Text(s.name, style = Fetch.type.small, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

const val LONGEST_SOUND = 5_000L

/** Picks a sound file from the phone and lets five seconds of it be cut out. Returns what opens the picker. */
@Composable
fun rememberSoundImport(read: suspend (Uri) -> Triple<String, ShortArray, Int>, keep: suspend (name: String, samples: ShortArray, rate: Int) -> Unit, onProblem: (String) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf<Triple<String, ShortArray, Int>?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { runCatching { read(uri) }.onSuccess { open = it }.onFailure { onProblem(it.message ?: "Couldn't read that sound") } }
    }
    open?.let { (name, samples, rate) ->
        SoundCutter(name, samples, rate, { n, s -> scope.launch { runCatching { keep(n, s, rate) }.onFailure { onProblem(it.message ?: "Couldn't save that sound") }; open = null } }, { open = null })
    }
    return { pick.launch(arrayOf("audio/*", "video/*", "application/ogg")) }
}

@Composable
private fun SoundCutter(suggested: String, samples: ShortArray, rate: Int, onSave: (String, ShortArray) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val context = LocalContext.current
    var name by remember { mutableStateOf(suggested.take(24)) }
    var busy by remember { mutableStateOf(false) }
    /** Start and end, as parts of the whole. */
    val whole = samples.size.toFloat().coerceAtLeast(1f)
    val most = (LONGEST_SOUND * rate / 1000f / whole).coerceAtMost(1f)
    val least = (300L * rate / 1000f / whole).coerceAtMost(1f)
    var from by remember { mutableFloatStateOf(0f) }
    var to by remember { mutableFloatStateOf(most) }
    var track by remember { mutableStateOf<AudioTrack?>(null) }
    fun hush() { Sfx.stop(track); track = null }
    DisposableEffect(Unit) { onDispose { hush() } }
    val wave = remember(samples) {
        val n = 90
        val peaks = List(n) { i ->
            var peak = 0
            var k = (i.toLong() * samples.size / n).toInt(); val end = ((i + 1L) * samples.size / n).toInt()
            while (k < end) { peak = maxOf(peak, abs(samples[k].toInt())); k += 7 }
            peak
        }
        val top = peaks.max().coerceAtLeast(1)
        peaks.map { it / top.toFloat() }
    }
    fun part(): ShortArray {
        val a = (from * samples.size).toInt(); val b = (to * samples.size).toInt().coerceIn(a, samples.size)
        val out = samples.copyOfRange(a, b)
        // A cut in the middle of a sound clicks without this.
        val soft = minOf(rate / 100, out.size / 2)
        for (i in 0 until soft) { out[i] = (out[i] * i / soft).toShort(); out[out.size - 1 - i] = (out[out.size - 1 - i] * i / soft).toShort() }
        return out
    }
    val ms = ((to - from) * whole * 1000 / rate).toLong()
    LaunchedEffect(track) { val t = track; if (t != null) { delay(ms); if (track === t) track = null } }
    FetchSheet(onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("sound_cutter")) {
            Text("New sound", style = Fetch.type.title, color = c.text)
            Spacer(Modifier.height(4.dp))
            Text(if (most < 1f) "Drag the ends, or the middle, to pick up to 5 seconds." else "Drag the ends to shorten it.", style = Fetch.type.small, color = c.textSecondary)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceHigh).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(c.surfaceHighest).clickable { if (track != null) hush() else track = Sfx.play(context, part(), rate, always = true) }
                        .semantics { contentDescription = if (track != null) "Stop" else "Listen" },
                    contentAlignment = Alignment.Center,
                ) { Icon(if (track != null) FetchIcons.Pause else FetchIcons.Play, null, tint = c.text, modifier = Modifier.size(16.dp)) }
                Spacer(Modifier.width(12.dp))
                Canvas(
                    Modifier.weight(1f).height(64.dp).semantics { contentDescription = "Part of the sound" }.pointerInput(samples) {
                        // 0 moves the start, 1 the end, 2 both.
                        var hold = 2
                        detectHorizontalDragGestures(onDragStart = { p ->
                            hush()
                            val x = p.x / size.width; val near = 24.dp.toPx() / size.width
                            hold = when { abs(x - from) < near && abs(x - from) <= abs(x - to) -> 0; abs(x - to) < near -> 1; else -> 2 }
                        }) { change, by ->
                            change.consume()
                            val d = by / size.width
                            when (hold) {
                                0 -> { from = (from + d).coerceIn(0f, to - least); if (to - from > most) to = from + most }
                                1 -> { to = (to + d).coerceIn(from + least, 1f); if (to - from > most) from = to - most }
                                else -> { val move = d.coerceIn(-from, 1 - to); from += move; to += move }
                            }
                        }
                    }.pointerInput(samples) {
                        detectTapGestures { p -> hush(); val w = to - from; from = (p.x / size.width - w / 2).coerceIn(0f, 1 - w); to = from + w }
                    },
                ) {
                    val gap = size.width / wave.size
                    wave.forEachIndexed { i, v ->
                        val inside = (i + 0.5f) / wave.size in from..to
                        val h = v.coerceAtLeast(0.05f) * size.height * 0.82f
                        drawRoundRect(if (inside) c.text else c.text.copy(alpha = 0.22f), Offset(i * gap, (size.height - h) / 2), Size(gap * 0.55f, h), CornerRadius(gap))
                    }
                    drawRoundRect(c.text, Offset(from * size.width, 1f), Size((to - from) * size.width, size.height - 2f), CornerRadius(8.dp.toPx()), style = Stroke(1.2.dp.toPx()))
                    listOf(from, to).forEach { x -> drawRoundRect(c.text, Offset(x * size.width - 2.dp.toPx(), size.height * 0.3f), Size(4.dp.toPx(), size.height * 0.4f), CornerRadius(2.dp.toPx())) }
                }
                Spacer(Modifier.width(12.dp))
                Text(soundLength(ms), style = Fetch.type.meta, color = c.textSecondary)
            }
            Spacer(Modifier.height(14.dp))
            FetchTextField(name, { name = it.take(24) }, label = "Name", placeholder = "Air horn")
            Spacer(Modifier.height(16.dp))
            FetchButton("Save", { hush(); busy = true; onSave(name, part()) }, Modifier.fillMaxWidth(), enabled = name.isNotBlank() && !busy, loading = busy)
            Spacer(Modifier.height(10.dp))
        }
    }
}
