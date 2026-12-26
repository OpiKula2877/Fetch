package com.fetch.feature.stories

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.Moments
import com.fetch.core.data.StoryRing
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.NoticeDialog
import com.fetch.core.designsystem.rightClick
import com.fetch.core.protocol.Streaks
import kotlinx.coroutines.delay
import com.fetch.core.protocol.Body
import com.fetch.feature.conversation.FilmScreen
import com.fetch.feature.conversation.SnapScreen

/** Rings of everybody who shows something, ours first, and everything that opens from them. */
@Composable
fun StoriesRow(onOpenConversation: (String) -> Unit, vm: StoriesViewModel = hiltViewModel()) {
    val c = Fetch.colors
    val me by vm.me.collectAsStateWithLifecycle()
    val rings by vm.rings.collectAsStateWithLifecycle()
    val mine by vm.mine.collectAsStateWithLifecycle()
    val moments by vm.moments.collectAsStateWithLifecycle()
    val wanted by vm.wanted.collectAsStateWithLifecycle()
    var daily by remember { mutableStateOf(false) }
    /** The comments of this one are asked for. */
    var first by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    /** What is being added is the photo of the day. */
    var today by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf(false) }
    var filming by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val fonts = LocalFontFamilyResolver.current
    fun make(photo: Uri) = vm.make(photo, fonts, today) { problem = it }
    fun film(video: Uri) = vm.makeFilm(video, fonts) { problem = it }
    val pickFilm = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) film(it) }
    /** What the viewer goes through. It keeps its order while somebody looks. */
    var shown by remember { mutableStateOf<Pair<List<StoryRing>, Int>?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) make(it) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.catchUp() }

    val own = StoryRing(me?.id.orEmpty(), true, "Your story", me?.profile?.avatar, mine)
    Column(Modifier.background(c.veil).testTag("stories")) {
        LazyRow(contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            item(key = "mine") { Ring(own, me?.profile?.displayName.orEmpty(), onHold = { today = false; asking = true }) { if (mine.isEmpty()) { today = false; asking = true } else shown = listOf(own) to 0 } }
            item(key = "daily") { moments?.let { m -> Daily(m, vm) { daily = true } } }
            items(rings, key = { it.authorId }) { r -> Ring(r, r.name, Modifier.animateItem()) { shown = rings to rings.indexOf(r).coerceAtLeast(0) } }
        }
        Hairline()
    }

    LaunchedEffect(wanted, moments, mine, rings) {
        val to = wanted ?: return@LaunchedEffect
        if (moments == null) return@LaunchedEffect
        if (to == MessagingEngine.MOMENTS) daily = true
        // It may have ended since.
        else if (mine.any { it.id == to }) { first = to; shown = listOf(own) to 0 }
        // Somebody named us under one of a friend's.
        else {
            val ring = rings.firstOrNull { r -> r.stories.any { it.id == to } }
            // Right after the start they may not be read yet, and then this begins anew.
            if (ring == null) delay(2_000) else { first = to; shown = listOf(ring) to 0 }
        }
        vm.wanted.value = null
    }

    if (daily) moments?.let { m ->
        MomentsScreen(m, vm, onAdd = { today = true; camera = true }, onOpen = { f ->
            val all = if (f.ring.mine) listOf(f.ring) else m.friends.map { it.ring }.filter { it.stories.isNotEmpty() }
            shown = all to all.indexOfFirst { it.authorId == f.ring.authorId }.coerceAtLeast(0)
        }) { daily = false }
    }
    if (asking) FetchSheet({ asking = false }) {
        ListRow("Take a photo", icon = FetchIcons.Camera, onClick = { asking = false; camera = true })
        ListRow("Record a video", icon = FetchIcons.Video, onClick = { asking = false; filming = true })
        ListRow("Choose a photo", icon = FetchIcons.Image, onClick = { asking = false; pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
        ListRow("Choose a video", icon = FetchIcons.Film, onClick = { asking = false; pickFilm.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) })
    }
    if (camera) SnapScreen(emptyList(), vm::newPhoto, { camera = false; make(Uri.fromFile(it)) }, {}, { problem = if (today) "$it. The photo of the day can only be taken with a camera" else it }, { camera = false })
    if (filming) FilmScreen(Body.Story.MAX_FILM_MS, vm::newFilm, { film(Uri.fromFile(it)) }, { problem = it }, { filming = false })
    vm.making?.let { StoryEditor(it, vm) }
    shown?.let { (list, at) -> StoryViewer(list, at, vm, onChat = { shown = null; first = null; daily = false; vm.chat(it, onOpenConversation) }, onAdd = { shown = null; first = null; today = false; asking = true }, onDismiss = { shown = null; first = null }, first = first) }
    problem?.let { NoticeDialog("That didn't work", it) { problem = null } }
}

/** The way to the photos of the day, with the run we are in. Green while friends have one we haven't seen. */
@Composable
private fun Daily(m: Moments, vm: StoriesViewModel, onClick: () -> Unit) {
    // It may stay on screen over midnight.
    val today by produceState(vm.today()) { while (true) { value = vm.today(); delay(10_000) } }
    val c = Fetch.colors
    val fresh = m.friends.any { it.ring.fresh }
    val now = Streaks.current(m.mine.run, today, 0)
    val missing = Streaks.phase(m.mine.run, today, 0) != Streaks.Phase.DONE
    Column(
        Modifier.width(70.dp).clearAndSetSemantics {
            contentDescription = "Photos of the day, streak of $now" + if (fresh) ", new photos" else ""; role = Role.Button
            onClick { onClick(); true }
        }.combinedClickable(remember { MutableInteractionSource() }, null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(60.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.size(51.dp).clip(CircleShape).background(c.surfaceHigh).border(if (fresh) 2.dp else 0.5.dp, if (fresh) c.live else c.stroke, CircleShape),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Icon(FetchIcons.Flame, null, tint = if (missing) c.textMuted else c.accent, modifier = Modifier.size(if (now > 0) 17.dp else 21.dp))
                if (now > 0) Text("$now", style = Fetch.type.label, color = c.text)
            }
        }
        Spacer(Modifier.height(5.dp))
        Text("Today", style = Fetch.type.label, color = if (fresh) c.text else c.textMuted, maxLines = 1)
    }
}

/** A picture with a ring around it, one part for each story. */
@Composable
private fun Ring(r: StoryRing, face: String, modifier: Modifier = Modifier, onHold: (() -> Unit)? = null, onClick: () -> Unit) {
    val c = Fetch.colors
    val bright = remember(c.accent, c.accent2) { c.accent2?.let { Brush.linearGradient(listOf(c.accent, it)) } ?: SolidColor(c.accent) }
    val what = when { r.mine && r.stories.isEmpty() -> "Add to your story"; r.fresh -> "${r.name}, new story"; else -> if (r.mine) r.name else "${r.name}, story" }
    Column(
        modifier.width(70.dp).clearAndSetSemantics {
            contentDescription = what; role = Role.Button
            onClick { onClick(); true }
            if (onHold != null) onLongClick("Add to your story") { onHold(); true }
        }.combinedClickable(remember { MutableInteractionSource() }, null, onLongClick = onHold, onClick = onClick).rightClick(onHold),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(60.dp).drawBehind {
            val n = r.stories.size
            if (n == 0) return@drawBehind
            val w = 2.dp.toPx(); val side = size.minDimension - w
            // Many stories leave no room for gaps as wide as those between two.
            val gap = if (n == 1) 0f else (150f / n).coerceAtMost(14f)
            val one = 360f / n
            r.stories.forEachIndexed { i, s ->
                val seen = s.seen || r.mine
                drawArc(if (seen) SolidColor(c.strokeStrong) else bright, -90f + i * one + gap / 2, one - gap, false, Offset(w / 2, w / 2), Size(side, side), style = Stroke(if (seen) w * 0.75f else w, cap = StrokeCap.Round))
            }
        }, contentAlignment = Alignment.Center) {
            Avatar(face, r.avatar, size = 51.dp)
            if (r.mine) Box(Modifier.align(Alignment.BottomEnd).size(20.dp).clip(CircleShape).background(c.bg).padding(2.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) {
                Icon(FetchIcons.Plus, null, tint = c.onAccent, modifier = Modifier.size(10.dp))
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(r.name, style = Fetch.type.label, color = if (r.fresh) c.text else c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
