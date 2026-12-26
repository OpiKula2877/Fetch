package com.fetch.feature.conversation

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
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

    fun toggle() = play(!playing)
    fun play(on: Boolean) { going = on; val p = player ?: return; if (on == playing) return; if (on) p.play() else p.pause(); playing = on }
    /** From 0 to 1. */
    fun loud(v: Float) { volume = v; player?.volume = v }
    /** Stays between [start] and [end], in milliseconds, and starts there. */
    fun part(start: Long, end: Long) { from = start; to = end; player?.part(start * 1000, end * 1000) }
    internal fun begin(p: FilmPlayer) { player = p; p.volume = volume; if (to > 0) p.part(from * 1000, to * 1000); playing = going; if (going) p.play() }
    fun seek(to: Float) { player?.seek(to); at = to }
}

@Composable
fun Film(file: File, state: FilmState, modifier: Modifier = Modifier, loop: Boolean = false, tint: FloatArray? = null, onEnd: () -> Unit = {}) {
    val end by rememberUpdatedState(onEnd)
    DisposableEffect(file) {
        val p = FilmPlayer(
            file, loop,
            onReady = { ms, ratio -> state.duration = ms; state.ratio = ratio },
            onPicture = { b, at -> state.picture = b.asImageBitmap(); state.at = at; state.shown = true },
            onEnd = { state.playing = false; state.at = 1f; end() },
            onFail = { state.failed = true; state.playing = false },
            onLoop = { state.turns++ },
        )
        state.begin(p)
        onDispose { p.close(); state.player = null; state.playing = false; state.shown = false }
    }
    val colours = remember(tint) { tint?.let { ColorFilter.colorMatrix(ColorMatrix(it)) } }
    Canvas(modifier) {
        state.picture?.let { drawImage(it, dstSize = IntSize(size.width.toInt(), size.height.toInt()), colorFilter = colours, filterQuality = FilterQuality.Medium) }
    }
}

internal fun firstFrame(f: File): ImageBitmap? = Av.frame(f, 0)?.asImageBitmap()
