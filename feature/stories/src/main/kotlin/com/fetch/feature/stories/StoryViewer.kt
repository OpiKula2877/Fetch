package com.fetch.feature.stories

import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.Story
import com.fetch.core.data.StoryRing
import com.fetch.core.data.Wanted
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.NoticeDialog
import com.fetch.core.designsystem.Sfx
import com.fetch.core.designsystem.Time
import com.fetch.core.designsystem.WholeScreen
import com.fetch.core.designsystem.clickableNoRipple
import com.fetch.core.protocol.SongW
import com.fetch.feature.conversation.decodeUpright
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** How long a photo in a story stays. One with a longer sound stays for all of it. */
private const val STAY = 6_000L

private val MOVING = setOf(SongW.SPIN, SongW.BEAT, SongW.WAVE)

/** Where one is among everybody's stories. */
internal data class Spot(val ring: Int, val story: Int)

/** The next story that is still there, or null after the last one. [live] knows which ones are. */
internal fun step(rings: List<StoryRing>, from: Spot, by: Int, live: (String) -> Boolean): Spot? {
    val all = rings.flatMapIndexed { r, ring -> ring.stories.mapIndexed { s, st -> Spot(r, s) to st.id } }
    val at = all.indexOfFirst { it.first == from }
    return (if (by > 0) all.drop(at + 1) else all.take(at.coerceAtLeast(0)).reversed()).firstOrNull { live(it.second) }?.first
}

/**
 * Everybody's stories, starting with those of [start], at [first] if it is there. [archive]: our own photos of the day.
 * [asked]: the comments of this one are asked for, or who gave it a heart. Photos of the day stay until somebody goes on.
 */
@Composable
internal fun StoryViewer(rings: List<StoryRing>, start: Int, vm: StoriesViewModel, onChat: (String) -> Unit, onAdd: () -> Unit, onDismiss: () -> Unit, first: String? = null, archive: Boolean = false, asked: Wanted? = null) {
    val c = Fetch.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var spot by remember { mutableStateOf(Spot(start, rings[start].stories.indexOfFirst { it.id == first }.takeIf { it >= 0 } ?: rings[start].stories.indexOfFirst { !it.seen }.takeIf { it >= 0 && !rings[start].mine } ?: 0)) }
    val ring = rings[spot.ring]
    val story = ring.stories[spot.story]
    val theirs by vm.rings.collectAsStateWithLifecycle()
    val ours by vm.mine.collectAsStateWithLifecycle()
    val me by vm.me.collectAsStateWithLifecycle()
    val face = if (ring.mine) me?.profile?.displayName.orEmpty() else ring.name
    val daily by vm.moments.collectAsStateWithLifecycle()
    val kept by vm.archive.collectAsStateWithLifecycle()
    fun find(id: String): Story? = if (archive) kept?.firstOrNull { it.id == id } else ours.firstOrNull { it.id == id } ?: theirs.firstNotNullOfOrNull { r -> r.stories.firstOrNull { it.id == id } }
        ?: daily?.let { d -> (d.friends + d.mine).firstNotNullOfOrNull { f -> f.ring.stories.firstOrNull { it.id == id } } }
    fun live(id: String) = find(id) != null
    val latest = find(story.id) ?: story
    /** In the archive, and nobody else has it any more. */
    val over = archive && (story.day ?: 0) < vm.today()
    val stays = archive || story.day != null
    val notes by remember(story.id) { vm.notes(story.id) }.collectAsStateWithLifecycle(emptyList())
    /** Null while closed. True: with the keyboard. */
    var comments by remember(story.id) { mutableStateOf(if (asked?.id == story.id && !asked.hearts) false else null) }
    var problem by remember { mutableStateOf<String?>(null) }

    var picture by remember(story.id) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(story.id) { mutableStateOf(false) }
    var again by remember { mutableIntStateOf(0) }
    val gone = remember(story.id) { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    var away by remember { mutableStateOf(false) }
    var viewers by remember { mutableStateOf(asked?.id == story.id && asked.hearts) }
    var deleting by remember { mutableStateOf(false) }
    var reading by remember(story.id) { mutableStateOf(false) }
    var quiet by remember { mutableStateOf(!Sfx.loud(context)) }
    val still = held || away || viewers || deleting || reading || comments != null || problem != null
    val tune = remember { Tune(context) }
    var ready by remember(story.id) { mutableStateOf(false) }
    /** The film of this one, with what lies on top of it. Null for photos, and as long as it isn't here. */
    var film by remember(story.id) { mutableStateOf<Pair<Running, ImageBitmap>?>(null) }
    val runs = film?.first?.state?.takeIf { !it.failed }
    val pull = remember { Animatable(0f) }

    // What is being read needs no notification, neither one that hangs there nor a new one.
    val reads = if (away) null else if (comments != null) false else if (viewers) true else null
    DisposableEffect(story.id, reads) { vm.reading(reads?.let { story.id to it }); onDispose { vm.reading(null) } }
    LaunchedEffect(story.id, reads, notes.size) { if (reads != null) vm.readAbout(story.id, reads) }

    fun go(by: Int) {
        val to = step(rings, spot, by, ::live)
        // Before the first one there is nothing: it starts again.
        if (to != null) spot = to else if (by > 0) onDismiss() else gone.floatValue = 0f
    }
    val move by rememberUpdatedState(::go)

    DisposableEffect(Unit) { onDispose { tune.stop() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { away = true }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { away = false }
    // Taken down, or over, while somebody looks at it.
    val there = live(story.id)
    LaunchedEffect(story.id, there) { if (!there && (if (archive) kept != null else ours.isNotEmpty() || theirs.isNotEmpty() || picture != null)) go(1) }
    LaunchedEffect(story.id, again) {
        failed = false
        tune.stop()
        val file = vm.picture(story.id)
        picture = file?.let { f -> withContext(Dispatchers.IO) { runCatching { decodeUpright(f.readBytes(), 1920) }.getOrNull() } }?.asImageBitmap()
        if (picture == null) { failed = true; return@LaunchedEffect }
        if (!story.mine && !story.seen) vm.seen(story.id)
        if (story.film != null) {
            // Without it one sees how it begins, like everybody whose Fetch doesn't know films.
            val f = vm.film(story.id); val over = f?.let { vm.over(story.id) }?.let { o -> withContext(Dispatchers.IO) { o.readBytes().let { b -> BitmapFactory.decodeByteArray(b, 0, b.size) } } }?.asImageBitmap()
            if (f != null && over != null) film = Running(f) to over
        } else if (story.soundName != null) vm.sound(story.id)?.let { tune.load(it) }
        ready = true
    }
    LaunchedEffect(ready, still, quiet) { if (ready && !still && !quiet) tune.go() else tune.hold() }
    LaunchedEffect(runs, still, quiet) { runs?.loud(if (quiet) 0f else 1f); runs?.play(!still) }
    LaunchedEffect(story.id, ready, still, runs == null) {
        if (!ready || still) return@LaunchedEffect
        // The line above goes by the film itself. It says when it is over.
        if (runs != null) { while (true) { withFrameMillis { }; if (runs.shown) gone.floatValue = runs.at.coerceAtMost(0.999f) } }
        val stay = (if (story.film == null) maxOf(STAY, story.soundMs) else STAY)
        var last = withFrameMillis { it }
        do {
            if (gone.floatValue >= 1f) gone.floatValue = 0f
            while (gone.floatValue < 1f) { val now = withFrameMillis { it }; gone.floatValue += (now - last).coerceAtMost(100) / stay.toFloat(); last = now }
        } while (stays)
        move(1)
    }

    // A photo of the day is only for looking at, unless it is from our own archive.
    WholeScreen(onDismiss, secret = !archive && rings.any { r -> r.stories.any { it.day != null } }) {
        val keys = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { keys.requestFocus() } }
        BoxWithConstraints(
            Modifier.fillMaxSize().background(Color.Black).testTag("story_viewer").focusRequester(keys).onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) { Key.DirectionRight -> move(1); Key.DirectionLeft -> move(-1); Key.Spacebar -> held = !held; else -> return@onPreviewKeyEvent false }
                true
            }.focusable(),
            contentAlignment = Alignment.Center,
        ) {
            val wide = maxWidth > maxHeight * 0.8f
            val low = maxWidth / maxHeight > WIDE / TALL
            val frame = if (wide) Modifier.padding(vertical = 20.dp).aspectRatio(9 / 16f, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(18.dp)) else Modifier.fillMaxSize()
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (wide) IconBtn(FetchIcons.ChevronRight, "Previous story", { move(-1) }, Modifier.padding(end = 14.dp).rotate(180f), tint = c.text)
                Box(frame.graphicsLayer { translationY = pull.value; val k = 1 - (pull.value / size.height).coerceIn(0f, 1f) * 0.25f; scaleX = k; scaleY = k; alpha = 1 - (pull.value / size.height).coerceIn(0f, 0.7f) }) {
                    val small = remember(story.id) { story.small?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() } }
                    film?.takeIf { runs != null }?.let { (r, over) ->
                        val f = story.film ?: return@let
                        Box(Modifier.align(Alignment.Center).aspectRatio(WIDE / TALL, matchHeightConstraintsFirst = low).fillMaxSize()) {
                            Lying(r.file, r.state, f.x, f.y, f.wide, f.tall, f.turn, remember(f) { f.tint?.toFloatArray() }, loop = false) { gone.floatValue = 1f; move(1) }
                            Image(over, null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                        }
                    }
                    if (runs?.shown != true) (picture ?: small)?.let { Image(it, story.title.ifEmpty { "Story" }, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
                    // The record turns and the bars jump for as long as the story runs. Its clock is the same one that fills the line above.
                    story.song?.takeIf { it.kind in MOVING }?.let { s -> (if (runs != null) film?.second else picture)?.let { p ->
                        Canvas(Modifier.align(Alignment.Center).aspectRatio(WIDE / TALL, matchHeightConstraintsFirst = low).fillMaxSize()) {
                            val ms = gone.floatValue * if (story.film == null) maxOf(STAY, story.soundMs) else story.soundMs
                            if (ready) moves(s, p, ms.toLong(), if (story.soundMs > 0) (ms / story.soundMs).coerceAtMost(1f) else 0f)
                        }
                    } }
                    Box(
                        Modifier.fillMaxSize().testTag("story_page").semantics {
                            contentDescription = if (archive) "Photo of ${dated(story.day ?: 0)}" else "Story of ${ring.name}"
                            onClick("Next") { move(1); true }
                            customActions = listOf(CustomAccessibilityAction("Previous") { move(-1); true })
                        }.pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                var pulling = false
                                var end: Offset? = null
                                val quick = withTimeoutOrNull(220) {
                                    while (true) {
                                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                                        end = ch.position
                                        if (!ch.pressed) return@withTimeoutOrNull true
                                        if (abs(ch.position.y - down.position.y) > viewConfiguration.touchSlop) { pulling = true; return@withTimeoutOrNull false }
                                    }
                                    @Suppress("UNREACHABLE_CODE") false
                                }
                                if (quick == true) { move(if (down.position.x < size.width * 0.32f) -1 else 1); return@awaitEachGesture }
                                held = true
                                try {
                                    while (true) {
                                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        end = ch.position
                                        val dy = ch.position.y - down.position.y
                                        if (dy > viewConfiguration.touchSlop) pulling = true
                                        if (pulling) scope.launch { pull.snapTo(dy.coerceAtLeast(0f)) }
                                        ch.consume()
                                        if (!ch.pressed) break
                                    }
                                } finally { held = false }
                                if (pulling && (end?.y ?: 0f) - down.position.y > size.height * 0.16f) onDismiss() else scope.launch { pull.animateTo(0f, tween(180)) }
                            }
                        },
                    )
                    if (failed) Column(Modifier.align(Alignment.Center).padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("This photo isn't here yet", style = Fetch.type.bodyStrong, color = c.text)
                        Spacer(Modifier.height(10.dp))
                        Text("Try again", style = Fetch.type.body, color = c.text, modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).clickable { again++ }.padding(horizontal = 16.dp, vertical = 8.dp))
                    }
                    // Holding a finger on it takes everything away that isn't the picture.
                    if (!held) {
                        Head(ring, face, story, archive, stays, spot.story, { gone.floatValue }, quiet, { quiet = !quiet }, onDismiss, Modifier.align(Alignment.TopCenter).then(if (wide) Modifier else Modifier.statusBarsPadding()))
                        Foot(story, reading, { reading = !reading }, Modifier.align(Alignment.BottomCenter).then(if (wide) Modifier else Modifier.navigationBarsPadding())) {
                            if (ring.mine) {
                                val seen by remember(story.id) { vm.viewers(story.id) }.collectAsStateWithLifecycle(emptyList())
                                val hearts = seen.count { it.liked }
                                if (!archive) Chip(if (seen.isEmpty()) "Nobody has seen it yet" else "Seen by ${seen.size}", FetchIcons.Eye) { viewers = true }
                                // With an older version it was forgotten who saw it.
                                else if (seen.isNotEmpty()) {
                                    Chip("Seen by ${seen.size}", FetchIcons.Eye) { viewers = true }
                                    if (hearts > 0) { Spacer(Modifier.width(6.dp)); Chip(if (hearts == 1) "1 heart" else "$hearts hearts", FetchIcons.HeartFull) { viewers = true } }
                                } else if (over) {
                                    Icon(FetchIcons.Lock, null, tint = Color.White.copy(alpha = 0.75f), modifier = Modifier.size(12.dp))
                                    Text("Only you can see it", style = Fetch.type.meta, color = Color.White.copy(alpha = 0.75f), modifier = Modifier.padding(start = 6.dp))
                                }
                                Spacer(Modifier.weight(1f))
                                if (if (archive && over) notes.isNotEmpty() else latest.open) CommentsBtn(notes.size) { comments = false }
                                if (archive) IconBtn(FetchIcons.Trash, "Delete this photo", { deleting = true }, tint = Color.White)
                                else if (story.day == null) IconBtn(FetchIcons.Plus, "Add another", onAdd, tint = Color.White)
                                if (!archive) IconBtn(FetchIcons.Trash, "Delete this story", { deleting = true }, tint = Color.White)
                                if (viewers) FetchSheet({ viewers = false }) {
                                    Text(if (seen.isEmpty()) "Nobody has seen it yet" else "Seen by ${seen.size}", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                                    if (seen.isEmpty()) Text("Friends who turned read receipts off aren't listed.", style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                                    LazyColumn(Modifier.heightIn(max = 380.dp)) { items(seen, key = { it.id }) { p -> Person(p.name, "${Time.day(p.at)} ${Time.clock(p.at)}", p.avatar, trailing = { if (p.liked) Icon(FetchIcons.HeartFull, "Gave it a heart", tint = c.danger, modifier = Modifier.size(15.dp)) }) } }
                                }
                            } else if (!latest.open) Chip("Message ${ring.name}", FetchIcons.Messages) { onChat(ring.authorId) }
                            else {
                                Text(
                                    "Add a comment", style = Fetch.type.body, color = Color.White.copy(alpha = 0.8f), maxLines = 1,
                                    modifier = Modifier.weight(1f).clip(CircleShape).border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape).clickable { comments = true }.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                IconBtn(if (latest.liked) FetchIcons.HeartFull else FetchIcons.Heart, if (latest.liked) "Take the heart back" else "Give it a heart", { vm.like(story.id, !latest.liked) { problem = it } }, tint = if (latest.liked) c.danger else Color.White)
                                CommentsBtn(notes.size) { comments = false }
                                IconBtn(FetchIcons.Send, "Message ${ring.name}", { onChat(ring.authorId) }, tint = Color.White)
                            }
                        }
                    }
                }
                if (wide) IconBtn(FetchIcons.ChevronRight, "Next story", { move(1) }, Modifier.padding(start = 14.dp), tint = c.text)
            }
        }
        if (deleting && archive && (story.day ?: 0) < vm.today()) ConfirmDialog("Delete this photo?", "Nobody else has it any more, so it is gone for good. Your streak stays as it is.", "Delete", destructive = true, onConfirm = { deleting = false; vm.dropKept(story.id) { problem = it } }, onDismiss = { deleting = false })
        else if (deleting) ConfirmDialog(if (story.day == null) "Delete this story?" else "Delete this photo?", "It disappears for everybody who could see it." + if (story.day == vm.today()) " Today doesn't count for your streak unless you add another one before midnight." else if (story.day != null) " Its day doesn't count for your streak any more." else "", "Delete", destructive = true, onConfirm = { deleting = false; vm.drop(story.id) }, onDismiss = { deleting = false })
        comments?.let { typing -> Comments(story, notes, vm, typing, over) { comments = null } }
        problem?.let { NoticeDialog("That didn't work", it) { problem = null } }
    }
}

@Composable
private fun CommentsBtn(n: Int, onClick: () -> Unit) = Row(
    Modifier.height(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 9.dp).semantics(mergeDescendants = true) { contentDescription = if (n == 1) "1 comment" else "$n comments" },
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
) {
    Icon(FetchIcons.Messages, null, tint = Color.White, modifier = Modifier.size(20.dp))
    if (n > 0) Text("$n", style = Fetch.type.small, color = Color.White, modifier = Modifier.clearAndSetSemantics { })
}

@Composable
private fun Head(ring: StoryRing, face: String, story: Story, archive: Boolean, stays: Boolean, at: Int, gone: () -> Float, quiet: Boolean, onQuiet: () -> Unit, onClose: () -> Unit, modifier: Modifier) =
    Column(modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent))).padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 26.dp)) {
        if (!stays) Canvas(Modifier.fillMaxWidth().padding(end = 8.dp).height(2.5.dp)) {
            val n = ring.stories.size; val gap = (if (n > 12) 2.dp else 4.dp).toPx(); val w = (size.width - gap * (n - 1)) / n
            repeat(n) { i ->
                val x = i * (w + gap)
                drawRoundRect(Color.White.copy(alpha = 0.3f), Offset(x, 0f), Size(w, size.height), CornerRadius(size.height))
                val part = if (i < at) 1f else if (i > at) 0f else gone().coerceIn(0f, 1f)
                if (part > 0) drawRoundRect(Color.White, Offset(x, 0f), Size(w * part, size.height), CornerRadius(size.height))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(face, ring.avatar, size = 32.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(if (archive) dated(story.day ?: 0) else ring.name, style = Fetch.type.bodyStrong, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (archive) taken(story) else whenMade(story) + if (story.mine) " · ${left(story.until)} left" else "", style = Fetch.type.meta, color = Color.White.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (story.soundName != null || story.film?.sound == true) IconBtn(if (quiet) FetchIcons.Mute else FetchIcons.Volume, if (quiet) "Turn the sound on" else "Turn the sound off", onQuiet, tint = Color.White)
            IconBtn(FetchIcons.Close, "Close the story", onClose, tint = Color.White)
        }
    }

@Composable
private fun Foot(story: Story, reading: Boolean, onRead: () -> Unit, modifier: Modifier, buttons: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Column(modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = if (reading) 0.85f else 0.6f)))).padding(start = 14.dp, end = 6.dp, top = 40.dp, bottom = 12.dp)) {
        // Since 1.5.0 it says so itself, on the photo, or nobody is meant to see it.
        story.soundName?.takeIf { story.song == null }?.let { name -> Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(FetchIcons.Music, null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(11.dp))
            Spacer(Modifier.width(6.dp))
            Text(name, style = Fetch.type.meta, color = Color.White.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        } }
        if (story.title.isNotEmpty() || story.about.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 10.dp).clickableNoRipple(onRead).then(if (reading) Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()) else Modifier)) {
            if (story.title.isNotEmpty()) Text(story.title, style = Fetch.type.title, color = Color.White, maxLines = if (reading) 4 else 1, overflow = TextOverflow.Ellipsis)
            if (story.about.isNotEmpty()) Text(story.about, style = Fetch.type.body, color = Color.White.copy(alpha = 0.88f), maxLines = if (reading) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, content = buttons)
    }

@Composable
private fun Chip(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) = Row(
    Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.16f)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    Icon(icon, null, tint = Color.White, modifier = Modifier.size(14.dp))
    Text(text, style = Fetch.type.small, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

internal fun age(at: Long, now: Long = System.currentTimeMillis()): String = (now - at).let { d ->
    when { d < 60_000 -> "just now"; d < 3_600_000 -> "${d / 60_000}m ago"; d < 86_400_000 -> "${d / 3_600_000}h ago"; else -> "${d / 86_400_000}d ago" }
}

/** How long ago, and what their clock said if it differs from ours. */
internal fun whenMade(s: Story): String = listOfNotNull(age(s.at), if (s.mine) null else s.place?.clock(s.at)).joinToString(" · ")

internal fun left(until: Long, now: Long = System.currentTimeMillis()): String = (until - now).coerceAtLeast(0).let { d ->
    when { d < 3_600_000 -> "${d / 60_000 + 1}m"; d < 2 * 86_400_000L -> "${(d + 3_599_999) / 3_600_000}h"; else -> "${(d + 86_399_999) / 86_400_000}d" }
}
