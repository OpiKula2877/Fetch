package com.fetch.core.data

import java.io.File

/** A video to work with. [width] and [height] are as one sees it, the right way up. */
class FilmFile(val file: File, val ms: Long, val width: Int, val height: Int)

/** What phones and computers do the same way with the videos of stories. [FilmFiles] does the rest. */
object Films {
    /** Shorter ones are over before anybody has seen them. */
    const val SHORTEST = 1_000L
    /** The longer side friends get, and how many bits a second take. */
    const val SIDE = 1280
    const val BITS = 2_500_000
    const val SOUND_BITS = 96_000
    /** Pictures come at most this often, in microseconds: a little less than thirty a second would have. */
    const val APART = 30_000L
    private const val RATE = 44_100

    /** What [w] to [h] becomes when its longer side may have [side]. Encoders like numbers that sixteen goes into. */
    fun size(w: Int, h: Int, side: Int = SIDE): Pair<Int, Int> {
        val k = minOf(1f, side.toFloat() / maxOf(w, h))
        fun even(v: Int) = ((v * k / 16).toInt() * 16).coerceAtLeast(16)
        return even(w + 8) to even(h + 8)
    }

    /** One sound of [ms] out of [own], as loud as [loud] says, and a song, which starts again when it is over. Null if there is nothing to hear. */
    fun mix(own: Pcm?, loud: Float, song: Pcm?, ms: Long): Pcm? {
        val a = own?.takeIf { loud > 0f && it.samples.isNotEmpty() }?.let(::rated); val b = song?.takeIf { it.samples.isNotEmpty() }?.let(::rated)
        if (a == null && b == null) return null
        val out = ShortArray((ms * RATE / 1000).toInt()) { i ->
            val v = (if (a != null && i < a.size) a[i] * loud else 0f) + (if (b != null) b[i % b.size].toFloat() else 0f)
            v.toInt().coerceIn(-32768, 32767).toShort()
        }
        // It doesn't end with a click where a song was cut off.
        if (b != null) { val soft = (RATE / 25).coerceAtMost(out.size); for (i in 0 until soft) out[out.size - 1 - i] = (out[out.size - 1 - i] * (i.toFloat() / soft)).toInt().toShort() }
        return Pcm(out, RATE)
    }

    private fun rated(p: Pcm): ShortArray = if (p.rate == RATE) p.samples else ShortArray((p.samples.size.toLong() * RATE / p.rate).toInt()) { i ->
        val at = i.toDouble() * p.rate / RATE; val n = at.toInt().coerceAtMost(p.samples.size - 1); val k = at - n
        (p.samples[n] * (1 - k) + p.samples[(n + 1).coerceAtMost(p.samples.size - 1)] * k).toInt().toShort()
    }
}
