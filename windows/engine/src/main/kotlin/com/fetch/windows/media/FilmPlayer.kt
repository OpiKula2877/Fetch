package com.fetch.windows.media

import android.graphics.Bitmap
import com.fetch.core.data.Mixer
import java.io.File
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

/**
 * Plays a video: one thread for the sound, one for the picture, which waits for the sound to get there. Without
 * sound, or without speakers, the picture goes by the clock. All callbacks come on the window's thread.
 */
class FilmPlayer(
    private val file: File, private val loop: Boolean,
    private val onReady: (durationMs: Long, ratio: Float) -> Unit, private val onPicture: (Bitmap, at: Float) -> Unit, private val onEnd: () -> Unit, private val onFail: () -> Unit,
    private val onLoop: () -> Unit = {},
) {
    private val lock = Object()
    /** From 0 to 1. */
    @Volatile var volume = 1f
    /** Only this part of the file is played, in microseconds. */
    @Volatile private var first = 0L
    @Volatile private var end = Long.MAX_VALUE
    @Volatile private var playing = false
    @Volatile private var closed = false
    /** Goes up with every jump; whatever was read before belongs to the past. */
    @Volatile private var turn = 0
    private var target = 0L
    @Volatile private var line: SourceDataLine? = null
    private var hasSound = true
    private var soundBase = 0L
    private var soundFrom = 0L
    private var soundTurn = -1
    private var soundOver = false
    private var clockAt = 0L
    private var clockFrom = 0L

    init {
        thread(name = "fetch-film-sound", isDaemon = true) {
            runCatching(::sound)
            synchronized(lock) {
                if (line == null) hasSound = false
                else if (!soundOver) { clockAt = clock(); clockFrom = System.nanoTime(); soundOver = true }
                lock.notifyAll()
            }
        }
        thread(name = "fetch-film", isDaemon = true) { runCatching(::pictures).onFailure { ui { onFail() } } }
    }

    private fun ui(block: () -> Unit) = SwingUtilities.invokeLater { if (!closed) block() }

    fun play() = synchronized(lock) {
        if (ended) { ended = false; jump(first) }
        playing = true; clockFrom = System.nanoTime(); line?.start(); lock.notifyAll()
    }

    fun pause() = synchronized(lock) { clockAt = clock(); playing = false; clockFrom = System.nanoTime(); line?.stop(); Unit }

    fun seek(to: Float) = synchronized(lock) { ended = false; jump((to * durationUs).toLong()) }

    /** Stays between [from] and [to], in microseconds, and starts there. */
    fun part(from: Long, to: Long) = synchronized(lock) { first = from; end = to; ended = false; jump(from) }

    fun close() {
        synchronized(lock) { closed = true; lock.notifyAll() }
        runCatching { line?.stop(); line?.flush(); line?.close() }
    }

    @Volatile private var ended = false
    @Volatile private var durationUs = 1L

    private fun jump(us: Long) {
        target = us; turn++; soundOver = false; clockAt = us; clockFrom = System.nanoTime()
        line?.flush()
        lock.notifyAll()
    }

    /** How far we are, in microseconds. */
    private fun clock(): Long = synchronized(lock) {
        val l = line
        if (hasSound && l != null && soundTurn == turn && !soundOver) soundBase + (l.longFramePosition - soundFrom) * 1_000_000 / l.format.sampleRate.toLong()
        else if (hasSound && (l == null || soundTurn != turn)) clockAt
        else clockAt + if (playing) (System.nanoTime() - clockFrom) / 1000 else 0
    }

    private fun sound() {
        val d = runCatching { Decoder(file, sound = true) }.getOrNull() ?: return
        d.use {
            val rate = 48_000
            val l = runCatching { AudioSystem.getSourceDataLine(line(rate, 2)).also { it.open(line(rate, 2), rate / 5 * 4) } }.getOrNull() ?: return
            line = l
            synchronized(lock) { if (playing) l.start() }
            var mine = 0
            var mixer = Mixer(rate, 2)
            var first = true
            while (!closed) {
                if (turn != mine) { synchronized(lock) { mine = turn; d.seek(target) }; mixer.close(); mixer = Mixer(rate, 2); first = true }
                val f = d.next()
                if (f == null) {
                    if (!closed && turn == mine) l.drain()
                    // From here the picture goes on by itself, if it is longer.
                    synchronized(lock) { if (turn == mine) { clockAt = clock(); clockFrom = System.nanoTime(); soundOver = true }; while (!closed && turn == mine) lock.wait() }
                    continue
                }
                val at = d.timeUs(f)
                val s = mixer.mix(f)
                if (at < (if (turn == mine) target else 0) - 20_000 && first) continue
                if (first) synchronized(lock) { if (turn == mine) { first = false; soundFrom = l.longFramePosition; soundBase = at; soundTurn = mine } }
                synchronized(lock) { while (!playing && !closed && turn == mine) lock.wait() }
                if (closed || turn != mine) continue
                val v = volume
                if (v < 1f) for (i in s.indices) s[i] = (s[i] * v).toInt().toShort()
                l.write(bytes(s, 0, s.size), 0, s.size * 2)
            }
            mixer.close()
        }
    }

    private fun pictures() {
        Decoder(file, sound = false).use { d ->
            durationUs = d.durationUs.coerceAtLeast(1)
            val w = d.context.width(); val h = d.context.height()
            ui { onReady(durationUs / 1000, if (d.rotation % 180 == 0) w.toFloat() / h else h.toFloat() / w) }
            Painter(1920).use { painter ->
                var mine = 0
                var shown = false
                while (!closed) {
                    if (turn != mine) { synchronized(lock) { mine = turn; d.seek(target) }; shown = false }
                    val f = d.next()?.takeIf { d.timeUs(it) < end }
                    if (f == null) {
                        while (!closed && turn == mine && clock() < minOf(end, durationUs) - 30_000 && playing) Thread.sleep(10)
                        if (closed || turn != mine) continue
                        if (loop) {
                            synchronized(lock) { while (!playing && !closed && turn == mine) lock.wait() }
                            synchronized(lock) { if (!closed && turn == mine) { jump(first); ui(onLoop) } }
                            continue
                        }
                        synchronized(lock) { playing = false; ended = true; line?.stop() }
                        ui(onEnd)
                        synchronized(lock) { while (!closed && turn == mine) lock.wait() }
                        continue
                    }
                    val at = d.timeUs(f)
                    if (turn == mine && at < target - 40_000) continue
                    // Late pictures are left out, all but the first after a jump.
                    if (shown && clock() - at > 120_000) continue
                    val b = Av.turned(painter.paint(f), d.rotation)
                    while (!closed && turn == mine && shown) {
                        val early = at - clock()
                        if (playing && early <= 4_000) break
                        synchronized(lock) { if (!closed && turn == mine) lock.wait(if (playing) (early / 1000).coerceIn(1, 100) else 0) }
                    }
                    if (closed || turn != mine) continue
                    shown = true
                    ui { onPicture(b, (at.toFloat() / durationUs).coerceIn(0f, 1f)) }
                }
            }
        }
    }
}
