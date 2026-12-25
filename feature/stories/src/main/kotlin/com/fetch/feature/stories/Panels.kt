package com.fetch.feature.stories

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.AudioFiles
import com.fetch.core.data.StoryRepository
import com.fetch.core.designsystem.ColourField
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.Slide
import com.fetch.core.designsystem.SoundItem
import com.fetch.core.designsystem.SoundPads
import com.fetch.core.designsystem.StickerPicture
import com.fetch.core.designsystem.soundLength
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ln
import kotlin.math.pow

private val EDGE = 14.dp

/** Beside the story, where rows may wrap. Below it they are pushed sideways with a finger, which a mouse can't do. */
internal val LocalBeside = staticCompositionLocalOf { false }

// ───────────────────────── filters ─────────────────────────

@Composable
internal fun FilterPanel(bench: Workbench, art: Art) {
    val c = Fetch.colors
    val d = bench.draft
    val small = remember(art) {
        val b = art.photo.asAndroidBitmap(); val k = 180f / minOf(b.width, b.height)
        android.graphics.Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true).asImageBitmap()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Several(10.dp) {
            Filter.entries.forEach { f ->
                val on = d.filter == f
                val shape = RoundedCornerShape(12.dp)
                Column(
                    Modifier.width(62.dp).clip(shape).clickable(role = Role.RadioButton) { bench.change("filter") { it.copy(filter = f, strength = 1f) } }.semantics { selected = on },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(small, null, Modifier.size(62.dp, 78.dp).clip(shape).border(if (on) 2.dp else 0.5.dp, if (on) c.text else c.stroke, shape), contentScale = ContentScale.Crop, colorFilter = remember(f) { f.tint.filter() })
                    Text(f.label, style = Fetch.type.meta, color = if (on) c.text else c.textMuted, modifier = Modifier.padding(vertical = 5.dp))
                }
            }
        }
        if (d.filter != Filter.NONE) Box(Modifier.padding(horizontal = EDGE)) { Slide("Strength", d.strength, track(), c.text) { v -> bench.change("strength") { it.copy(strength = v) } } }
    }
}

// ───────────────────────── text ─────────────────────────

private enum class Side(val label: String) { WRITE("Write"), FONT("Font"), COLOUR("Colour"), GROUND("Background"), PLACE("Size") }

private val INKS = longArrayOf(0xFFFFFFFF, 0xFF000000, 0xFFE5484D, 0xFFF5A524, 0xFFF4E04D, 0xFF45C46B, 0xFF4AA8FF, 0xFFB277FF, 0xFFFF8FC7)

@Composable
internal fun TextPanel(bench: Workbench, w: Words, onDone: () -> Unit) {
    val c = Fetch.colors
    var side by remember(w.id) { mutableStateOf(Side.WRITE) }
    Column(Modifier.fillMaxWidth().testTag("text_panel"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Several(6.dp) { Side.entries.forEach { s -> Pill(s.label, side == s, { side = s }) } }
        Column(Modifier.padding(horizontal = EDGE), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (side) {
                Side.WRITE -> {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(w.id) { if (w.text.isEmpty()) { delay(80); runCatching { focus.requestFocus() } } }
                    FetchTextField(w.text, { v -> bench.words(w.id, "text") { it.copy(text = v.take(300)) } }, Modifier.focusRequester(focus).testTag("story_text"), placeholder = "Write something", singleLine = false, maxLines = 3)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Edge.entries.forEach { e -> Pill(e.label, w.edge == e, { bench.words(w.id, null) { it.copy(edge = e) } }) }
                        Spacer(Modifier.weight(1f))
                        IconBtn(FetchIcons.Trash, "Delete text", { bench.remove(w.id); onDone() }, size = 34.dp, iconSize = 16.dp)
                    }
                }
                Side.FONT -> @OptIn(ExperimentalLayoutApi::class) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Hand.entries.forEach { h ->
                        val on = w.hand == h; val shape = RoundedCornerShape(12.dp)
                        Box(
                            Modifier.clip(shape).background(if (on) c.surfaceHighest else c.surfaceHigh).border(if (on) 1.dp else 0.5.dp, if (on) c.text else c.stroke, shape).clickable(role = Role.RadioButton) { bench.words(w.id, null) { it.copy(hand = h) } }
                                .height(46.dp).padding(horizontal = 16.dp).semantics { selected = on },
                            contentAlignment = Alignment.Center,
                        ) { Text(h.label, style = h.style(17f).copy(lineHeight = 22.sp), color = if (on) c.text else c.textSecondary, maxLines = 1) }
                    }
                }
                Side.COLOUR -> Ink("Text colour", w.colour) { v, step -> bench.words(w.id, step) { it.copy(colour = v) } }
                Side.GROUND -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("None" to 0f, "See-through" to 0.45f, "Solid" to 1f).forEach { (label, v) ->
                            Pill(label, when (v) { 0f -> w.solid == 0f; 1f -> w.solid == 1f; else -> w.solid > 0 && w.solid < 1 }, { bench.words(w.id, null) { it.copy(solid = v) } })
                        }
                    }
                    if (w.solid > 0) {
                        Slide("Strength", w.solid, track(), c.text) { v -> bench.words(w.id, "solid") { it.copy(solid = v.coerceAtLeast(0.05f)) } }
                        Ink("Background colour", w.ground) { v, step -> bench.words(w.id, step) { it.copy(ground = v) } }
                    }
                }
                Side.PLACE -> Placing(bench, w)
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}

/** A few colours at hand, and any other one behind the last dot. */
@Composable
private fun Ink(label: String, value: Long, onPick: (Long, step: String?) -> Unit) {
    var any by remember { mutableStateOf(value !in INKS) }
    Several(10.dp, 0.dp) {
        INKS.forEachIndexed { i, v -> Dot(Brush.linearGradient(listOf(Color(v), Color(v))), v == value && !any, "Colour ${i + 1}") { any = false; onPick(v, null) } }
        Dot(Brush.sweepGradient(listOf(Color(0xFFE5484D), Color(0xFFF4E04D), Color(0xFF45C46B), Color(0xFF4AA8FF), Color(0xFFB277FF), Color(0xFFE5484D))), any, "Any colour") { any = !any }
    }
    if (any) ColourField(label, value, { onPick(it, label) }, exact = true, onDrag = { onPick(it, label) })
}

@Composable
private fun Dot(fill: Brush, on: Boolean, label: String, onClick: () -> Unit) {
    val c = Fetch.colors
    Box(Modifier.size(32.dp).clip(CircleShape).border(if (on) 2.dp else 0.5.dp, if (on) c.text else c.stroke, CircleShape).clickable(onClick = onClick).padding(if (on) 5.dp else 3.dp).clip(CircleShape).background(fill).semantics { contentDescription = label; selected = on })
}

@Composable
private fun Placing(bench: Workbench, t: Thing) {
    val c = Fetch.colors
    // Twice as large is as far on the slider as half as large.
    val span = ln(Place.MOST / Place.LEAST)
    Slide("Size", ln(t.place.size / Place.LEAST) / span, track(), c.text) { v -> bench.place(t.id, "size") { it.copy(size = Place.LEAST * (Place.MOST / Place.LEAST).pow(v)) } }
    Slide("Turn", (t.place.turn + 180) / 360, track(), c.text) { v -> bench.place(t.id, "turn") { it.copy(turn = v * 360 - 180).let { p -> p.copy(turn = p.snapped().turn) } } }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Pill("To the middle", false, { bench.place(t.id, "middle") { it.copy(x = WIDE / 2, y = TALL / 2, turn = 0f) } })
        Pill("To the front", false, { bench.raise(t.id) })
    }
}

// ───────────────────────── stickers ─────────────────────────

private val FACES = listOf("😂", "🥹", "😍", "😎", "🤯", "😴", "🥳", "💀", "👀", "🔥", "❤️", "🖤", "✨", "⭐", "🌙", "☀️", "🌊", "🏔️", "🌴", "✈️", "🚗", "🍕", "🍻", "☕", "🎂", "🎉", "🎧", "🎮", "⚽", "📍", "💯", "👋", "👍", "🙏", "💪", "🐶", "🐱", "👻", "🤝", "🚀")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StickersPanel(bench: Workbench, vm: StoriesViewModel) {
    val stickers by vm.stickers.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    Column(Modifier.padding(horizontal = EDGE).testTag("stickers_panel"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (stickers.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            stickers.sortedByDescending { it.favourite }.take(60).forEach { s ->
                Box(Modifier.size(62.dp).clip(RoundedCornerShape(12.dp)).clickable {
                    scope.launch {
                        val image = withContext(Dispatchers.Default) { runCatching { android.graphics.BitmapFactory.decodeByteArray(s.data, 0, s.data.size)?.asImageBitmap() }.getOrNull() } ?: return@launch
                        bench.add { Stuck(it, Place(), s.name, image) }
                    }
                }.padding(6.dp)) { StickerPicture(s.data, null, s.name, Modifier.fillMaxSize()) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            FACES.forEach { e -> Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).clickable { bench.add { Emoji(it, Place(), e) } }, contentAlignment = Alignment.Center) { Text(e, fontSize = 24.sp) } }
        }
    }
}

@Composable
internal fun ThingPanel(bench: Workbench, t: Thing) = Column(Modifier.padding(horizontal = EDGE).testTag("thing_panel"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (t is Stuck) t.name else "Emoji", style = Fetch.type.bodyStrong, color = Fetch.colors.text, modifier = Modifier.weight(1f))
        Pill("Add another", false, { bench.chosen = null })
        IconBtn(FetchIcons.Trash, "Delete sticker", { bench.remove(t.id) }, size = 38.dp, iconSize = 17.dp)
    }
    Placing(bench, t)
}

// ───────────────────────── sound ─────────────────────────

@Composable
internal fun SoundPanel(m: Making, bench: Workbench, vm: StoriesViewModel, tune: Tune, onSong: () -> Unit) {
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    val clips by vm.clips.collectAsStateWithLifecycle()
    var playing by remember { mutableStateOf(false) }
    val song = bench.draft.song
    fun listen(s: Song) { playing = true; scope.launch { tune.play(s.pcm) { playing = false } } }
    fun hush() { tune.stop(); playing = false }
    LaunchedEffect(m.fresh) { m.fresh?.let { m.fresh = null; listen(it) } }
    Column(Modifier.padding(horizontal = EDGE).testTag("sound_panel"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (song != null) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceHigh).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(c.surfaceHighest).clickable { if (playing) hush() else listen(song) }.semantics { contentDescription = if (playing) "Stop" else "Listen" }, contentAlignment = Alignment.Center) {
                    Icon(if (playing) FetchIcons.Pause else FetchIcons.Play, null, tint = c.text, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.name, style = Fetch.type.small, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val wave = remember(song) { AudioFiles.waveform(song.pcm, 56) }
                    Canvas(Modifier.fillMaxWidth().height(20.dp)) {
                        val gap = size.width / wave.size
                        wave.forEachIndexed { i, v -> val h = (v / 100f).coerceAtLeast(0.08f) * size.height; drawRoundRect(c.textSecondary, Offset(i * gap, (size.height - h) / 2), Size(gap * 0.5f, h), CornerRadius(gap)) }
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text(soundLength(song.pcm.durationMs), style = Fetch.type.meta, color = c.textMuted)
                IconBtn(FetchIcons.Trash, "Remove the sound", { hush(); bench.change { it.copy(song = null) } }, size = 36.dp, iconSize = 16.dp)
            }
            if (song.file != null && song.whole > SHORTEST) Cutting(song, vm, { m.problem = it }) { s -> hush(); bench.change("cut") { it.copy(song = s) }; listen(s) }
        }
        FetchButton(if (m.reading) "Reading" else "Choose a sound file", { hush(); onSong() }, Modifier.fillMaxWidth(), secondary = true, icon = FetchIcons.File, enabled = !m.reading)
        if (clips.isNotEmpty()) SoundPads(clips.map { SoundItem(it.id, it.name, it.durationMs) }, { item ->
            scope.launch { clips.firstOrNull { it.id == item.id }?.let { vm.samples(it) }?.let { p -> hush(); val s = Song(item.name, p); bench.change { it.copy(song = s) }; listen(s) } }
        })
    }
}

private const val SHORTEST = 3_000L

/** Which part of a longer sound goes along. */
@Composable
private fun Cutting(song: Song, vm: StoriesViewModel, onProblem: (String) -> Unit, onCut: (Song) -> Unit) {
    val c = Fetch.colors
    val file = song.file ?: return
    val most = minOf(song.whole, StoryRepository.MAX_SOUND_MS)
    var length by remember(file) { mutableFloatStateOf(song.pcm.durationMs.coerceIn(SHORTEST, most).toFloat()) }
    var from by remember(file) { mutableFloatStateOf(song.from.toFloat()) }
    var touched by remember(file) { mutableStateOf(false) }
    val room = (song.whole - length).coerceAtLeast(0f)
    LaunchedEffect(from, length) {
        if (!touched) return@LaunchedEffect
        // Reading a file at every move of the finger would never catch up.
        delay(300)
        try { onCut(Song(song.name, vm.cut(file, from.toLong(), length.toLong()), file, from.toLong(), song.whole)) } catch (e: CancellationException) { throw e } catch (e: Exception) { onProblem(e.message ?: "Couldn't read that sound") }
    }
    if (room > 0) Slide("From ${minutes(from.toLong())}", from / room, track(), c.text, labelWidth = 82.dp) { touched = true; from = it * room }
    if (most > SHORTEST) Slide("For ${(length / 1000).toInt()} s", (length - SHORTEST) / (most - SHORTEST), track(), c.text, labelWidth = 82.dp) {
        touched = true; length = SHORTEST + it * (most - SHORTEST); from = from.coerceAtMost((song.whole - length).coerceAtLeast(0f))
    }
}

private fun minutes(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

// ───────────────────────── parts ─────────────────────────

@Composable
private fun track(): Brush { val c = Fetch.colors; return Brush.linearGradient(listOf(c.surfaceHighest, c.strokeStrong)) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Several(gap: Dp = 8.dp, edge: Dp = EDGE, content: @Composable () -> Unit) =
    if (LocalBeside.current) FlowRow(Modifier.fillMaxWidth().padding(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) { content() }
    else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) { content() }
