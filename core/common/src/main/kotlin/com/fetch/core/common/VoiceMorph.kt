package com.fetch.core.common

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/** Changes how a recorded voice sounds. Works on mono samples and keeps the speed of speech. */
enum class VoiceMorph(val label: String) {
    NONE("Plain"), DEEP("Deep"), HIGH("High"), ROBOT("Robot"), RADIO("Radio"), ECHO("Echo");

    fun apply(pcm: ShortArray, rate: Int): ShortArray {
        if (this == NONE || pcm.isEmpty()) return pcm
        val x = FloatArray(pcm.size) { pcm[it] / 32768f }
        val y = when (this) {
            NONE -> x
            DEEP -> shift(x, rate, 0.72f)
            HIGH -> shift(x, rate, 1.55f)
            ROBOT -> robot(x, rate)
            RADIO -> radio(x, rate)
            ECHO -> echo(x, rate)
        }
        // As loud as it was, never beyond what fits.
        val was = x.maxOf { abs(it) }.coerceAtLeast(0.02f)
        val now = y.maxOf { abs(it) }.coerceAtLeast(1e-6f)
        val k = (was * 1.1f).coerceAtMost(0.95f) / now
        return ShortArray(y.size) { (y[it] * k * 32767).toInt().coerceIn(-32768, 32767).toShort() }
    }

    private companion object {
        /** Reads the sound back at another speed through two windows that take turns, so its length stays. */
        fun shift(x: FloatArray, rate: Int, ratio: Float): FloatArray {
            val window = rate * 0.055f
            val step = (1 - ratio) / window
            var phase = 0f
            fun at(p: Float): Float {
                val i = p.toInt()
                if (p < 0 || i + 1 >= x.size) return 0f
                val f = p - i
                return x[i] * (1 - f) + x[i + 1] * f
            }
            return FloatArray(x.size) { i ->
                phase += step
                if (phase >= 1) phase -= 1 else if (phase < 0) phase += 1
                val other = if (phase >= 0.5f) phase - 0.5f else phase + 0.5f
                val w = (0.5 - 0.5 * cos(2 * PI * phase)).toFloat()
                at(i - phase * window) * w + at(i - other * window) * (1 - w)
            }
        }

        /** One flat note: a comb tuned to it, chopped at the same pace. */
        fun robot(x: FloatArray, rate: Int): FloatArray {
            val lag = rate / 105
            val y = FloatArray(x.size)
            for (i in x.indices) {
                val chop = 0.62f + 0.38f * tanh(6 * sin(2 * PI * 52.5 * i / rate)).toFloat()
                y[i] = x[i] * chop + (if (i >= lag) y[i - lag] * 0.74f else 0f)
            }
            return y
        }

        fun radio(x: FloatArray, rate: Int): FloatArray {
            val low = (1 - exp(-2 * PI * 2_700 / rate)).toFloat()
            val high = (1 - exp(-2 * PI * 480 / rate)).toFloat()
            val noise = Random(5)
            var a = 0f; var b = 0f; var c = 0f; var d = 0f
            return FloatArray(x.size) { i ->
                // Twice each, or too much of the room still comes through.
                a += (x[i] - a) * low; b += (a - b) * low
                c += (b - c) * high; val h = b - c
                d += (h - d) * high
                tanh((h - d) * 9f) * 0.8f + (noise.nextFloat() - 0.5f) * 0.035f
            }
        }

        fun echo(x: FloatArray, rate: Int): FloatArray {
            val lag = (rate * 0.23).toInt()
            val y = FloatArray(x.size + rate)
            for (i in y.indices) y[i] = (if (i < x.size) x[i] else 0f) + (if (i >= lag) y[i - lag] * 0.46f else 0f)
            return y
        }
    }
}
