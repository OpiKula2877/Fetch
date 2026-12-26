package com.fetch.feature.conversation

import android.content.Context
import android.content.Intent
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import java.io.File

/** Hands a file to another app, for reading only. False when no app can open it. */
fun openElsewhere(context: Context, file: File, mime: String): Boolean = runCatching {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val known = mime.takeIf { it != "application/octet-stream" } ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, known).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
}.isSuccess

/** What a [Film] is doing, and how to tell it to do something else. */
class FilmState {
    var playing by mutableStateOf(false)
    /** From 0 to 1. */
    var at by mutableFloatStateOf(0f)
    var duration by mutableStateOf(0L)
    var ratio by mutableFloatStateOf(0f)
    var failed by mutableStateOf(false)
    internal var player: MediaPlayer? = null
    /** It only listens once it knows its file. */
    private var ready = false

    /** Something can be seen. */
    var shown by mutableStateOf(false)
        internal set
    /** How many times it has begun again by itself. */
    var turns by mutableIntStateOf(0)
        internal set
    /** Whether it should run, also before it can. */
    private var going = true
    private var volume = 1f
    private var from = 0L
    private var to = 0L
    private var last = 0L

    fun toggle() = play(!playing)
    fun play(on: Boolean) { going = on; val p = player ?: return; if (!ready) return; runCatching { if (on) p.start() else if (p.isPlaying) p.pause(); playing = on } }
    /** From 0 to 1. */
    fun loud(v: Float) { volume = v; runCatching { player?.setVolume(v, v) } }
    /** Stays between [start] and [end], in milliseconds, and starts there. */
    fun part(start: Long, end: Long) { from = start; to = end; if (ready) jump(start) }
    private fun jump(ms: Long) { last = ms; runCatching { player?.seekTo(ms, MediaPlayer.SEEK_CLOSEST) } }

    internal fun begin(p: MediaPlayer) {
        ready = true
        runCatching { duration = p.duration.toLong(); p.setVolume(volume, volume); if (from > 0) jump(from); if (going) p.start(); playing = going }
    }
    internal fun gone() { ready = false; player?.release(); player = null; playing = false; shown = false }

    /** Looks where it is, and goes back to where its part begins. */
    internal fun look(loop: Boolean) {
        val p = player ?: return
        if (ready) runCatching {
            if (!p.isPlaying) return
            val now = p.currentPosition.toLong()
            at = now.toFloat() / p.duration.coerceAtLeast(1)
            if (loop && to > 0 && now >= to) { jump(from); turns++ }
            // At the end of the file it went back to the beginning by itself.
            else if (loop && now + 400 < last) { if (from > 0 && now < from - 100) jump(from) else last = now; turns++ }
            else last = now
        }
    }
    fun seek(to: Float) { val p = player ?: return; runCatching { p.seekTo((to * p.duration).toLong(), MediaPlayer.SEEK_CLOSEST); at = to; last = (to * p.duration).toLong() } }
}

@Composable
fun Film(file: File, state: FilmState, modifier: Modifier = Modifier, loop: Boolean = false, tint: FloatArray? = null, onEnd: () -> Unit = {}) {
    val end by rememberUpdatedState(onEnd)
    LaunchedEffect(file) {
        while (true) {
            state.look(loop)
            delay(40)
        }
    }
    DisposableEffect(file) { onDispose { state.gone() } }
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
                            p.setOnPreparedListener { state.begin(it) }
                            p.setOnCompletionListener { if (!loop) { state.playing = false; state.at = 1f; end() } }
                            p.setOnErrorListener { _, _, _ -> state.failed = true; true }
                            p.prepareAsync()
                        }.onFailure { state.failed = true }
                    }
                    override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) = Unit
                    override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { state.gone(); return true }
                    override fun onSurfaceTextureUpdated(t: SurfaceTexture) { state.shown = true }
                }
            }
        },
        update = { v ->
            // Nobody touches the screen while they watch something.
            v.keepScreenOn = state.playing
            if (v.tag !== tint) { v.tag = tint; v.setLayerPaint(tint?.let { Paint().apply { colorFilter = ColorMatrixColorFilter(it) } }) }
        },
        modifier = modifier,
    )
}

internal fun firstFrame(f: File): ImageBitmap? = runCatching {
    val r = MediaMetadataRetriever()
    try { r.setDataSource(f.absolutePath); r.getFrameAtTime(0)?.asImageBitmap() } finally { r.release() }
}.getOrNull()
