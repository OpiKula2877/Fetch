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
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.fetch.core.data.StoryFriend
import com.fetch.core.data.StoryRepository
import com.fetch.core.designsystem.Avatar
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
import com.fetch.core.protocol.Body
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.min

internal val EDGE = 14.dp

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
                Choice(f.label, on, { bench.change("filter") { it.copy(filter = f, strength = 1f) } }, 62.dp) {
                    Image(small, null, Modifier.size(62.dp, 78.dp), contentScale = ContentScale.Crop, colorFilter = remember(f) { f.tint.filter() })
                }
            }
        }
        if (d.filter != Filter.NONE) Box(Modifier.padding(horizontal = EDGE)) { Slide("Strength", d.strength, track(), c.text) { v -> bench.change("strength") { it.copy(strength = v) } } }
    }
}

// ───────────────────────── background and frame ─────────────────────────

private val GROUNDS = listOf(
    0xFF000000 to 0xFF000000, 0xFFFFFFFF to 0xFFFFFFFF, 0xFFF1ECE2 to 0xFFF1ECE2, 0xFF1B1D22 to 0xFF3B4252, 0xFF6D5BFF to 0xFF17B8D6, 0xFFFF7A59 to 0xFF8E2DE2,
    0xFFF5A524 to 0xFFE5484D, 0xFFFF8FC7 to 0xFFB277FF, 0xFF1FBF8F to 0xFF175CD3, 0xFF0F2027 to 0xFF2C7A7B, 0xFFFDE68A to 0xFFFB7185, 0xFF12002B to 0xFF5B1A8E,
)

/** What is around a photo that doesn't fill everything. Whoever chooses something here wants to see it, so the photo makes room. */
@Composable
internal fun FramePanel(m: Making, bench: Workbench, art: Art) {
    val c = Fetch.colors
    val d = bench.draft
    fun set(make: (Draft) -> Draft) = bench.change { d -> make(d).let { it.copy(photo = art.shrunk(it.photo)) } }
    Column(Modifier.testTag("frame_panel"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Several(6.dp) {
            Frame.entries.forEach { f -> Pill(if (f == Frame.NONE) "No frame" else f.label, d.frame == f, { if (f == Frame.NONE) bench.change { it.copy(frame = f) } else set { it.copy(frame = f) } }) }
            Pill("Whole ${m.what}", false, { bench.change { it.copy(photo = Place()) } })
            Pill("Fill the screen", false, { bench.change { it.copy(photo = Place(size = art.filling)) } })
        }
        Several(10.dp) {
            Choice(if (m.film == null) "Photo" else "Video", d.ground.kind == Ground.Kind.PHOTO, { bench.change { it.copy(ground = Ground()) } }, 62.dp) { Box(Modifier.size(62.dp).background(Brush.verticalGradient(listOf(Color(art.ground.first), Color(art.ground.second))))) }
            Choice("Blurred", d.ground.kind == Ground.Kind.BLUR, { set { it.copy(ground = Ground(Ground.Kind.BLUR)) } }, 62.dp) { Image(art.haze, null, Modifier.size(62.dp), contentScale = ContentScale.Crop) }
            GROUNDS.forEachIndexed { i, (a, b) ->
                val g = Ground(Ground.Kind.COLOUR, a, b)
                Choice(null, d.ground == g, { set { it.copy(ground = g) } }, 62.dp, "Background ${i + 1}") { Box(Modifier.size(62.dp).background(Brush.linearGradient(listOf(Color(a), Color(b))))) }
            }
        }
        Text("Any colour", style = Fetch.type.label, color = c.textSecondary, modifier = Modifier.padding(horizontal = EDGE))
        Colours("Background colour", d.ground.takeIf { it.kind == Ground.Kind.COLOUR && it.from == it.to }?.from ?: 0, bench) { v -> bench.change("ground") { it.copy(ground = Ground(Ground.Kind.COLOUR, v), photo = art.shrunk(it.photo)) } }
    }
}

// ───────────────────────── stickers ─────────────────────────

private val FACES = listOf("😂", "🥹", "😍", "😎", "🤯", "😴", "🥳", "💀", "👀", "🔥", "❤️", "🖤", "✨", "⭐", "🌙", "☀️", "🌊", "🏔️", "🌴", "✈️", "🚗", "🍕", "🍻", "☕", "🎂", "🎉", "🎧", "🎮", "⚽", "📍", "💯", "👋", "👍", "🙏", "💪", "🐶", "🐱", "👻", "🤝", "🚀")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StickersPanel(bench: Workbench, vm: StoriesViewModel, onPhoto: () -> Unit) {
    val stickers by vm.stickers.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val beside = LocalBeside.current
    var asking by remember { mutableStateOf<Tag.Kind?>(null) }
    // Whoever has found something wants to see it. Beside the picture nothing is in the way.
    fun put(make: (Int) -> Thing) { bench.add(make); asking = null; if (!beside) bench.tool = null }
    Column(Modifier.padding(horizontal = EDGE).testTag("stickers_panel"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Extra("Photo", FetchIcons.Image, false) { onPhoto(); if (!beside) bench.tool = null }
            Extra("Time", FetchIcons.Clock, false) { val t = LocalTime.now(); put { Tag(it, Place(), Tag.Kind.TIME, "%02d:%02d".format(t.hour, t.minute)) } }
            Extra("Date", FetchIcons.Calendar, false) { put { Tag(it, Place(), Tag.Kind.DATE, LocalDate.now().toString()) } }
            Extra("Mention", FetchIcons.User, asking == Tag.Kind.PERSON) { asking = Tag.Kind.PERSON }
            Extra("Hashtag", FetchIcons.Hash, asking == Tag.Kind.TOPIC) { asking = Tag.Kind.TOPIC }
            Extra("Place", FetchIcons.Pin, asking == Tag.Kind.SPOT) { asking = Tag.Kind.SPOT }
        }
        asking?.let { kind -> Asking(kind, vm) { text -> put { Tag(it, Place(), kind, text) } } }
        if (stickers.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            stickers.sortedByDescending { it.favourite }.take(60).forEach { s ->
                Box(Modifier.size(62.dp).clip(RoundedCornerShape(12.dp)).clickable {
                    scope.launch {
                        val image = withContext(Dispatchers.Default) { runCatching { android.graphics.BitmapFactory.decodeByteArray(s.data, 0, s.data.size)?.asImageBitmap() }.getOrNull() } ?: return@launch
                        put { Stuck(it, Place(), s.name, image) }
                    }
                }.padding(6.dp)) { StickerPicture(s.data, null, s.name, Modifier.fillMaxSize()) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            FACES.forEach { e -> Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).clickable { put { Emoji(it, Place(), e) } }, contentAlignment = Alignment.Center) { Text(e, fontSize = 24.sp) } }
        }
    }
}

@Composable
private fun Extra(label: String, icon: ImageVector, on: Boolean, onClick: () -> Unit) {
    val c = Fetch.colors; val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.clip(shape).background(if (on) c.surfaceHighest else c.surfaceHigh).border(0.5.dp, if (on) c.text else c.stroke, shape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { Icon(icon, null, tint = c.textSecondary, modifier = Modifier.size(15.dp)); Text(label, style = Fetch.type.bodyStrong, color = c.text) }
}

/** Who, what or where. */
@Composable
private fun Asking(kind: Tag.Kind, vm: StoriesViewModel, onAdd: (String) -> Unit) {
    var text by remember(kind) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val friends by produceState(emptyList<StoryFriend>(), kind) { if (kind == Tag.Kind.PERSON) value = runCatching { vm.friends() }.getOrDefault(emptyList()) }
    fun add() { text.trim().trimStart('@', '#').trim().let { if (it.isNotEmpty()) onAdd(if (kind == Tag.Kind.TOPIC) it.replace(Regex("\\s+"), "") else it) } }
    LaunchedEffect(kind) { delay(80); runCatching { focus.requestFocus() } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FetchTextField(
                text, { text = it.take(40) }, Modifier.weight(1f).focusRequester(focus).testTag("tag_text"),
                placeholder = when (kind) { Tag.Kind.PERSON -> "Who is it?"; Tag.Kind.TOPIC -> "What is it about?"; else -> "Where is it?" }, onDone = ::add,
            )
            FetchButton("Add", ::add, enabled = text.isNotBlank())
        }
        val fits = friends.filter { it.name.contains(text.trim().trimStart('@'), ignoreCase = true) }.take(12)
        if (fits.isNotEmpty()) Several(8.dp, 0.dp) {
            fits.forEach { f ->
                Row(Modifier.clip(CircleShape).background(Fetch.colors.surfaceHigh).clickable { onAdd(f.name) }.padding(start = 5.dp, end = 13.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Avatar(f.name, f.avatar, size = 26.dp); Text(f.name, style = Fetch.type.small, color = Fetch.colors.text, maxLines = 1)
                }
            }
        }
    }
}

// ───────────────────────── sound ─────────────────────────

@Composable
internal fun SoundPanel(m: Making, bench: Workbench, art: Art, vm: StoriesViewModel, hearing: Hearing, doors: Doors) {
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    val clips by vm.clips.collectAsStateWithLifecycle()
    val song = bench.draft.song
    Column(Modifier.testTag("sound_panel"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (m.film != null) Box(Modifier.padding(horizontal = EDGE)) {
            Slide("The video itself", bench.draft.own, track(), c.text, labelWidth = 96.dp) { v -> hearing.quiet = false; bench.change("own") { it.copy(own = v) } }
        }
        if (song != null) {
            Several(10.dp) { Face.entries.forEach { f -> Choice(f.label, song.face == f, { bench.song(song.copy(face = f)) }, 104.dp) { Sample(song.copy(face = f), art) } } }
            Column(Modifier.padding(horizontal = EDGE), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (song.face == Face.HIDDEN) "Friends hear it. Nothing about it is on the ${m.what}." else "Drag it where you want it. ${com.fetch.core.designsystem.Device.TAP} it on the ${m.what} to see it another way.",
                    style = Fetch.type.small, color = c.textMuted,
                )
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceHigh).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val playing = hearing.playing != null
                    Box(Modifier.size(36.dp).clip(CircleShape).background(c.surfaceHighest).clickable { if (playing) hearing.hush() else hearing.listen(song) }.semantics { contentDescription = if (playing) "Stop" else "Listen" }, contentAlignment = Alignment.Center) {
                        Icon(if (playing) FetchIcons.Pause else FetchIcons.Play, null, tint = c.text, modifier = Modifier.size(15.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Canvas(Modifier.weight(1f).height(26.dp)) {
                        val r = Rect(Offset.Zero, size)
                        wave(r, song.wave.size, { song.wave[it] }, c.strokeStrong, 1f); wave(r, song.wave.size, { song.wave[it] }, c.text, hearing.part)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(soundLength(song.pcm.durationMs), style = Fetch.type.meta, color = c.textMuted)
                    IconBtn(FetchIcons.Trash, "Remove the sound", { hearing.hush(); bench.song(null) }, size = 36.dp, iconSize = 16.dp)
                }
                if (song.file != null && song.whole > SHORTEST) Cutting(song, vm, { m.problem = it }) { pcm, from ->
                    // What was changed about the song while the file was being read stays.
                    bench.draft.song?.takeIf { it.file == song.file }?.let { now -> val s = now.cut(pcm, from); hearing.hush(); bench.song(s, "cut"); hearing.listen(s) }
                }
                if (song.face != Face.HIDDEN) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FetchTextField(song.name, { v -> bench.song(song.copy(name = v.take(Body.Story.MAX_TITLE)), "name") }, Modifier.weight(1f), label = "Title")
                        FetchTextField(song.artist, { v -> bench.song(song.copy(artist = v.take(Body.Story.MAX_TITLE)), "artist") }, Modifier.weight(1f), label = "Artist", placeholder = "Optional")
                    }
                    @OptIn(ExperimentalLayoutApi::class) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Pill("Dark", !song.light, { bench.song(song.copy(light = false)) }); Pill("Light", song.light, { bench.song(song.copy(light = true)) })
                        if (song.face == Face.COVER || song.face == Face.VINYL) { Pill("Choose a cover", false, doors.cover); if (song.cover != null) Pill("No cover", false, { bench.song(song.copy(cover = null)) }) }
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = EDGE), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FetchButton(if (m.reading) "Reading" else if (song == null) "Choose a sound file" else "Choose another sound file", { hearing.hush(); doors.song() }, Modifier.fillMaxWidth(), secondary = true, icon = FetchIcons.File, enabled = !m.reading)
            if (clips.isNotEmpty()) SoundPads(clips.map { SoundItem(it.id, it.name, it.durationMs) }, { item ->
                scope.launch { clips.firstOrNull { it.id == item.id }?.let { vm.samples(it) }?.let { p -> hearing.hush(); val s = Song(item.name, p).like(bench.draft.song); bench.song(s); hearing.listen(s) } }
            })
        }
    }
}

internal fun Song.cut(pcm: com.fetch.core.data.Pcm, from: Long) = Song(name, pcm, file, from, whole, artist, cover, face, light)
/** In place of another one it shows the way that one did. */
internal fun Song.like(old: Song?) = if (old == null) this else copy(face = old.face, light = old.light)

/** One of the ways a song can show, small. */
@Composable
private fun Sample(s: Song, art: Art) {
    val c = Fetch.colors
    Box(Modifier.size(104.dp, 76.dp).background(c.surfaceHighest), contentAlignment = Alignment.Center) {
        if (s.face == Face.HIDDEN) Icon(FetchIcons.Volume, null, tint = c.textSecondary, modifier = Modifier.size(22.dp))
        else {
            Image(art.haze, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Canvas(Modifier.fillMaxSize().padding(8.dp)) {
                val z = art.cardSize(s); val k = min(size.width / z.width, size.height / z.height)
                withTransform({ translate(size.width / 2, size.height / 2); scale(k, k, Offset.Zero) }) { card(s, art, 0, 0.45f) }
            }
        }
    }
}

private const val SHORTEST = 3_000L

/** Which part of a longer sound goes along. */
@Composable
private fun Cutting(song: Song, vm: StoriesViewModel, onProblem: (String) -> Unit, onCut: (com.fetch.core.data.Pcm, Long) -> Unit) {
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
        try { onCut(vm.cut(file, from.toLong(), length.toLong()), from.toLong()) } catch (e: CancellationException) { throw e } catch (e: Exception) { onProblem(e.message ?: "Couldn't read that sound") }
    }
    Column {
        if (room > 0) Slide("From ${minutes(from.toLong())}", from / room, track(), c.text, labelWidth = 82.dp) { touched = true; from = it * room }
        if (most > SHORTEST) Slide("For ${(length / 1000).toInt()} s", (length - SHORTEST) / (most - SHORTEST), track(), c.text, labelWidth = 82.dp) {
            touched = true; length = SHORTEST + it * (most - SHORTEST); from = from.coerceAtMost((song.whole - length).coerceAtLeast(0f))
        }
    }
}

private fun minutes(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

// ───────────────────────── parts ─────────────────────────

private val INKS = longArrayOf(
    0xFFFFFFFF, 0xFF000000, 0xFFE5484D, 0xFFF5A524, 0xFFF4E04D, 0xFF45C46B, 0xFF4AA8FF, 0xFFB277FF, 0xFFFF8FC7,
    0xFF17B8D6, 0xFF1F6F5C, 0xFF175CD3, 0xFF6D5BFF, 0xFFFF2A6D, 0xFF8B2332, 0xFFF1D9B5, 0xFF8A5A3B, 0xFF9AA0A8,
)

/** A colour out of the picture, a few at hand, and any other one. */
@Composable
internal fun Colours(label: String, value: Long, bench: Workbench, onPick: (Long) -> Unit) {
    var any by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (any) Box(Modifier.padding(horizontal = EDGE).clip(RoundedCornerShape(16.dp)).background(Fetch.colors.surface.copy(alpha = 0.92f)).padding(horizontal = 12.dp, vertical = 8.dp)) { ColourField(label, value, onPick, exact = true, onDrag = onPick) }
        Several(9.dp) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape).clickable(role = Role.Button) { bench.picking = onPick }.semantics { contentDescription = "Colour from the picture" }, contentAlignment = Alignment.Center) {
                Icon(FetchIcons.Dropper, null, tint = Color.White, modifier = Modifier.size(15.dp))
            }
            Dot(Brush.sweepGradient(listOf(Color(0xFFE5484D), Color(0xFFF4E04D), Color(0xFF45C46B), Color(0xFF4AA8FF), Color(0xFFB277FF), Color(0xFFE5484D))), any, "Any colour") { any = !any }
            INKS.forEachIndexed { i, v -> Dot(Brush.linearGradient(listOf(Color(v), Color(v))), v == value, "Colour ${i + 1}") { any = false; onPick(v) } }
        }
    }
}

@Composable
private fun Dot(fill: Brush, on: Boolean, label: String, onClick: () -> Unit) =
    Box(
        Modifier.size(32.dp).clip(CircleShape).border(if (on) 2.dp else 1.dp, Color.White.copy(alpha = if (on) 1f else 0.35f), CircleShape).clickable(role = Role.RadioButton, onClick = onClick)
            .padding(if (on) 5.dp else 3.dp).clip(CircleShape).background(fill).semantics { contentDescription = label; selected = on },
    )

/** A small picture to choose, with what it is called below. */
@Composable
private fun Choice(label: String?, on: Boolean, onClick: () -> Unit, wide: Dp, what: String? = null, picture: @Composable () -> Unit) {
    val c = Fetch.colors; val shape = RoundedCornerShape(12.dp)
    Column(Modifier.width(wide).clip(shape).clickable(role = Role.RadioButton, onClick = onClick).semantics { selected = on; if (what != null) contentDescription = what }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.clip(shape).border(if (on) 2.dp else 0.5.dp, if (on) c.text else c.stroke, shape)) { picture(); Box(Modifier.matchParentSize().border(if (on) 2.dp else 0.5.dp, if (on) c.text else c.stroke, shape)) }
        if (label != null) Text(label, style = Fetch.type.meta, color = if (on) c.text else c.textMuted, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 5.dp))
    }
}

@Composable
internal fun track(): Brush { val c = Fetch.colors; return Brush.linearGradient(listOf(c.surfaceHighest, c.strokeStrong)) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Several(gap: Dp = 8.dp, edge: Dp = EDGE, content: @Composable () -> Unit) =
    if (LocalBeside.current) FlowRow(Modifier.fillMaxWidth().padding(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) { content() }
    else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) { content() }
