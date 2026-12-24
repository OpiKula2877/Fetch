package com.fetch.feature.calls

import androidx.compose.animation.core.animateDpAsState
import com.fetch.core.model.Unfold
import com.fetch.core.model.CallSide
import com.fetch.core.designsystem.MenuItem
import com.fetch.core.designsystem.BurstHeight
import com.fetch.core.designsystem.BurstMenu
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.call.AudioRoute
import com.fetch.core.call.CallKind
import com.fetch.core.call.CallManager
import com.fetch.core.call.CallPerson
import com.fetch.core.call.CallPhase
import com.fetch.core.call.CallState
import com.fetch.core.call.EndReason
import com.fetch.core.call.LinkState
import com.fetch.core.call.PeerVideo
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchSnackbarHost
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.clickableNoRipple
import kotlinx.coroutines.delay
import org.webrtc.EglBase
import org.webrtc.VideoTrack
import kotlin.math.roundToInt

/** One square in a call: a camera, a shared screen, or a face with rings around it. */
private data class Tile(
    val key: String, val name: String, val avatar: ByteArray?, val track: VideoTrack?, val screen: Boolean, val mirror: Boolean,
    val muted: Boolean, val speaking: Boolean, val note: String?, val initials: String = name,
)

@Composable
fun CallScreen(vm: CallViewModel, small: Boolean, onMinimize: () -> Unit, onShareScreen: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val c = Fetch.colors
    val s = state ?: return Box(Modifier.fillMaxSize().background(c.bg))
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    Box(Modifier.fillMaxSize().background(c.bg)) {
        if (s.phase == CallPhase.INCOMING) Incoming(s, vm) else InCall(s, vm, small, onMinimize, onShareScreen)
        FetchSnackbarHost(snackbar, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp))
    }
}

// ─────────────────────────── ringing ───────────────────────────

@Composable
private fun Incoming(s: CallState, vm: CallViewModel) {
    val c = Fetch.colors
    val context = LocalContext.current
    var camera by remember { mutableStateOf(true) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (context.may(Manifest.permission.RECORD_AUDIO)) vm.accept(camera && context.may(Manifest.permission.CAMERA))
        else vm.say("Fetch needs the microphone for calls. You can allow it in ${Device.SYSTEM}'s settings.")
    }
    fun answer(withCamera: Boolean) {
        camera = withCamera
        val missing = listOfNotNull(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA.takeIf { withCamera && s.video }).filterNot(context::may)
        if (missing.isEmpty()) vm.accept(withCamera) else ask.launch(missing.toTypedArray())
    }
    val caller = s.caller?.name ?: s.title
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(28.dp))
        Text(
            when { s.kind == CallKind.GROUP -> "incoming group call"; s.video -> "incoming video call"; else -> "incoming voice call" },
            style = Fetch.type.meta, color = c.textSecondary,
        )
        Spacer(Modifier.weight(0.8f))
        Presence(caller, s.caller?.avatar, 132.dp, ringing = true, speaking = false)
        Spacer(Modifier.height(28.dp))
        Text(caller, style = Fetch.type.display, color = c.text, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
        Spacer(Modifier.height(6.dp))
        Text(
            if (s.kind == CallKind.GROUP) "in ${s.title}" else "end-to-end encrypted",
            style = Fetch.type.small, color = c.textSecondary,
        )
        Spacer(Modifier.weight(1.2f))
        if (s.video) {
            Text(
                "Answer without camera", style = Fetch.type.bodyStrong, color = c.text,
                modifier = Modifier.clip(CircleShape).clickable(role = Role.Button) { answer(false) }.padding(horizontal = 18.dp, vertical = 12.dp),
            )
            Spacer(Modifier.height(18.dp))
        }
        Row(Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(horizontal = 44.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            RoundButton(FetchIcons.HangUp, "Decline", { vm.decline() }, size = 68.dp, background = c.danger, tint = Color.White)
            RoundButton(if (s.video) FetchIcons.Video else FetchIcons.Phone, "Answer", { answer(true) }, size = 68.dp, background = c.accent, tint = c.onAccent)
        }
        Spacer(Modifier.height(36.dp))
    }
}

// ─────────────────────────── in the call ───────────────────────────

@Composable
private fun InCall(s: CallState, vm: CallViewModel, small: Boolean, onMinimize: () -> Unit, onShareScreen: () -> Unit) {
    val c = Fetch.colors
    val videos by vm.videos.collectAsStateWithLifecycle()
    val mine by vm.localCamera.collectAsStateWithLifecycle()
    val front by vm.frontCamera.collectAsStateWithLifecycle()
    val self by vm.self.collectAsStateWithLifecycle()
    var details by remember { mutableStateOf(false) }
    val egl = remember { vm.calls.egl }

    val others = s.people.map { it.tile(videos[it.id]) }
    val shared = s.people.firstOrNull { it.media.screen && it.link == LinkState.CONNECTED }?.let { p -> videos[p.id]?.let { p.tile(it).copy(key = "screen:${p.id}", name = "${p.name}'s screen", track = it.screen, screen = true, mirror = false) } }
    val me = Tile("me", "You", self?.avatar, mine.takeIf { s.me.camera }, false, front, !s.me.mic, s.speaking, null, initials = self?.displayName ?: "You")
    val single = s.kind == CallKind.DIRECT
    val picture = shared != null || others.any { it.track != null } || (!single && me.track != null)

    // Where controls cover a picture they step aside after a while; a tap brings them back.
    val covered = shared != null || (single && picture)
    var chrome by remember { mutableStateOf(true) }
    var touched by remember { mutableLongStateOf(0L) }
    LaunchedEffect(picture, touched, chrome) {
        if (!picture) chrome = true else if (chrome) { delay(5_000); chrome = false }
    }
    val showChrome = !small && (chrome || !covered || s.phase != CallPhase.ACTIVE)
    val look by vm.look.collectAsStateWithLifecycle()
    val open by vm.open.collectAsStateWithLifecycle()
    val side = look?.callSide ?: CallSide.MIDDLE
    // Unfolded controls get a strip of their own. Folded, all of it belongs to the picture.
    val strip by animateDpAsState(if (open) BurstHeight + 24.dp else 12.dp, tween(320), label = "strip")

    // A mouse brings them back just by moving.
    val awake = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); if (e.type == PointerEventType.Move && e.changes.none { it.pressed }) { chrome = true; touched = e.changes.first().uptimeMillis / 500 } }
        }
    }
    Box(Modifier.fillMaxSize().then(awake).clickableNoRipple { if (picture) { chrome = !chrome; touched++ } }) {
        when {
            small -> Small(s, shared ?: others.firstOrNull { it.track != null } ?: others.maxByOrNull { it.speaking } ?: me, egl)
            shared != null -> Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = 60.dp).navigationBarsPadding()) {
                Video(shared.track, egl, Modifier.weight(1f).fillMaxWidth(), fill = false)
                val faces = (others + me).take(4)
                if (open) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 12.dp, bottom = strip), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    faces.forEach { Face(it, egl, Modifier.weight(1f, fill = false).size(84.dp)) }
                } else Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    // On one line with the button, on both sides of it if it is in the middle.
                    val before = when (side) { CallSide.LEFT -> 0; CallSide.MIDDLE -> (faces.size + 1) / 2; CallSide.RIGHT -> faces.size }
                    faces.take(before).forEach { Face(it, egl, Modifier.size(48.dp)) }
                    Spacer(Modifier.width(52.dp))
                    faces.drop(before).forEach { Face(it, egl, Modifier.size(48.dp)) }
                    if (side == CallSide.MIDDLE && faces.size % 2 == 1) Spacer(Modifier.width(48.dp))
                }
            }
            single && others.firstOrNull()?.track != null -> {
                Video(others.first().track, egl, Modifier.fillMaxSize(), fill = true)
                // Keeps the texts above and below readable on any picture.
                AnimatedVisibility(showChrome, enter = fadeIn(tween(160)), exit = fadeOut(tween(220))) { Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to c.bg.copy(alpha = 0.8f), 0.1f to c.bg.copy(alpha = 0.6f), 0.24f to Color.Transparent, 0.72f to Color.Transparent, 1f to c.bg.copy(alpha = 0.75f)))) }
            }
            single -> Alone(s)
            else -> Grid(others + me, egl, Modifier.fillMaxSize().statusBarsPadding().padding(top = 60.dp).navigationBarsPadding().padding(bottom = if (!open && side == CallSide.LEFT) 72.dp else strip))
        }
        // Under a shared screen we have a square like everybody else.
        if (single && !small && shared == null && me.track != null) Floating(me, egl)
        if (!small) {
            AnimatedVisibility(showChrome, Modifier.align(Alignment.TopCenter), enter = fadeIn(tween(160)), exit = fadeOut(tween(220))) {
                Top(s, named = !single || picture, bright = single && picture, onMinimize, onDetails = { details = true }, onFlip = vm::flip.takeIf { s.me.camera && !Device.PC })
            }
            AnimatedVisibility(s.phase != CallPhase.ENDED, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(160)), exit = fadeOut(tween(220))) {
                Controls(s, vm, open, side, look?.callUnfold ?: Unfold.GLITCH, folds = look?.callFold ?: false, quiet = picture && !chrome && s.phase == CallPhase.ACTIVE, onShareScreen)
            }
        }
    }
    if (details) Details(s) { details = false }
}

private fun CallPerson.tile(video: PeerVideo?) = Tile(
    id, name, avatar, video?.camera?.takeIf { media.camera && link == LinkState.CONNECTED }, false, false,
    muted = link == LinkState.CONNECTED && !media.mic, speaking = speaking,
    note = when (link) {
        LinkState.RINGING -> "ringing"
        LinkState.CONNECTING -> "connecting"
        LinkState.RECONNECTING -> "reconnecting"
        LinkState.CONNECTED -> null
    },
)

@Composable
private fun Top(s: CallState, named: Boolean, bright: Boolean, onMinimize: () -> Unit, onDetails: () -> Unit, onFlip: (() -> Unit)?) {
    val c = Fetch.colors
    // Grey gets lost on somebody's camera picture.
    val quiet = if (bright) c.text else c.textSecondary
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(FetchIcons.ChevronDown, "Back to the app", onMinimize, tint = c.text)
        Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Call details", onClick = onDetails).padding(horizontal = 6.dp, vertical = 4.dp)) {
            // Without a picture the name stands large in the middle already.
            if (named) Text(s.title, style = Fetch.type.title, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(FetchIcons.Lock, "End-to-end encrypted", tint = quiet, modifier = Modifier.size(10.dp))
                Spacer(Modifier.width(5.dp))
                Text(if (named) status(s) else "end-to-end encrypted", style = Fetch.type.meta, color = quiet, maxLines = 1)
            }
        }
        if (onFlip != null) IconBtn(FetchIcons.Flip, "Switch camera", onFlip, tint = c.text)
    }
}

/** The line under the name. Counts up by itself while people talk. */
@Composable
internal fun status(s: CallState): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(s.connectedAt) { while (s.connectedAt != null) { now = System.currentTimeMillis(); delay(1_000 - now % 1_000) } }
    s.ended?.let { return ending(it, s) }
    val people = s.people.count { it.link == LinkState.CONNECTED } + 1
    val time = s.connectedAt?.let { CallManager.duration((now - it).coerceAtLeast(0)) }
    return when (s.phase) {
        CallPhase.OUTGOING -> if (s.reached) "ringing…" else "calling…"
        CallPhase.CONNECTING -> "connecting…"
        CallPhase.ACTIVE -> when {
            s.kind == CallKind.DIRECT && s.people.firstOrNull()?.link == LinkState.RECONNECTING -> "reconnecting…"
            s.kind == CallKind.DIRECT -> time.orEmpty()
            s.people.isEmpty() -> "only you so far"
            else -> listOfNotNull("$people people", time).joinToString(" · ")
        }
        else -> ""
    }
}

private fun ending(r: EndReason, s: CallState) = when (r) {
    EndReason.HUNG_UP -> "call ended"
    EndReason.LEFT -> if (s.kind == CallKind.DIRECT) "${s.title} hung up" else "everyone left"
    EndReason.DECLINED -> if (s.incoming) "declined" else "${s.title} can't talk now"
    EndReason.BUSY -> "${s.title} is in another call"
    EndReason.NO_ANSWER -> "no answer"
    EndReason.MISSED -> "missed"
    EndReason.LOST -> if (s.connectedAt == null) "the two sides couldn't reach each other" else "connection lost"
    EndReason.FULL -> "the call is full"
    EndReason.REMOVED -> "you no longer have access"
    EndReason.ELSEWHERE -> "answered on another device"
}

/** Two people, no picture: a face in the dark, with rings that move when it speaks. */
@Composable
private fun Alone(s: CallState) {
    val c = Fetch.colors
    val p = s.people.firstOrNull()
    Column(Modifier.fillMaxSize().padding(bottom = 90.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Presence(s.title, p?.avatar ?: s.avatar, 148.dp, ringing = s.phase == CallPhase.OUTGOING || s.phase == CallPhase.CONNECTING, speaking = p?.speaking == true)
        Spacer(Modifier.height(30.dp))
        Text(s.title, style = Fetch.type.display, color = c.text, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
        Spacer(Modifier.height(6.dp))
        Text(status(s), style = Fetch.type.mono, color = c.textSecondary, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp).testTag("call_status"))
        Spacer(Modifier.height(10.dp))
        Row(Modifier.height(18.dp), verticalAlignment = Alignment.CenterVertically) {
            if (s.me.screen) {
                Icon(FetchIcons.ScreenShare, null, tint = c.text, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(6.dp))
                Text("${s.title} sees your screen", style = Fetch.type.small, color = c.text)
            } else if (p != null && p.link == LinkState.CONNECTED && !p.media.mic) {
                Icon(FetchIcons.MicOff, null, tint = c.textSecondary, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(6.dp))
                Text("${p.name} is muted", style = Fetch.type.small, color = c.textSecondary)
            }
        }
    }
}

/** An avatar with hairline rings: they travel outwards while it rings and swell with the voice. */
@Composable
internal fun Presence(name: String, avatar: ByteArray?, size: Dp, ringing: Boolean, speaking: Boolean) {
    val c = Fetch.colors
    val loop = rememberInfiniteTransition(label = "rings")
    val phase by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(2_600, easing = LinearEasing), RepeatMode.Restart), label = "phase")
    val voice by animateFloatAsState(if (speaking) 1f else 0f, tween(180), label = "voice")
    Box(Modifier.size(size * 2.1f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val inner = size.toPx() / 2
            val room = this.size.minDimension / 2 - inner
            if (ringing) repeat(3) { i ->
                val t = (phase + i / 3f) % 1f
                drawCircle(c.text.copy(alpha = 0.34f * (1 - t)), inner + room * t, style = Stroke(1.dp.toPx()))
            } else repeat(3) { i ->
                // Dotted orbits; quiet ones barely show.
                val r = inner + 10.dp.toPx() + i * 14.dp.toPx() * (0.6f + 0.4f * voice)
                val dot = 1.5.dp.toPx()
                drawCircle(
                    c.text.copy(alpha = (0.16f + 0.5f * voice) / (i + 1)), r,
                    style = Stroke(dot, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dot, dot * (3 + i * 2)), phase * dot * (4 + i * 2) * if (i % 2 == 0) 4 else -4)),
                )
            }
        }
        Avatar(name, avatar, size = size)
    }
}

/** Splits the space so that squares stay as large as they can. */
@Composable
private fun Grid(tiles: List<Tile>, egl: EglBase.Context, modifier: Modifier) {
    BoxWithConstraints(modifier.padding(horizontal = 10.dp)) {
        val wide = maxWidth > maxHeight
        val columns = when {
            tiles.size <= 1 -> 1
            tiles.size <= 2 -> if (wide) 2 else 1
            tiles.size <= 4 -> 2
            else -> if (wide) 4 else 2
        }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.chunked(columns).forEach { row ->
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { Face(it, egl, Modifier.weight(1f).fillMaxSize()) }
                }
            }
        }
    }
}

@Composable
private fun Face(t: Tile, egl: EglBase.Context, modifier: Modifier) {
    val c = Fetch.colors
    val shape = RoundedCornerShape(18.dp)
    val edge by animateColorAsState(if (t.speaking) c.text else c.stroke, tween(160), label = "edge")
    BoxWithConstraints(modifier.clip(shape).background(c.surface).border(if (t.speaking) 1.5.dp else 0.5.dp, edge, shape), contentAlignment = Alignment.Center) {
        val tight = maxHeight < 120.dp
        if (t.track != null) Video(t.track, egl, Modifier.fillMaxSize(), fill = !t.screen, mirror = t.mirror)
        else Avatar(t.initials, t.avatar, size = (minOf(maxWidth, maxHeight) * 0.42f).coerceIn(32.dp, 96.dp))
        if (maxWidth < 60.dp) { if (t.muted) Icon(FetchIcons.MicOff, "${t.name}, muted", tint = c.text, modifier = Modifier.align(Alignment.BottomEnd).padding(3.dp).clip(CircleShape).background(c.bg.copy(alpha = 0.72f)).padding(3.dp).size(9.dp)) }
        else Row(
            Modifier.align(Alignment.BottomStart).padding(if (tight) 5.dp else 8.dp).clip(CircleShape).background(c.bg.copy(alpha = 0.72f)).padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (t.muted) { Icon(FetchIcons.MicOff, "Muted", tint = c.text, modifier = Modifier.size(11.dp)); Spacer(Modifier.width(4.dp)) }
            Text(if (tight || t.note == null) t.name else "${t.name} · ${t.note}", style = Fetch.type.label, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Our own camera in a call between two: a small picture that can be pushed out of the way. */
@Composable
private fun Floating(me: Tile, egl: EglBase.Context) {
    val c = Fetch.colors
    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        var at by remember { mutableStateOf<Offset?>(null) }
        val density = androidx.compose.ui.platform.LocalDensity.current
        // A phone is held upright, a computer's camera is wide.
        val shape = if (Device.PC) DpSize(208.dp, 117.dp) else DpSize(104.dp, 148.dp)
        val (pw, ph) = with(density) { shape.width.toPx() to shape.height.toPx() }
        val edge = with(density) { 12.dp.toPx() }
        val spot = at ?: Offset(w - pw - edge, with(density) { 68.dp.toPx() })
        Box(
            Modifier.offset { IntOffset(spot.x.roundToInt(), spot.y.roundToInt()) }
                .size(shape)
                .pointerInput(w, h) {
                    detectDragGestures(
                        onDragEnd = { at = at?.let { Offset(if (it.x + pw / 2 < w / 2) edge else w - pw - edge, it.y) } },
                    ) { change, by ->
                        change.consume()
                        val from = at ?: spot
                        at = Offset((from.x + by.x).coerceIn(edge, w - pw - edge), (from.y + by.y).coerceIn(edge, h - ph - edge))
                    }
                }
                .clip(RoundedCornerShape(16.dp)).background(c.surface).border(0.5.dp, c.strokeStrong, RoundedCornerShape(16.dp)),
        ) { Video(me.track, egl, Modifier.fillMaxSize(), mirror = me.mirror) }
    }
}

/** What's left of the call in Android's small floating window. */
@Composable
private fun Small(s: CallState, t: Tile, egl: EglBase.Context) {
    val c = Fetch.colors
    if (t.track != null) Video(t.track, egl, Modifier.fillMaxSize(), fill = !t.screen, mirror = t.mirror)
    else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Avatar(t.initials, t.avatar, size = 56.dp)
        Spacer(Modifier.height(8.dp))
        Text(status(s), style = Fetch.type.meta, color = c.text)
    }
}

// ─────────────────────────── controls ───────────────────────────

@Composable
private fun Controls(s: CallState, vm: CallViewModel, open: Boolean, side: CallSide, style: Unfold, folds: Boolean, quiet: Boolean, onShareScreen: () -> Unit) {
    val c = Fetch.colors
    val context = LocalContext.current
    val routes by vm.routes.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    var board by remember { mutableStateOf(false) }
    val heard by vm.heard.collectAsStateWithLifecycle()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.setCamera(true) else vm.say("Without the camera permission others can't see you.")
    }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedVisibility(heard != null, enter = fadeIn(tween(120)), exit = fadeOut(tween(400))) {
            var last by remember { mutableStateOf(heard) }
            if (heard != null) last = heard
            Row(Modifier.padding(bottom = 8.dp).clip(CircleShape).background(c.surfaceHighest).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(FetchIcons.Volume, null, tint = c.textSecondary, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(6.dp))
                Text("${last?.who} · ${last?.sound}", style = Fetch.type.small, color = c.text, maxLines = 1)
            }
        }
        if (!s.maySpeak && !quiet) {
            Text(
                "You can listen here. Speaking needs a role that allows it.", style = Fetch.type.small, color = c.text, textAlign = TextAlign.Center,
                modifier = Modifier.clip(CircleShape).background(c.bg.copy(alpha = 0.72f)).padding(horizontal = 12.dp, vertical = 6.dp),
            )
            Spacer(Modifier.height(8.dp))
        }
        val items = buildList {
            add(MenuItem(if (s.me.mic) FetchIcons.Mic else FetchIcons.MicOff, if (s.me.mic) "Mute" else "Unmute", on = !s.me.mic, enabled = s.maySpeak, voice = s.me.mic && s.speaking, key = "M") { vm.setMic(!s.me.mic) })
            add(MenuItem(if (s.me.camera) FetchIcons.Video else FetchIcons.VideoOff, "Camera", on = s.me.camera, enabled = s.maySpeak, key = "V") {
                if (s.me.camera) vm.setCamera(false) else if (context.may(Manifest.permission.CAMERA)) vm.setCamera(true) else ask.launch(Manifest.permission.CAMERA)
            })
            add(MenuItem(FetchIcons.ScreenShare, if (s.me.screen) "Stop" else "Share", on = s.me.screen, enabled = s.maySpeak) { if (s.me.screen) vm.stopScreen() else onShareScreen() })
            // On a computer Windows decides where the sound goes.
            if (!Device.PC) add(MenuItem(routes.current.icon(), routes.current.label(), on = routes.current == AudioRoute.SPEAKER) {
                if (routes.available.size > 2) choosing = true
                else routes.available.firstOrNull { it != routes.current }?.let(vm.calls.audio::choose)
            })
            add(MenuItem(FetchIcons.Music, "Sounds", enabled = s.maySpeak && s.live) { board = true })
            add(MenuItem(FetchIcons.HangUp, if (s.kind == CallKind.DIRECT) "End" else "Leave", ends = true) { vm.hangUp() })
        }
        BurstMenu(items, open, vm::setOpen, side, style, Modifier.widthIn(max = 720.dp).testTag("call_controls"), quiet = quiet, muted = !s.me.mic, sharing = s.me.screen, folds = folds)
    }
    if (board) BoardSheet(s, vm) { board = false }
    if (choosing) FetchSheet(onDismiss = { choosing = false }) {
        routes.available.forEach { r ->
            ListRow(r.label(), icon = r.icon(), onClick = { vm.calls.audio.choose(r); choosing = false }, trailing = {
                if (r == routes.current) Icon(FetchIcons.Check, "In use", tint = c.text, modifier = Modifier.size(16.dp))
            })
        }
    }
}

private fun AudioRoute.icon() = when (this) {
    AudioRoute.EARPIECE -> FetchIcons.Earpiece
    AudioRoute.SPEAKER -> FetchIcons.Volume
    AudioRoute.WIRED -> FetchIcons.Headphones
    AudioRoute.BLUETOOTH -> FetchIcons.Bluetooth
}

private fun AudioRoute.label() = when (this) {
    AudioRoute.EARPIECE -> "Phone"
    AudioRoute.SPEAKER -> "Speaker"
    AudioRoute.WIRED -> "Headset"
    AudioRoute.BLUETOOTH -> "Bluetooth"
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit, background: Color, tint: Color, size: Dp = 50.dp, enabled: Boolean = true) {
    val c = Fetch.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(size).clip(CircleShape).background(if (enabled) background else c.surfaceHigh).clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, label, tint = if (enabled) tint else c.icon, modifier = Modifier.size(size * 0.42f)) }
        Spacer(Modifier.height(6.dp))
        Text(label, style = Fetch.type.label, color = if (enabled) c.text else c.textMuted, maxLines = 1)
    }
}

/** How each person is connected, in words. */
@Composable
private fun Details(s: CallState, onDismiss: () -> Unit) {
    val c = Fetch.colors
    FetchSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text("End-to-end encrypted", style = Fetch.type.title, color = c.text)
            Spacer(Modifier.height(4.dp))
            Text("Sound and picture go from device to device, locked with keys only those devices have. Nobody in between can listen, the server's host included.", style = Fetch.type.small, color = c.textSecondary)
        }
        s.people.forEach { p ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(p.name, p.avatar, size = 32.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = Fetch.type.body, color = c.text)
                    Text(
                        when {
                            p.link == LinkState.RINGING -> "Ringing"
                            p.link == LinkState.CONNECTING -> "Connecting"
                            p.link == LinkState.RECONNECTING -> "Reconnecting"
                            p.direct == true -> "Direct, device to device"
                            p.direct == false -> "Through a TURN server"
                            else -> "Connected"
                        },
                        style = Fetch.type.small, color = c.textSecondary,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}
