package com.fetch.windows

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO

/** Draws the icon of the installed program: `IconFile <file>`. Only needed again when the mark changes. */
object IconFile {
    @JvmStatic fun main(args: Array<String>) {
        val sizes = listOf(16, 20, 24, 32, 40, 48, 64, 96, 128, 256)
        val pictures = sizes.map { n ->
            val b = ImageBitmap(n, n)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(b), Size(n.toFloat(), n.toFloat())) {
                // Next to the clock there is no room for a wide edge.
                if (n > 32) with(AppMark) { draw(size) }
                else { drawRoundRect(Color.Black, cornerRadius = CornerRadius(n * 0.22f)); bubble(Color.White, n * 0.09f, n * 0.13f, n * 0.82f) }
            }
            ByteArrayOutputStream().also { ImageIO.write(b.toAwtImage(), "png", it) }.toByteArray()
        }
        val head = ByteBuffer.allocate(6 + 16 * sizes.size).order(ByteOrder.LITTLE_ENDIAN).putShort(0).putShort(1).putShort(sizes.size.toShort())
        var at = head.capacity()
        sizes.forEachIndexed { i, n ->
            head.put((n and 255).toByte()).put((n and 255).toByte()).put(0).put(0).putShort(1).putShort(32).putInt(pictures[i].size).putInt(at)
            at += pictures[i].size
        }
        File(args[0]).writeBytes(head.array() + pictures.reduce(ByteArray::plus))
    }
}
