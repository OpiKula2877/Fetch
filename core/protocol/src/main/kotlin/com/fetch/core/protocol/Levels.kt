package com.fetch.core.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** How a server rewards being around. */
@Serializable
data class LevelsW(
    @SerialName("off") val off: Boolean = false,
    /** Level -> role handed out on reaching it. */
    @SerialName("r") val rewards: Map<Int, String> = emptyMap(),
)

/** A mark the server's staff made and pin on people. */
@Serializable
data class BadgeW(val id: String, @SerialName("n") val name: String, @SerialName("i") val icon: String, @SerialName("c") val color: Long = 0)

/** Points of every member, published by the host now and then as one picture-sized entry. */
@Serializable
data class ScoresW(@SerialName("x") val points: Map<String, Long> = emptyMap())

object Levels {
    const val MESSAGE = 15L
    const val VOICE_MINUTE = 5L
    /** Points for messages count once in this time, so flooding buys nothing. */
    const val PAUSE = 60_000L
    const val MAX = 100

    /** Points needed to reach [level]: each one asks for a little more than the last. */
    fun needed(level: Int): Long = 50L * level * (level + 1)

    fun of(points: Long): Int {
        var l = 0
        while (l < MAX && points >= needed(l + 1)) l++
        return l
    }

    /** 0..1 on the way to the next level. */
    fun progress(points: Long): Float {
        val l = of(points)
        if (l >= MAX) return 1f
        val from = needed(l)
        return ((points - from).toFloat() / (needed(l + 1) - from)).coerceIn(0f, 1f)
    }
}
