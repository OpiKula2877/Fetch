package com.fetch.feature.conversation

import android.content.Context
import android.content.Intent
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import android.webkit.MimeTypeMap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.call.FileState
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.model.Message
import com.fetch.core.protocol.Fx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** 0:07, 12:30 or 1:02:03. */
fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

fun fileSize(bytes: Long): String = when {
    bytes < 1_000 -> "$bytes B"
    bytes < 1_000_000 -> "${bytes / 1_000} KB"
    bytes < 1_000_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1e6)
    else -> String.format(Locale.US, "%.2f GB", bytes / 1e9)
}

// ───────────────────────── files ─────────────────────────

/** A file or a video somebody offers. Nothing is loaded before it is asked for. */
@Composable
internal fun FileBody(m: Message, fx: Fx.File, fg: Color, sub: Color, cb: BubbleCallbacks) {
    val chat = LocalChat.current
    val states by (chat?.files ?: return).collectAsStateWithLifecycle()
    val a = m.attachment ?: return
    val state = states[fx.hash] ?: FileState(FileState.Stage.OFFERED)
    val ready = state.stage == FileState.Stage.READY && state.path != null
    val busy = state.stage == FileState.Stage.WAITING || state.stage == FileState.Stage.LOADING
    val part = if (a.size > 0) (state.done.toFloat() / a.size).coerceIn(0f, 1f) else 0f
    val video = a.mime.startsWith("video")
    val press = {
        when {
            ready -> cb.onOpenFile(m, File(state.path!!))
            busy -> chat.cancelDownload(fx.hash)
            else -> chat.download(m)
        }
        Unit
    }
    val status = when (state.stage) {
        FileState.Stage.READY -> fileSize(a.size) + (a.durationMs?.let { " · ${clock(it)}" } ?: "")
        FileState.Stage.LOADING -> "${fileSize(state.done)} of ${fileSize(a.size)}" + (state.from?.let { " · from $it" } ?: "")
        FileState.Stage.WAITING -> if (state.done > 0) "${fileSize(state.done)} of ${fileSize(a.size)} · waiting for someone who has it" else "waiting for someone who has it"
        FileState.Stage.OFFERED -> fileSize(a.size) + (a.durationMs?.let { " · ${clock(it)}" } ?: "") + if (state.done > 0) " · paused" else ""
    }
    val action = if (ready) (if (video) FetchIcons.Play else kindIcon(a.mime)) else if (busy) FetchIcons.Close else FetchIcons.Download
    val label = if (ready) "Open ${fx.name}" else if (busy) "Stop loading ${fx.name}" else "Download ${fx.name}"
    val picture = remember(fx.preview) { fx.preview?.let { runCatching { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() } }
    if (picture != null) {
        val ratio = ((a.width ?: picture.width).toFloat() / (a.height ?: picture.height)).coerceIn(0.6f, 1.9f)
        Column(Modifier.padding(3.dp).width(240.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(15.dp)).combinedClickable(onClickLabel = label, onLongClick = { cb.onLongPress(m) }, onClick = press), contentAlignment = Alignment.Center) {
                Image(picture, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = if (ready) 0.08f else 0.32f)))
                if (!ready || video) FileKnob(action, label, if (busy) part else null, Color.White, Color.Black.copy(alpha = 0.55f), press, 46.dp)
            }
            Text(fx.name, style = Fetch.type.label, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 9.dp, end = 9.dp, top = 7.dp))
            Text(status, style = Fetch.type.meta, color = sub, modifier = Modifier.padding(horizontal = 9.dp))
        }
    } else {
        Row(Modifier.padding(start = 8.dp, end = 12.dp, top = 8.dp).width(236.dp), verticalAlignment = Alignment.CenterVertically) {
            FileKnob(action, label, if (busy) part else null, fg, fg.copy(alpha = 0.1f), press, 40.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(fx.name, style = Fetch.type.bodyStrong, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(status, style = Fetch.type.meta, color = sub)
            }
        }
    }
}

/** The round button of a file, with how far it got around its edge. */
@Composable
private fun FileKnob(icon: ImageVector, label: String, part: Float?, fg: Color, bg: Color, onClick: () -> Unit, size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(bg).clickable(onClick = onClick).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        if (part != null) Canvas(Modifier.matchParentSize().padding(2.dp)) {
            val w = 2.dp.toPx()
            val s = Size(this.size.width - w, this.size.height - w)
            drawArc(fg.copy(alpha = 0.2f), 0f, 360f, false, Offset(w / 2, w / 2), s, style = Stroke(w))
            drawArc(fg, -90f, 360f * part.coerceAtLeast(0.02f), false, Offset(w / 2, w / 2), s, style = Stroke(w, cap = StrokeCap.Round))
        }
        Icon(icon, null, tint = fg, modifier = Modifier.size(size * 0.4f))
    }
}

private fun kindIcon(mime: String): ImageVector = when {
    mime.startsWith("image") -> FetchIcons.Image
    mime.startsWith("video") -> FetchIcons.Video
    mime.startsWith("audio") -> FetchIcons.Music
    else -> FetchIcons.File
}

/** Hands a file to another app, for reading only. False when no app can open it. */
fun openElsewhere(context: Context, file: File, mime: String): Boolean = runCatching {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val known = mime.takeIf { it != "application/octet-stream" } ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, known).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
}.isSuccess

// ───────────────────────── playing videos ─────────────────────────

/** What a [Film] is doing, and how to tell it to do something else. */
class FilmState {
    var playing by mutableStateOf(false)
    /** From 0 to 1. */
    var at by mutableFloatStateOf(0f)
    var duration by mutableStateOf(0L)
    var ratio by mutableFloatStateOf(0f)
    var failed by mutableStateOf(false)
    internal var player: MediaPlayer? = null

    fun toggle() { val p = player ?: return; runCatching { if (p.isPlaying) p.pause() else p.start(); playing = p.isPlaying } }
    fun seek(to: Float) { val p = player ?: return; runCatching { p.seekTo((to * p.duration).toLong(), MediaPlayer.SEEK_CLOSEST); at = to } }
}

@Composable
fun Film(file: File, state: FilmState, modifier: Modifier = Modifier, loop: Boolean = false, onEnd: () -> Unit = {}) {
    val end by rememberUpdatedState(onEnd)
    LaunchedEffect(file) {
        while (true) {
            state.player?.let { p -> runCatching { if (p.isPlaying) state.at = p.currentPosition.toFloat() / p.duration.coerceAtLeast(1) } }
            delay(40)
        }
    }
    DisposableEffect(file) { onDispose { state.player?.release(); state.player = null; state.playing = false } }
    AndroidView(
        factory = { context ->
            TextureView(context).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) {
                        val p = MediaPlayer()
                        state.player = p
                        runCatching {
                            p.setDataSource(file.absolutePath)
                            p.setSurface(Surface(t))
                            p.isLooping = loop
                            p.setOnVideoSizeChangedListener { _, vw, vh -> if (vh > 0) state.ratio = vw.toFloat() / vh }
                            p.setOnPreparedListener { state.duration = it.duration.toLong(); it.start(); state.playing = true }
                            p.setOnCompletionListener { if (!loop) { state.playing = false; state.at = 1f; end() } }
                            p.setOnErrorListener { _, _, _ -> state.failed = true; true }
                            p.prepareAsync()
                        }.onFailure { state.failed = true }
                    }
                    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) = Unit
                    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { state.player?.release(); state.player = null; state.playing = false; return true }
                    override fun onSurfaceTextureUpdated(t: SurfaceTexture) = Unit
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
fun FilmViewer(file: File, name: String, onDismiss: () -> Unit) {
    val state = remember(file) { FilmState() }
    var controls by remember { mutableStateOf(true) }
    LaunchedEffect(controls, state.playing) { if (controls && state.playing) { delay(2_800); controls = false } }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { controls = !controls } }, contentAlignment = Alignment.Center) {
            Film(file, state, if (state.ratio > 0) Modifier.aspectRatio(state.ratio) else Modifier.fillMaxWidth().aspectRatio(16 / 9f))
            if (state.failed) Text("This phone can't play that video. Save a copy and try another app.", style = Fetch.type.small, color = Color.White, modifier = Modifier.padding(40.dp))
            if (controls || !state.playing) {
                Row(Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.4f)).statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(FetchIcons.Close, "Close", onDismiss, tint = Color.White)
                    Text(name, style = Fetch.type.label, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp))
                }
                Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.4f)).navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(if (state.playing) FetchIcons.Pause else FetchIcons.Play, if (state.playing) "Pause" else "Play", state::toggle, tint = Color.White)
                    Text(clock((state.duration * state.at).toLong()), style = Fetch.type.meta, color = Color.White)
                    Canvas(
                        Modifier.weight(1f).height(32.dp).padding(horizontal = 10.dp).semantics { contentDescription = "Position" }
                            .pointerInput(Unit) { detectTapGestures { state.seek((it.x / size.width).coerceIn(0f, 1f)) } }
                            .pointerInput(Unit) { detectHorizontalDragGestures { ch, _ -> state.seek((ch.position.x / size.width).coerceIn(0f, 1f)) } },
                    ) {
                        val h = 2.dp.toPx(); val y = (size.height - h) / 2
                        drawRoundRect(Color.White.copy(alpha = 0.3f), Offset(0f, y), Size(size.width, h), CornerRadius(h))
                        drawRoundRect(Color.White, Offset(0f, y), Size(size.width * state.at, h), CornerRadius(h))
                        drawCircle(Color.White, 5.dp.toPx(), Offset(size.width * state.at, size.height / 2))
                    }
                    Text(clock(state.duration), style = Fetch.type.meta, color = Color.White, modifier = Modifier.padding(end = 10.dp))
                }
            }
        }
    }
}

// ───────────────────────── round messages ─────────────────────────

/** Fills a circle with something that is taller or wider than it. */
internal fun Modifier.cover(side: Dp, ratio: Float): Modifier = if (ratio >= 1) requiredSize(side * ratio, side) else requiredSize(side, side / ratio)

@Composable
internal fun RoundBody(m: Message, cb: BubbleCallbacks) {
    val c = Fetch.colors
    val side = 208.dp
    var file by remember(m.id) { mutableStateOf<File?>(null) }
    var still by remember(m.id) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(m.id) { mutableStateOf(false) }
    var on by remember(m.id) { mutableStateOf(false) }
    val film = remember(m.id) { FilmState() }
    LaunchedEffect(m.id, m.attachment?.localPath) {
        failed = false
        val f = cb.load(m)
        if (f == null) { failed = true; return@LaunchedEffect }
        still = withContext(Dispatchers.IO) { firstFrame(f) }
        file = f
    }
    val ratio = m.attachment?.let { a -> val w = a.width ?: 0; val h = a.height ?: 0; if (w > 0 && h > 0) w.toFloat() / h else null } ?: 0.75f
    Box(Modifier.padding(4.dp).size(side + 8.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(side).clip(CircleShape).background(c.surfaceHigh)
                .combinedClickable(onClickLabel = "Play video message", onLongClick = { cb.onLongPress(m) }) { if (!on) on = file != null else film.toggle() },
            contentAlignment = Alignment.Center,
        ) {
            still?.let { Image(it, "Video message", contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
            val f = file
            if (on && f != null) Film(f, film, Modifier.cover(side, if (film.ratio > 0) film.ratio else ratio)) { on = false; film.at = 0f }
            if (failed) Text("Video unavailable", style = Fetch.type.meta, color = c.textMuted)
            else if (f == null) Text("decrypting…", style = Fetch.type.meta, color = c.textMuted)
            else if (!on || !film.playing) Box(Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) { Icon(FetchIcons.Play, null, tint = Color.White, modifier = Modifier.size(17.dp)) }
        }
        Canvas(Modifier.size(side + 6.dp)) {
            drawCircle(c.stroke, style = Stroke(1.dp.toPx()))
            if (on) drawArc(c.text, -90f, 360f * film.at, false, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        }
        Text(
            clock(((m.attachment?.durationMs ?: 0) * if (on) 1 - film.at else 1f).toLong()), style = Fetch.type.meta, color = Color.White,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

internal fun firstFrame(f: File): ImageBitmap? = runCatching {
    val r = MediaMetadataRetriever()
    try { r.setDataSource(f.absolutePath); r.getFrameAtTime(0)?.asImageBitmap() } finally { r.release() }
}.getOrNull()
