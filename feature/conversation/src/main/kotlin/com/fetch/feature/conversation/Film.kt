package com.fetch.feature.conversation

import android.content.Context
import android.content.Intent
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

internal fun firstFrame(f: File): ImageBitmap? = runCatching {
    val r = MediaMetadataRetriever()
    try { r.setDataSource(f.absolutePath); r.getFrameAtTime(0)?.asImageBitmap() } finally { r.release() }
}.getOrNull()
