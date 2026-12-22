package com.fetch.feature.intro

import kotlin.math.abs
import kotlin.math.max

/**
 * The intro's skull as a grid of square LED cells, drawn for Fetch: round cranium,
 * angry slanted sockets, a split nose, a stitched grin and a jaw that drops when it
 * laughs. Shapes are defined in cell units on a [COLS] x [ROWS] grid and each cell is
 * filled when most of a 3x3 sample grid lands inside bone, so the outline stays
 * clean at any size the renderer scales it to.
 */
internal object SkullMask {
    const val COLS = 48
    const val ROWS = 60
    const val EMPTY = 0
    const val HEAD = 1
    const val JAW = 2

    /** [row][col] -> [EMPTY], [HEAD] or [JAW]. */
    val cells: Array<IntArray> by lazy {
        // Sample the left half and mirror it: points that land exactly on an edge would
        // otherwise round differently on the two sides.
        Array(ROWS) { r ->
            val left = IntArray(COLS / 2) { c -> sample(c, r) }
            IntArray(COLS) { c -> if (c < COLS / 2) left[c] else left[COLS - 1 - c] }
        }
    }

    /** Centre of each eye socket, in cells, for the glitch blocks that like to sit there. */
    const val EYE_ROW = 30f
    const val EYE_COL_L = 15f
    const val EYE_COL_R = 33f
    const val MOUTH_ROW = 47.6f

    private const val CX = 24f
    private const val MOUTH_Y = MOUTH_ROW

    private val FACE = poly(0.8f, 21f, 47.2f, 21f, 46.4f, 30f, 45f, 37f, 43.4f, 42.6f, 4.6f, 42.6f, 3f, 37f, 1.6f, 30f)
    private val JAW_SHAPE = poly(7.4f, 42f, 40.6f, 42f, 40.6f, 52.5f, 37.4f, 56.6f, 33.4f, 59.6f, 14.6f, 59.6f, 10.6f, 56.6f, 7.4f, 52.5f)
    private val EYE_L = poly(8.4f, 25f, 13f, 25.6f, 17.6f, 27.6f, 21.2f, 30.6f, 20.6f, 32.8f, 17.6f, 33.8f, 13.2f, 33.8f, 10f, 32.4f, 8.2f, 29.6f)
    private val EYE_R = mirror(EYE_L)
    private val NOSE = poly(CX, 35.2f, 27.8f, 41f, 20.2f, 41f)
    private val STITCHES = floatArrayOf(2.5f, 6.5f, 10.5f, 14.5f).flatMap { listOf(CX - it, CX + it) }

    private fun sample(c: Int, r: Int): Int {
        var head = 0
        var jaw = 0
        for (sy in SUB) for (sx in SUB) {
            when (part(c + sx, r + sy)) {
                HEAD -> head++
                JAW -> jaw++
            }
        }
        return when {
            head + jaw < 5 -> EMPTY
            jaw > head -> JAW
            else -> HEAD
        }
    }

    private fun part(x: Float, y: Float): Int {
        val cranium = y <= 21f && sq((x - CX) / 23.2f) + sq((y - 21f) / 21f) <= 1f
        val face = inside(x, y, FACE)
        val jaw = inside(x, y, JAW_SHAPE)
        if (!cranium && !face && !jaw) return EMPTY
        if (inside(x, y, EYE_L) || inside(x, y, EYE_R)) return EMPTY
        // Nose: one triangle split by a thin bone spike into two nostrils.
        if (inside(x, y, NOSE) && !(abs(x - CX) < 0.7f && y > 37.2f)) return EMPTY
        if (grin(x, y)) return EMPTY
        return if (jaw && y > MOUTH_Y) JAW else HEAD
    }

    /** The grin: a thin line curling up at both ends, crossed by short stitches. */
    private fun grin(x: Float, y: Float): Boolean {
        val ax = abs(x - CX)
        if (ax > 17.2f) return false
        if (abs(y - mouthAt(ax)) <= 0.55f) return true
        return STITCHES.any { s -> abs(x - s) <= 0.42f && abs(y - mouthAt(abs(s - CX))) <= 2.2f }
    }

    private fun mouthAt(ax: Float) = MOUTH_Y - sq(max(0f, ax - 11f)) * 0.075f

    private val SUB = floatArrayOf(0.2f, 0.5f, 0.8f)
    private fun sq(v: Float) = v * v

    private fun poly(vararg xy: Float) = xy
    private fun mirror(p: FloatArray): FloatArray {
        val n = p.size / 2
        return FloatArray(p.size).also { out ->
            for (i in 0 until n) {
                val src = n - 1 - i
                out[i * 2] = 2 * CX - p[src * 2]
                out[i * 2 + 1] = p[src * 2 + 1]
            }
        }
    }

    private fun inside(x: Float, y: Float, p: FloatArray): Boolean {
        var hit = false
        val n = p.size / 2
        var j = n - 1
        for (i in 0 until n) {
            val xi = p[i * 2]; val yi = p[i * 2 + 1]
            val xj = p[j * 2]; val yj = p[j * 2 + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) hit = !hit
            j = i
        }
        return hit
    }
}
