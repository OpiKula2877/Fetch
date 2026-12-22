package com.fetch.core.call

import com.fetch.core.model.CallQuality

/** One step of video quality. [height] is the short side, so it means the same held upright or sideways. */
enum class Tier(val height: Int, val fps: Int, val maxKbps: Int) {
    P180(180, 15, 200),
    P360(360, 24, 700),
    P540(540, 30, 1_300),
    P720(720, 30, 2_200),
    P1080(1080, 30, 4_200),
}

/**
 * Picks the video quality for one connection. A fixed setting is only lowered when many people would
 * each need their own copy; AUTO climbs slowly while there is room to spare and drops at once when not.
 */
class QualityLadder(start: Tier = Tier.P360) {
    var tier = start
        private set
    private var good = 0

    /** [kbps] is WebRTC's estimate of what fits through; null when there is none yet. */
    fun next(setting: CallQuality, kbps: Int?, receivers: Int): Tier {
        val top = ceiling(setting, receivers)
        if (setting != CallQuality.AUTO) {
            tier = top
            good = 0
            return tier
        }
        if (tier > top) tier = top
        if (kbps == null) return tier
        when {
            kbps < tier.maxKbps * 0.6 -> {
                // Straight to what fits: a frozen picture is worse than a soft one.
                tier = Tier.entries.lastOrNull { it <= tier && it.maxKbps * 0.6 <= kbps } ?: Tier.P180
                good = 0
            }
            tier < top && kbps >= tier.maxKbps * 1.25 -> if (++good >= CLIMB) {
                tier = Tier.entries[tier.ordinal + 1]
                good = 0
            }
            else -> good = 0
        }
        return tier
    }

    companion object {
        /** Good measurements in a row before going up a step. */
        const val CLIMB = 3

        /** The best we'd send to [receivers] people at once: a phone encodes and uploads once per person. */
        fun ceiling(setting: CallQuality, receivers: Int): Tier {
            val wanted = Tier.entries.first { it.height == setting.height }
            val bearable = when {
                receivers <= 1 -> Tier.P1080
                receivers == 2 -> Tier.P720
                receivers <= 4 -> Tier.P540
                else -> Tier.P360
            }
            return minOf(wanted, bearable)
        }
    }
}
