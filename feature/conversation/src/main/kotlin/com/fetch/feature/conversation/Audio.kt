package com.fetch.feature.conversation

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.sqrt

/** Records AAC voice notes and samples the level for the waveform. */
class VoiceRecorder(private val context: Context, private val scope: CoroutineScope) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L
    private var sampler: Job? = null
    private val samples = mutableListOf<Int>()

    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()
    private val _elapsed = MutableStateFlow(0L)
    val elapsed: StateFlow<Long> = _elapsed.asStateFlow()

    fun start(target: File): Boolean {
        stopQuietly()
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        return runCatching {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(32_000)
            r.setAudioEncodingBitRate(32_000)
            r.setMaxDuration(MAX_MS.toInt())
            r.setOutputFile(target.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            file = target
            startedAt = System.currentTimeMillis()
            samples.clear()
            sampler = scope.launch {
                while (isActive) {
                    val amp = runCatching { r.maxAmplitude }.getOrDefault(0)
                    val norm = (sqrt(amp / 32767f)).coerceIn(0f, 1f)
                    _level.value = norm
                    samples += (norm * 100).toInt()
                    _elapsed.value = System.currentTimeMillis() - startedAt
                    delay(70)
                }
            }
            true
        }.getOrElse {
            r.release()
            false
        }
    }

    /** Stops and returns the file, duration and a 48-bar waveform; null if too short or failed. */
    fun stop(): Triple<File, Long, List<Int>>? {
        val r = recorder ?: return null
        val f = file
        val duration = System.currentTimeMillis() - startedAt
        sampler?.cancel()
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        recorder = null
        _level.value = 0f
        _elapsed.value = 0
        if (!ok || f == null || duration < 600) {
            f?.delete()
            return null
        }
        return Triple(f, duration, downsample(samples, 48))
    }

    fun cancel() {
        stop()?.first?.delete()
    }

    private fun stopQuietly() {
        recorder?.let { runCatching { it.stop() }; it.release() }
        recorder = null
    }

    companion object {
        const val MAX_MS = 5 * 60_000L

        fun downsample(src: List<Int>, n: Int): List<Int> {
            if (src.isEmpty()) return List(n) { 4 }
            return List(n) { i ->
                val from = i * src.size / n
                val to = maxOf(from + 1, (i + 1) * src.size / n)
                src.subList(from, minOf(to, src.size)).maxOrNull() ?: 0
            }
        }
    }
}

/** One voice note plays at a time; starting another stops the first. */
class VoicePlayer(private val scope: CoroutineScope) {
    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private val _playing = MutableStateFlow<String?>(null)
    val playing: StateFlow<String?> = _playing.asStateFlow()
    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress.asStateFlow()

    fun toggle(id: String, file: File) {
        if (_playing.value == id) {
            stop()
            return
        }
        stop()
        val p = MediaPlayer()
        runCatching {
            p.setDataSource(file.absolutePath)
            p.setOnCompletionListener { stop() }
            p.prepare()
            p.start()
        }.onFailure { p.release(); return }
        player = p
        _playing.value = id
        ticker = scope.launch {
            while (isActive) {
                val d = runCatching { p.duration }.getOrDefault(1).coerceAtLeast(1)
                _progress.value = runCatching { p.currentPosition.toFloat() / d }.getOrDefault(0f)
                delay(50)
            }
        }
    }

    fun stop() {
        ticker?.cancel()
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        _playing.value = null
        _progress.value = 0f
    }
}
