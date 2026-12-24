package com.fetch.windows.media

import com.fetch.core.call.Media
import java.io.ByteArrayOutputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

internal fun line(rate: Int, channels: Int) = AudioFormat(rate.toFloat(), 16, channels, true, false)

internal fun bytes(s: ShortArray, from: Int, n: Int, volume: Float = 1f): ByteArray = ByteArray(n * 2).also { b ->
    for (i in 0 until n) { val v = (s[from + i] * volume).toInt().coerceIn(-32768, 32767); b[i * 2] = v.toByte(); b[i * 2 + 1] = (v shr 8).toByte() }
}

/** Plays samples out loud, once. Can pause; [onEnd] comes only when it was heard to the end. */
class Speaker(private val samples: ShortArray, private val rate: Int, private val volume: Float, private val onEnd: () -> Unit) {
    private val lock = Object()
    private var line: SourceDataLine? = null
    private var worker: Thread? = null
    private var at = 0
    @Volatile var playing = false; private set
    @Volatile private var closed = false
    val positionMs: Long get() = (if (Media.fake) at.toLong() else line?.longFramePosition ?: 0) * 1000 / rate

    fun start() = synchronized(lock) {
        if (closed) return
        playing = true
        line?.start()
        lock.notifyAll()
        if (worker == null) worker = thread(name = "fetch-sound", isDaemon = true, block = ::run)
    }

    fun pause() = synchronized(lock) { playing = false; line?.stop(); Unit }

    fun close() {
        synchronized(lock) { if (closed) return; closed = true; playing = false; lock.notifyAll() }
        // Closing makes a waiting write come back.
        runCatching { line?.stop(); line?.flush(); line?.close() }
    }

    private fun run() {
        if (Media.fake) return pretend()
        // No speakers at all is no reason to fall over.
        val l = runCatching { AudioSystem.getSourceDataLine(line(rate, 1)).also { it.open(line(rate, 1), rate / 5 * 2) } }.getOrNull()
        if (l != null) {
            synchronized(lock) { if (closed) { l.close(); return }; line = l; if (playing) l.start() }
            while (at < samples.size) {
                synchronized(lock) { while (!playing && !closed) lock.wait() }
                if (closed) return
                val n = minOf(rate / 50, samples.size - at)
                l.write(bytes(samples, at, n, volume), 0, n * 2)
                at += n
            }
            runCatching { l.drain() }
        }
        if (closed) return
        playing = false
        onEnd()
    }

    /** Takes as long as playing would, in silence. */
    private fun pretend() {
        while (at < samples.size) {
            synchronized(lock) { while (!playing && !closed) lock.wait() }
            if (closed) return
            Thread.sleep(20)
            at = minOf(samples.size, at + rate / 50)
        }
        playing = false
        onEnd()
    }
}

/** The computer's microphone, one channel, kept in memory. */
class Microphone(private val rate: Int, private val mostMs: Long, private val onPiece: ((ShortArray) -> Unit)? = null) {
    private var line: TargetDataLine? = null
    private var worker: Thread? = null
    private val kept = ByteArrayOutputStream()
    @Volatile private var loudest = 0
    @Volatile private var on = false

    /** The loudest sample since the last call. */
    fun takeLoudest(): Int = loudest.also { loudest = 0 }

    fun start() {
        if (Media.fake) return pretend()
        val l = AudioSystem.getTargetDataLine(line(rate, 1))
        l.open(line(rate, 1)); l.start()
        line = l; on = true
        worker = thread(name = "fetch-microphone", isDaemon = true) {
            val b = ByteArray(rate / 50 * 2)
            while (on && kept.size() < mostMs * rate / 1000 * 2) {
                val n = l.read(b, 0, b.size)
                if (n <= 0) break
                for (i in 0 until n / 2) loudest = maxOf(loudest, abs((b[i * 2].toInt() and 255) or (b[i * 2 + 1].toInt() shl 8)))
                if (onPiece != null) onPiece.invoke(shorts(b, n)) else kept.write(b, 0, n)
            }
        }
    }

    /** A quiet tone instead of whatever is said near the computer. */
    private fun pretend() {
        on = true
        worker = thread(name = "fetch-microphone", isDaemon = true) {
            var t = 0
            while (on && kept.size() < mostMs * rate / 1000 * 2) {
                val piece = ShortArray(rate / 50) { (sin(2 * PI * 220 * (t + it) / rate) * (4_000 + 3_000 * sin((t + it) * 3.0 / rate))).toInt().toShort() }
                t += piece.size
                loudest = 7_000
                if (onPiece != null) onPiece.invoke(piece) else kept.write(bytes(piece, 0, piece.size), 0, piece.size * 2)
                Thread.sleep(20)
            }
        }
    }

    fun finish(): ShortArray {
        on = false
        line?.let { runCatching { it.stop(); it.close() } }
        worker?.join(1_000)
        val b = kept.toByteArray()
        return shorts(b, b.size)
    }

    private fun shorts(b: ByteArray, n: Int) = ShortArray(n / 2) { i -> ((b[i * 2].toInt() and 255) or (b[i * 2 + 1].toInt() shl 8)).toShort() }
}
