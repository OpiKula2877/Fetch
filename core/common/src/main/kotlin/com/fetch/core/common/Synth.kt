package com.fetch.core.common

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/** Sounds made of arithmetic, so the app ships none. Mono samples at [RATE]. */
object Synth {
    const val RATE = 22_050

    private fun make(seconds: Double, f: (t: Double) -> Double): ShortArray =
        ShortArray((seconds * RATE).toInt()) { i ->
            // A few milliseconds of fade at both ends: without them it clicks.
            val t = i / RATE.toDouble()
            val edge = min(1.0, min(t, seconds - t) / 0.004)
            (f(t).coerceIn(-1.0, 1.0) * edge * 30_000).toInt().toShort()
        }

    private fun tone(f: Double, t: Double) = sin(2 * PI * f * t)

    /** One warning a second, for the last [seconds]. */
    fun alarm(seconds: Int = 3) = make(seconds.toDouble()) { t ->
        val b = t % 1.0
        if (b > 0.42) 0.0 else tanh(2.2 * tone(if (b < 0.21) 932.0 else 698.0, t)) * 0.5
    }

    /** A blast close to the head: the thump, then only ringing ears. */
    fun blast(): ShortArray {
        val r = Random(7)
        var low = 0.0
        return make(4.6) { t ->
            low += (r.nextDouble(-1.0, 1.0) - low) * 0.06
            val boom = (low * 4 + tone(46 * exp(-t * 1.5) + 24, t)) * exp(-t * 3.2)
            val ring = (tone(4_180.0, t) * 0.75 + tone(5_230.0, t) * 0.25) * min(1.0, t * 5) * exp(-t * 0.75) * 0.34
            tanh(boom * 1.6) * 0.8 + ring
        }
    }

    /** A small one, for a single message. */
    fun pop(): ShortArray {
        val r = Random(3)
        var low = 0.0
        return make(0.7) { t -> low += (r.nextDouble(-1.0, 1.0) - low) * 0.22; tanh((low * 3 + tone(90 * exp(-t * 6) + 30, t)) * exp(-t * 7) * 1.4) * 0.7 }
    }

    /** Everything runs backwards. */
    fun rewind() = make(1.7) { t ->
        val k = t / 1.7
        val f = 160 * 9.0.pow(k)
        (tone(f, t) * 0.4 + tone(f * 1.5, t) * 0.2) * (0.6 + 0.4 * tone(11 + 20 * k, t)) * k.pow(1.3)
    }

    private fun saw(f: Double, t: Double) = 2 * (f * t - kotlin.math.floor(f * t + 0.5))

    /** Notes one after another: frequency, start, length. */
    private fun notes(t: Double, list: List<Triple<Double, Double, Double>>, voice: (f: Double, t: Double) -> Double) =
        list.sumOf { (f, at, long) -> val u = t - at; if (u < 0 || u > long) 0.0 else voice(f, u) * min(1.0, min(u, long - u) / 0.008) }

    private fun noisy(seconds: Double, seed: Int, f: (t: Double, noise: Double) -> Double): ShortArray {
        val r = Random(seed)
        return make(seconds) { t -> f(t, r.nextDouble(-1.0, 1.0)) }
    }

    /** The sounds everybody starts with, for the board and for walking in. */
    val board: Map<String, () -> ShortArray> = linkedMapOf(
        "Air horn" to {
            make(1.7) { t ->
                val on = when { t < 0.16 -> true; t < 0.22 -> false; t < 0.38 -> true; t < 0.44 -> false; else -> true }
                val f = 466.0 * (1 - 0.05 * exp(-(t % 0.22) * 40))
                if (!on) 0.0 else tanh(2.5 * (saw(f, t) + saw(f * 1.26, t) * 0.8 + saw(f * 1.5, t) * 0.6)) * 0.42 * min(1.0, (1.7 - t) * 6)
            }
        },
        "Bell" to { make(2.4) { t -> listOf(1.0 to 1.0, 2.0 to 0.6, 2.76 to 0.45, 5.4 to 0.25, 8.9 to 0.12).sumOf { (k, a) -> tone(523.0 * k, t) * a * exp(-t * (1.4 + k * 0.6)) } * 0.36 } },
        "Ba dum tss" to {
            var hiss = 0.0
            noisy(1.6, 11) { t, n ->
                fun drum(at: Double, f: Double) = (t - at).let { u -> if (u < 0) 0.0 else tone(f * (1 + 0.8 * exp(-u * 30)), u) * exp(-u * 13) }
                val high = n - hiss; hiss = n
                (drum(0.0, 150.0) + drum(0.19, 105.0)) * 0.7 + if (t < 0.42) 0.0 else high * exp(-(t - 0.42) * 4.2) * 0.32
            }
        },
        "Level up" to { make(0.95) { t -> notes(t, listOf(523.25, 659.25, 783.99, 1046.5).mapIndexed { i, f -> Triple(f, i * 0.09, if (i == 3) 0.62 else 0.12) }) { f, u -> (tone(f, u) + 0.35 * tone(f * 2, u) + 0.15 * tone(f * 3, u)) * exp(-u * 3) } * 0.5 } },
        "Sad trombone" to {
            make(2.6) { t -> notes(t, listOf(Triple(293.66, 0.0, 0.42), Triple(277.18, 0.46, 0.42), Triple(261.63, 0.92, 0.42), Triple(246.94, 1.38, 1.15))) { f, u -> tanh(1.6 * saw(f * (1 + 0.012 * tone(5.5, u) * min(1.0, u * 3)), u)) * 0.6 } * 0.55 }
        },
        "Knock" to { noisy(1.0, 5) { t, n -> listOf(0.0, 0.2, 0.52).sumOf { at -> val u = t - at; if (u < 0) 0.0 else (tone(190.0, u) + tone(320.0, u) * 0.5 + n * 0.35 * exp(-u * 160)) * exp(-u * 42) } * 0.75 } },
        "Ghost" to { make(2.6) { t -> val k = t / 2.6; val f = 330 + 190 * sin(PI * k) + 14 * tone(5.0, t); (tone(f, t) + 0.3 * tone(f * 2.01, t)) * sin(PI * k).pow(0.7) * 0.5 } },
        "Glitch" to {
            val r = Random(9)
            val steps = List(24) { Triple(r.nextDouble(90.0, 2_400.0), r.nextInt(4), r.nextDouble()) }
            noisy(0.96, 2) { t, n -> val (f, kind, a) = steps[min(23, (t / 0.04).toInt())]; when (kind) { 0 -> 0.0; 1 -> n * 0.4; 2 -> if (tone(f, t) > 0) 0.4 else -0.4; else -> tone(f, t) * 0.6 } * (0.4 + 0.6 * a) }
        },
        "Whoosh" to { var low = 0.0; noisy(0.9, 4) { t, n -> val k = t / 0.9; low += (n - low) * (0.02 + 0.5 * sin(PI * k).pow(2)); low * sin(PI * k) * 1.5 } },
        "Heartbeat" to { make(2.0) { t -> val b = t % 1.0; tanh(listOf(0.0 to 1.0, 0.26 to 0.7).sumOf { (at, a) -> val u = b - at; if (u < 0) 0.0 else tone(52 + 45 * exp(-u * 35), u) * exp(-u * 15) * a } * 1.8) * 0.85 } },
    )
}
