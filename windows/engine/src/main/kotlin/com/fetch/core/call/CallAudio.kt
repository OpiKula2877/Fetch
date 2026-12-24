package com.fetch.core.call

import android.content.Context
import com.fetch.windows.media.Speaker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.sin

enum class AudioRoute { EARPIECE, SPEAKER, WIRED, BLUETOOTH }

data class AudioRoutes(val current: AudioRoute = AudioRoute.SPEAKER, val available: List<AudioRoute> = emptyList())

/** On a computer Windows decides where sound goes, so all that is left is the tone while the other side rings. */
class CallAudio(private val context: Context) {
    private val _routes = MutableStateFlow(AudioRoutes())
    val routes: StateFlow<AudioRoutes> = _routes.asStateFlow()
    private var tone: Speaker? = null
    private var wanted = false

    fun start(speaker: Boolean) = Unit
    fun stop() = ringback(false)
    fun choose(route: AudioRoute) = Unit

    @Synchronized
    fun ringback(on: Boolean) {
        if (on == wanted) return
        wanted = on
        tone?.close()
        tone = null
        if (on) again()
    }

    @Synchronized
    private fun again() {
        if (wanted) tone = Speaker(RING, RATE, 0.16f, ::again).also { it.start() }
    }

    private companion object {
        const val RATE = 16_000
        /** The European ring: a second of 425 Hz, four of nothing. */
        val RING = ShortArray(RATE * 5) { i ->
            if (i >= RATE) 0 else (sin(2 * PI * 425 * i / RATE) * 32_000 * minOf(1.0, i / 160.0, (RATE - i) / 160.0)).toInt().toShort()
        }
    }
}
