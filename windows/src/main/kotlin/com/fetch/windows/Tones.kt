package com.fetch.windows

import com.fetch.windows.media.Speaker
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** The two sounds the computer makes by itself: something came, and somebody calls. */
class Tones {
    private var ring: Speaker? = null
    private var wanted = false
    private var last = 0L

    /** At most one every second: a busy group isn't a machine gun. */
    fun ping() {
        val now = System.currentTimeMillis()
        if (now - last < 1_000) return
        last = now
        Speaker(PING, RATE, 0.35f) {}.start()
    }

    @Synchronized fun ring(on: Boolean) {
        if (on == wanted) return
        wanted = on
        ring?.close(); ring = null
        if (on) again()
    }

    @Synchronized private fun again() { if (wanted) ring = Speaker(RING, RATE, 0.5f, ::again).also { it.start() } }

    private companion object {
        const val RATE = 32_000

        /** A struck glass: three partials that fade, each faster than the one below. */
        fun ShortArray.strike(at: Double, hz: Double, seconds: Double, loud: Double) {
            val from = (at * RATE).toInt()
            for (i in 0 until (seconds * RATE).toInt()) {
                if (from + i >= size) return
                val t = i.toDouble() / RATE
                val v = sin(2 * PI * hz * t) * exp(-t * 5 / seconds) + 0.35 * sin(2 * PI * hz * 2.76 * t) * exp(-t * 11 / seconds) + 0.12 * sin(2 * PI * hz * 5.4 * t) * exp(-t * 20 / seconds)
                this[from + i] = (this[from + i] + v * loud * minOf(1.0, i / 60.0) * 14_000).toInt().coerceIn(-32_000, 32_000).toShort()
            }
        }

        val PING by lazy { ShortArray(RATE * 7 / 10).apply { strike(0.0, 587.3, 0.4, 0.8); strike(0.09, 880.0, 0.55, 1.0) } }
        val RING by lazy {
            ShortArray(RATE * 3).apply {
                for (k in 0..1) { val b = k * 0.62; strike(b, 440.0, 0.9, 1.0); strike(b + 0.14, 523.3, 0.9, 0.9); strike(b + 0.28, 659.3, 1.1, 0.9) }
            }
        }
    }
}
