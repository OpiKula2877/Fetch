package com.fetch.core.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.random.Random

/**
 * Chromatic split: the content is drawn twice more, tinted magenta and cyan and
 * shifted sideways, under the original. [amount] is the shift in px; 0 draws normally.
 */
fun Modifier.rgbSplit(amount: Float, colorA: Color = Color(0xFFFF2A6D), colorB: Color = Color(0xFF00F0FF)): Modifier =
    drawWithContent {
        if (amount == 0f) {
            drawContent()
            return@drawWithContent
        }
        val bounds = androidx.compose.ui.geometry.Rect(Offset(-amount * 2, 0f), androidx.compose.ui.geometry.Size(size.width + amount * 4, size.height))
        listOf(colorA to -amount, colorB to amount).forEach { (tint, dx) ->
            translate(left = dx) {
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(bounds, Paint().apply { colorFilter = ColorFilter.tint(tint, BlendMode.SrcIn); alpha = 0.75f })
                    this@drawWithContent.drawContent()
                    canvas.restore()
                }
            }
        }
        drawContent()
    }

/** A static film-grain tile, generated once, drawn very faintly to give black some depth. */
@Composable
fun Grain(modifier: Modifier = Modifier, alpha: Float = 0.045f) {
    val tile = remember { grainTile() }
    val brush = remember(tile) { ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated)) }
    Box(modifier.fillMaxSize().drawBehind { drawRect(brush, alpha = alpha) })
}

private fun grainTile(size: Int = 160): ImageBitmap {
    val rnd = Random(0x5EED)
    val pixels = IntArray(size * size) {
        val v = rnd.nextInt(256)
        (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }
    return android.graphics.Bitmap.createBitmap(pixels, size, size, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** Horizontal CRT scanlines, used by the optional CRT effect. */
fun Modifier.scanlines(alpha: Float = 0.08f, spacingPx: Float = 3f): Modifier = drawWithContent {
    drawContent()
    var y = 0f
    while (y < size.height) {
        drawRect(Color.Black.copy(alpha = alpha), topLeft = Offset(0f, y), size = androidx.compose.ui.geometry.Size(size.width, 1f))
        y += spacingPx
    }
}
