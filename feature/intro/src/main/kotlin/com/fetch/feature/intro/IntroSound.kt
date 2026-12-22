package com.fetch.feature.intro

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * The intro's sound, synthesized from the same [Timeline] as the picture: a CRT
 * thump, log ticks, bit-crushed glitch bursts, a three-beat electronic laugh and
 * the power-down sweep. Nothing plays when the phone is on silent or vibrate.
 */
internal class IntroSound(private val context: Context) {
    private var track: AudioTrack? = null

    fun play(tl: Timeline, volume: Float = 0.55f) {
        val am = context.getSystemService(AudioManager::class.java)
        if (am == null || am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val pcm = synthesize(tl, volume)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
        runCatching {
            t.write(pcm, 0, pcm.size)
            t.play()
            track = t
        }.onFailure { t.release() }
    }

    fun stop() {
        track?.let { runCatching { it.pause(); it.flush() } }
    }

    fun release() {
        track?.let { runCatching { it.stop() }; it.release() }
        track = null
    }

    companion object {
        const val RATE = 22050

        fun synthesize(tl: Timeline, volume: Float): ShortArray {
            val n = (tl.end * RATE / 1000).toInt()
            val buf = FloatArray(n)
            fun at(ms: Long) = (ms * RATE / 1000).toInt()
            var seed = 0x2F6E2B1
            fun noise(): Float {
                seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5)
                return (seed and 0xFFFF) / 32767.5f - 1f
            }

            // Power-on thump.
            if (tl.crtEnd > 0) {
                for (i in 0 until at(500).coerceAtMost(n)) {
                    val s = i.toFloat() / RATE
                    buf[i] += 0.7f * sin(2 * PI * 52 * s).toFloat() * exp(-s * 14f) + 0.25f * noise() * exp(-s * 45f)
                }
            }
            // Log ticks.
            if (tl.hasLog) {
                val lines = IntroRenderer.BOOT_LOG.size
                val per = (tl.logEnd - tl.logStart) / lines
                repeat(lines) { k ->
                    val start = at(tl.logStart + k * per)
                    for (i in 0 until at(14)) if (start + i < n) buf[start + i] += 0.12f * noise() * exp(-i / 40f)
                }
            }
            // Glitch bursts: sample-and-hold noise, crunchy and digital.
            tl.glitches.forEach { r ->
                val start = at(r.first)
                val len = at(r.last - r.first)
                var held = 0f
                for (i in 0 until len) {
                    if (i % 9 == 0) held = noise()
                    val env = 1f - i.toFloat() / len
                    if (start + i < n) buf[start + i] += 0.32f * held * env
                }
            }
            // The laugh: each "ha" is a falling buzz pushed through a rough formant.
            tl.laughTimes().forEach { t0 ->
                val start = at(t0)
                val len = at(170)
                var lp = 0f
                var phase = 0.0
                for (i in 0 until len) {
                    val s = i.toFloat() / len
                    val f = 168f - 60f * s
                    phase += f / RATE
                    val saw = (2 * (phase - kotlin.math.floor(phase + 0.5))).toFloat()
                    val buzz = saw * 0.8f + noise() * 0.25f
                    lp += 0.22f * (buzz - lp)
                    val env = if (s < 0.06f) s / 0.06f else exp(-(s - 0.06f) * 4.2f)
                    val gate = if (((i / (RATE / 34)) % 2) == 0) 1f else 0.55f
                    if (start + i < n) buf[start + i] += 0.6f * lp * env * gate
                }
            }
            // Power-down sweep into the wordmark.
            run {
                val start = at(tl.collapseStart)
                val len = at(tl.wordStart - tl.collapseStart + 60)
                var phase = 0.0
                for (i in 0 until len) {
                    val s = i.toFloat() / len
                    phase += (900f * exp(-s * 3.5f) + 40f) / RATE
                    if (start + i < n) buf[start + i] += 0.22f * sin(2 * PI * phase).toFloat() * (1f - s)
                }
            }
            // A single soft blip when the wordmark locks.
            run {
                val start = at(tl.wordStart + 90 + 4 * 75)
                for (i in 0 until at(70)) {
                    val s = i.toFloat() / RATE
                    if (start + i < n) buf[start + i] += 0.13f * sin(2 * PI * 1318 * s).toFloat() * exp(-s * 60f)
                }
            }
            // Fade out the tail and normalise.
            val fadeFrom = at(tl.fadeStart)
            for (i in fadeFrom until n) buf[i] *= 1f - (i - fadeFrom).toFloat() / max(1, n - fadeFrom)
            var peak = 0.001f
            buf.forEach { peak = max(peak, abs(it)) }
            val gain = volume * 0.9f / peak
            return ShortArray(n) { (buf[it] * gain * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort() }
        }
    }
}
