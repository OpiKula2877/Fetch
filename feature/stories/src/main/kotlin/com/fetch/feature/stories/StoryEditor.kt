package com.fetch.feature.stories

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.NoticeDialog
import com.fetch.core.designsystem.Sfx
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import com.fetch.core.designsystem.WholeScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal val Tool.icon: ImageVector get() = when (this) {
    Tool.TEXT -> FetchIcons.Letters; Tool.STICKERS -> FetchIcons.Sticker; Tool.SOUND -> FetchIcons.Music
    Tool.DRAW -> FetchIcons.Brush; Tool.FILTERS -> FetchIcons.Wand; Tool.FRAME -> FetchIcons.Frame; Tool.CUT -> FetchIcons.Scissors
}

private fun tools(m: Making) = Tool.entries.filter { it != Tool.CUT || m.film != null }

/** Opens the ways out of the app that bring something back. */
internal class Doors(val song: () -> Unit, val photo: () -> Unit, val cover: () -> Unit)

/** Turns a photo or a video into a story, from the first look at it to the moment friends have it. */
@Composable
internal fun StoryEditor(m: Making, vm: StoriesViewModel) {
    val c = Fetch.colors
    var leaving by remember { mutableStateOf(false) }
    // Out here, where they still hear the answer when the app got locked in the meantime.
    val song = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) vm.song(m, it) }
    var forCover by remember { mutableStateOf(false) }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? -> if (uri != null) { if (forCover) vm.cover(m, uri) else vm.photo(m, uri) } }
    fun pick(cover: Boolean) { forCover = cover; photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    val doors = Doors({ song.launch(arrayOf("audio/*", "video/*", "application/ogg")) }, { pick(false) }, { pick(true) })

    fun close() { if (m.bench?.canUndo == true) leaving = true else vm.leave() }
    fun back() {
        val b = m.bench
        when {
            m.finishing -> if (!m.busy) m.finishing = false
            b?.picking != null -> b.picking = null
            b?.writing != null -> b.written()
            b?.tool != null -> b.tool = null
            else -> close()
        }
    }
    WholeScreen(::back) {
        val a = m.art; val b = m.bench
        Box(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().testTag("story_editor")) {
            if (a == null || b == null) CircularProgressIndicator(Modifier.align(Alignment.Center).size(22.dp), color = c.textMuted, strokeWidth = 1.5.dp)
            else {
                val hearing = rememberHearing(m)
                if (m.finishing) Box(Modifier.fillMaxSize().imePadding()) { StoryDetails(m, b.draft, a, vm) { m.finishing = false } }
                else Editing(m, b, a, vm, hearing, doors, ::close) { hearing.hush(); b.written(); b.tool = null; b.picking = null; m.problem = null; m.finishing = true }
            }
        }
        if (leaving) ConfirmDialog("Throw this story away?", "What you made of the ${m.what} is lost.", "Throw away", destructive = true, onConfirm = { leaving = false; vm.leave() }, onDismiss = { leaving = false })
    }
}

/** The sound of the story while it is being made, and how far it has got. */
@Stable
internal class Hearing(private val tune: Tune, private val scope: CoroutineScope, /** Plays all the time, and the sound to it. */ val film: Running? = null) {
    /** Nothing can be heard of a film. */
    var quiet by mutableStateOf(false)
    var playing by mutableStateOf<Song?>(null)
        private set
    var ms by mutableLongStateOf(0L)
    fun listen(s: Song) { playing = s; ms = 0; if (film == null || !quiet) scope.launch { tune.play(s.pcm) { if (playing === s) { if (film != null) listen(s) else { playing = null; ms = 0 } } } } }
    /** A film began again, and so does what plays to it. */
    fun again() { playing?.let { tune.stop(); listen(it) } }
    fun hush() { tune.stop(); playing = null; ms = 0 }
    val part: Float get() = playing?.let { (ms.toFloat() / it.pcm.durationMs.coerceAtLeast(1)).coerceAtMost(1f) } ?: 0f
}

@Composable
private fun rememberHearing(m: Making): Hearing {
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    val h = remember { Hearing(Tune(context), scope, m.film?.let { Running(it.file) }).apply { quiet = film != null && !Sfx.loud(context) } }
    DisposableEffect(Unit) { onDispose { h.hush() } }
    LaunchedEffect(h.playing, h.film?.state?.turns) { if (h.playing == null) return@LaunchedEffect; val from = withFrameMillis { it }; while (true) h.ms = withFrameMillis { it } - from }
    return h
}

@Composable
private fun Editing(m: Making, bench: Workbench, art: Art, vm: StoriesViewModel, hearing: Hearing, doors: Doors, onClose: () -> Unit, onNext: () -> Unit) {
    val c = Fetch.colors
    var canvas by remember { mutableIntStateOf(0) }
    /** A finger moves something. Everything that could be in its way goes. */
    var held by remember { mutableStateOf(false) }
    val keys = remember { FocusRequester() }
    LaunchedEffect(bench.writing == null) { if (bench.writing == null) runCatching { keys.requestFocus() } }
    // Heard as soon as it is there, wherever one is by then.
    LaunchedEffect(m.fresh) { m.fresh?.let { m.fresh = null; hearing.listen(it) } }
    hearing.film?.state?.let { f ->
        val d = bench.draft
        var before by remember { mutableStateOf(false) }
        // While a hand is still pulling at it, it doesn't start over with every step.
        LaunchedEffect(d.from, d.ms) { if (before) delay(180); before = true; f.part(d.from, d.from + d.ms); hearing.again() }
        LaunchedEffect(d.own, hearing.quiet) { f.loud(if (hearing.quiet) 0f else d.own) }
        LaunchedEffect(hearing.quiet) { hearing.again() }
        LaunchedEffect(f.turns) { if (f.turns > 0) hearing.again() }
        // Back from the last page, or from another app.
        LaunchedEffect(Unit) { bench.draft.song?.let { if (hearing.playing == null) hearing.listen(it) } }
        LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { f.play(false); hearing.hush() }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { f.play(true) }
    }
    fun use(t: Tool) { if (t == Tool.TEXT) bench.write() else bench.tool = if (bench.tool == t) null else t }

    BoxWithConstraints(
        Modifier.fillMaxSize().focusRequester(keys).onKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown || !e.isCtrlPressed || bench.writing != null) return@onKeyEvent false
            when (e.key) { Key.Z -> if (e.isShiftPressed) bench.redo() else bench.undo(); Key.Y -> bench.redo(); else -> return@onKeyEvent false }
            true
        }.focusable(),
    ) {
        val wide = maxWidth > 760.dp
        val tall = maxHeight
        val idle = !held && bench.writing == null && bench.picking == null

        @Composable
        fun Picture(modifier: Modifier = Modifier) = Box(modifier.aspectRatio(WIDE / TALL).clip(RoundedCornerShape(16.dp)).background(c.surface).onSizeChanged { canvas = it.width }) {
            StoryCanvas(bench, art, hearing) { held = it }
            AnimatedVisibility(idle && (wide || bench.tool != Tool.DRAW), enter = fadeIn(), exit = fadeOut()) { Head(bench, hearing, onClose) }
            if (!wide) Fades(idle && bench.tool == null) { Rail(m, bench, ::use, Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp)) }
        }

        if (wide) Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                Picture()
                bench.writing?.let { if (bench.picking == null) CompositionLocalProvider(LocalBeside provides true) { Writing(bench, it, canvas, Modifier.fillMaxSize()) } }
            }
            Column(Modifier.width(384.dp).fillMaxHeight().padding(end = 16.dp, top = 16.dp, bottom = 16.dp).clip(RoundedCornerShape(18.dp)).background(c.surface)) {
                Row(Modifier.fillMaxWidth().padding(6.dp)) {
                    tools(m).forEach { t ->
                        val on = if (t == Tool.TEXT) bench.writing != null else bench.tool == t
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (on) c.surfaceHighest else Color.Transparent).clickable(role = Role.Tab) { if (bench.writing != null) bench.written(); use(t) }.padding(vertical = 9.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(t.icon, null, tint = if (on) c.text else c.textSecondary, modifier = Modifier.size(19.dp))
                            Text(t.label, style = Fetch.type.meta, color = if (on) c.text else c.textMuted, maxLines = 1, softWrap = false)
                        }
                    }
                }
                CompositionLocalProvider(LocalBeside provides true) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) { if (bench.tool == null) Hint(m) else Panel(bench.tool, m, bench, art, vm, hearing, doors) }
                }
                Box(Modifier.padding(12.dp)) { FetchButton("Next", onNext, Modifier.fillMaxWidth()) }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) { Picture() }
                Row(Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    // What is about words or a drawing lies over this and is see-through.
                    if (bench.writing != null || bench.tool == Tool.DRAW) return@Row
                    bench.draft.song?.let { s ->
                        Row(Modifier.clip(CircleShape).background(c.surfaceHigh).clickable { bench.tool = Tool.SOUND }.padding(horizontal = 13.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(FetchIcons.Music, null, tint = c.textSecondary, modifier = Modifier.size(12.dp))
                            Text(s.name, style = Fetch.type.label, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 7.dp).widthIn(max = 170.dp))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    FetchButton("Next", onNext)
                }
            }
            when {
                bench.picking != null -> Unit
                bench.writing != null -> bench.writing?.let { Writing(bench, it, canvas, Modifier.fillMaxSize()) }
                bench.tool == Tool.DRAW -> Drawing(bench, bench.wet != null)
                bench.tool != null -> Column(Modifier.align(Alignment.BottomCenter).imePadding().fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(c.surface).testTag("story_panel")) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(bench.tool?.label.orEmpty(), style = Fetch.type.title, color = c.text, modifier = Modifier.weight(1f))
                        IconBtn(FetchIcons.Check, "Done", { bench.tool = null }, tint = c.text)
                    }
                    Column(Modifier.fillMaxWidth().heightIn(max = tall * 0.46f).verticalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 14.dp)) { Panel(bench.tool, m, bench, art, vm, hearing, doors) }
                }
            }
        }
        if (bench.picking != null) Text(
            "Touch a colour in the picture", style = Fetch.type.small, color = Color.White,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 18.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
    m.problem?.let { NoticeDialog("That didn't work", it) { m.problem = null } }
}

@Composable
private fun Panel(tool: Tool?, m: Making, bench: Workbench, art: Art, vm: StoriesViewModel, hearing: Hearing, doors: Doors) = when (tool) {
    Tool.FILTERS -> FilterPanel(bench, art)
    Tool.STICKERS -> StickersPanel(bench, vm, doors.photo)
    Tool.SOUND -> SoundPanel(m, bench, art, vm, hearing, doors)
    Tool.FRAME -> FramePanel(m, bench, art)
    Tool.DRAW -> DrawPanel(bench)
    Tool.CUT -> m.film?.let { CutPanel(it, bench, vm) { hearing.film?.state?.at ?: 0f } } ?: Unit
    Tool.TEXT, null -> Unit
}

@Composable
private fun Fades(shown: Boolean, content: @Composable BoxScope.() -> Unit) = AnimatedVisibility(shown, enter = fadeIn(), exit = fadeOut()) { Box(Modifier.fillMaxSize(), content = content) }

/** The way out and back, over the picture. */
@Composable
private fun Head(bench: Workbench, hearing: Hearing, onClose: () -> Unit) = Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Over(FetchIcons.Close, "Close the editor", onClick = onClose)
    if (hearing.film != null) Over(if (hearing.quiet) FetchIcons.Mute else FetchIcons.Volume, if (hearing.quiet) "Turn the sound on" else "Turn the sound off") { hearing.quiet = !hearing.quiet }
    if (bench.canUndo) Over(FetchIcons.Undo, "Undo", onClick = bench::undo)
    if (bench.canRedo) Over(FetchIcons.Redo, "Redo", onClick = bench::redo)
}

/** The tools at the side of the picture. What they are called stands beside them until one was used. */
@Composable
private fun Rail(m: Making, bench: Workbench, onUse: (Tool) -> Unit, modifier: Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(9.dp), horizontalAlignment = Alignment.End) {
    val named = bench.steps == 0
    tools(m).forEach { t ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(named, enter = fadeIn(), exit = fadeOut()) {
                Text(t.label, style = Fetch.type.bodyStrong.copy(shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.7f), Offset(0f, 1f), 10f)), color = Color.White, modifier = Modifier.padding(end = 10.dp))
            }
            Over(t.icon, t.label, onClick = { onUse(t) })
        }
    }
}

/** A round button that can be seen on any photo. */
@Composable
internal fun Over(icon: ImageVector, label: String, on: Boolean = false, size: Dp = 42.dp, enabled: Boolean = true, onClick: () -> Unit) {
    val k by animateFloatAsState(if (on) 1.06f else 1f, label = "on")
    Box(
        Modifier.scale(k).size(size).clip(CircleShape).background(if (on) Color.White else Color.Black.copy(alpha = 0.42f)).clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = if (on) Color.Black else Color.White.copy(alpha = if (enabled) 1f else 0.4f), modifier = Modifier.size(size * 0.48f)) }
}

@Composable
private fun Hint(m: Making) = Text(
    if (Device.PC) "Click the ${m.what} to write on it. Drag things where you want them, make them larger with the wheel and turn them with Shift and the wheel. A click shows a sticker or the song another way."
    else "Tap the ${m.what} to write on it.",
    style = Fetch.type.small, color = Fetch.colors.textMuted, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
)

/** What lies behind buttons at the edge of the picture, so that they can be read. */
internal fun Modifier.dusk(up: Boolean) = background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.62f)).let { if (up) it else it.reversed() }))
