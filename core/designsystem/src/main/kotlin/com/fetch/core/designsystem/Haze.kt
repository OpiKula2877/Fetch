package com.fetch.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.floor

private val made: List<ImageBitmap> by lazy { List(4) { puff(it + 1) } + dot() }

/** Four torn clouds in grey and a soft round spot, for smoke, clouds and fire. Empty for the moment it takes to make them. */
@Composable
fun rememberPuffs(wanted: Boolean = true): List<ImageBitmap> {
    val art by produceState(emptyList<ImageBitmap>(), wanted) { if (wanted) value = withContext(Dispatchers.Default) { made } }
    return art
}

/** White in the middle, nothing at the edge. */
private fun dot(): ImageBitmap {
    val side = 64
    val px = IntArray(side * side) { i ->
        val dx = (i % side + 0.5f) / side * 2 - 1; val dy = (i / side + 0.5f) / side * 2 - 1
        val round = (1 - (dx * dx + dy * dy)).coerceIn(0f, 1f)
        android.graphics.Color.argb((round * round * 255).toInt(), 255, 255, 255)
    }
    return android.graphics.Bitmap.createBitmap(px, side, side, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

private const val SIDE = 176

/** One torn cloud: noise bent by noise, thinning out to nothing at the edge. */
private fun puff(seed: Int): ImageBitmap {
    fun cell(x: Int, y: Int): Float {
        var n = x * 374761393 + y * 668265263 + seed * 1442695041
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0xFFFF) / 65535f
    }
    fun soft(x: Float, y: Float): Float {
        val xi = floor(x).toInt(); val yi = floor(y).toInt()
        val u = (x - xi).let { it * it * (3 - 2 * it) }; val v = (y - yi).let { it * it * (3 - 2 * it) }
        val top = cell(xi, yi) * (1 - u) + cell(xi + 1, yi) * u
        val low = cell(xi, yi + 1) * (1 - u) + cell(xi + 1, yi + 1) * u
        return top * (1 - v) + low * v
    }
    fun layers(x: Float, y: Float): Float {
        var sum = 0f; var amp = 0.5f; var f = 1f
        repeat(5) { sum += soft(x * f, y * f) * amp; amp *= 0.5f; f *= 2.03f }
        return sum
    }
    val px = IntArray(SIDE * SIDE)
    for (y in 0 until SIDE) for (x in 0 until SIDE) {
        val u = x * 4.2f / SIDE; val v = y * 4.2f / SIDE
        val bx = layers(u + 1.7f, v + 9.2f); val by = layers(u + 8.3f, v + 2.8f)
        val n = layers(u + 2.6f * bx, v + 2.6f * by)
        val dx = (x + 0.5f) / SIDE * 2 - 1; val dy = (y + 0.5f) / SIDE * 2 - 1
        val round = (1 - (dx * dx + dy * dy)).coerceIn(0f, 1f)
        val a = ((n - 0.30f) * 2.6f).coerceIn(0f, 1f) * round * round.coerceAtMost(1f)
        val grey = (120 + 95 * by).toInt().coerceIn(0, 255)
        px[y * SIDE + x] = android.graphics.Color.argb((a * 255).toInt(), grey, grey, (grey * 1.02f).toInt().coerceAtMost(255))
    }
    return android.graphics.Bitmap.createBitmap(px, SIDE, SIDE, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}
