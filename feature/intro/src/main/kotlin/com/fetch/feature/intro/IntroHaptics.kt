package com.fetch.feature.intro

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * The skull's laugh in the hand: one buzz each time the jaw drops. It is driven frame by frame
 * from [Timeline.laughTimes], so the buzz lands with the picture even when a frame is late.
 */
internal class IntroHaptics(context: Context) {
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    private var fired = 0

    /** Call once per frame with the intro clock. Buzzes once for every "ha" that has started since the last call. */
    fun onFrame(elapsed: Long, tl: Timeline) {
        val due = dueLaughs(elapsed, tl)
        if (due > fired) buzz()
        fired = maxOf(fired, due)
    }

    fun stop() {
        fired = Int.MAX_VALUE
        runCatching { vibrator?.cancel() }
    }

    private fun buzz() {
        val v = vibrator?.takeIf { it.hasVibrator() } ?: return
        val effect = if (v.hasAmplitudeControl()) {
            VibrationEffect.createWaveform(TIMINGS, AMPLITUDES, -1)
        } else {
            VibrationEffect.createOneShot(TIMINGS.sum(), VibrationEffect.DEFAULT_AMPLITUDE)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build())
            }
        }
    }

    companion object {
        /** A hard hit as the mouth opens, then a rattle that dies as it shuts. */
        val TIMINGS = longArrayOf(45, 25, 35, 25, 40)
        val AMPLITUDES = intArrayOf(255, 110, 200, 80, 120)

        /** How many laughs have started by [elapsed]. */
        fun dueLaughs(elapsed: Long, tl: Timeline): Int = tl.laughTimes().count { it <= elapsed }
    }
}
