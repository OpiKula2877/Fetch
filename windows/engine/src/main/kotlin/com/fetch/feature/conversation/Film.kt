package com.fetch.feature.conversation

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import com.fetch.windows.media.Av
import com.fetch.windows.media.FilmPlayer
import java.io.File

/** Hands a file to whichever program Windows opens it with. Programs themselves are only shown in their folder. */
fun openElsewhere(context: Context, file: File, mime: String): Boolean = runCatching {
    if (file.extension.lowercase() in RUNS) ProcessBuilder("explorer.exe", "/select," + file.absolutePath).start()
    else java.awt.Desktop.getDesktop().open(file)
}.isSuccess

/** Kinds of files that do something by themselves when opened. A chat must never be able to start a program. */
private val RUNS = setOf(
    "exe", "msi", "msix", "appx", "bat", "cmd", "com", "scr", "pif", "ps1", "psm1", "vbs", "vbe", "js", "jse", "wsf", "wsh", "hta", "cpl", "msc", "jar", "lnk", "url", "reg",
    "inf", "gadget", "application", "appref-ms", "iso", "img", "vhd", "vhdx", "chm", "hlp", "scf", "library-ms", "settingcontent-ms", "diagcab", "xll", "dll", "sys", "py", "pyw", "rdp", "search-ms", "website",
)

/** What a [Film] is doing, and how to tell it to do something else. */
class FilmState {
    var playing by mutableStateOf(false)
    /** From 0 to 1. */
    var at by mutableFloatStateOf(0f)
    var duration by mutableStateOf(0L)
    var ratio by mutableFloatStateOf(0f)
    var failed by mutableStateOf(false)
    internal var picture by mutableStateOf<ImageBitmap?>(null)
    internal var player: FilmPlayer? = null

    fun toggle() { val p = player ?: return; if (playing) p.pause() else p.play(); playing = !playing }
    fun seek(to: Float) { player?.seek(to); at = to }
}

@Composable
fun Film(file: File, state: FilmState, modifier: Modifier = Modifier, loop: Boolean = false, onEnd: () -> Unit = {}) {
    val end by rememberUpdatedState(onEnd)
    DisposableEffect(file) {
        val p = FilmPlayer(
            file, loop,
            onReady = { ms, ratio -> state.duration = ms; state.ratio = ratio },
            onPicture = { b, at -> state.picture = b.asImageBitmap(); state.at = at },
            onEnd = { state.playing = false; state.at = 1f; end() },
            onFail = { state.failed = true; state.playing = false },
        )
        state.player = p
        state.playing = true
        p.play()
        onDispose { p.close(); state.player = null; state.playing = false }
    }
    Canvas(modifier) {
        state.picture?.let { drawImage(it, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Medium) }
    }
}

internal fun firstFrame(f: File): ImageBitmap? = Av.frame(f, 0)?.asImageBitmap()
