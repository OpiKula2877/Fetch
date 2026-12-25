package com.fetch.feature.stories

import android.content.Context
import android.media.MediaPlayer
import com.fetch.core.data.Pcm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One sound at a time, which can stand still and go on. */
class Tune(private val context: Context) {
    private var player: MediaPlayer? = null
    private var turn = 0

    /** Ready to be started with [go]. False if it can't be played, or something else was asked for in the meantime. */
    suspend fun load(file: File): Boolean {
        stop()
        val mine = turn
        val p = MediaPlayer()
        val ok = withContext(Dispatchers.IO) { runCatching { p.setDataSource(file.absolutePath); p.prepare() }.isSuccess }
        if (!ok || mine != turn) { p.release(); return false }
        player = p
        return true
    }

    suspend fun play(pcm: Pcm, onEnd: () -> Unit) {
        val file = withContext(Dispatchers.IO) { File.createTempFile("story", ".wav", context.cacheDir).apply { writeBytes(wav(pcm)) } }
        try { if (load(file)) { player?.setOnCompletionListener { onEnd() }; go() } } finally { file.delete() }
    }

    fun go() { player?.let { runCatching { it.start() } } }
    fun hold() { player?.let { runCatching { if (it.isPlaying) it.pause() } } }
    fun stop() { turn++; player?.let { runCatching { it.stop() }; it.release() }; player = null }

    private fun wav(p: Pcm): ByteArray {
        val bytes = p.samples.size * 2
        return ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + bytes); put("WAVEfmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(p.rate); putInt(p.rate * 2); putShort(2); putShort(16); put("data".toByteArray()); putInt(bytes)
            asShortBuffer().put(p.samples)
        }.array()
    }
}
