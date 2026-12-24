package com.fetch.core.qr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.windows.Files
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

fun encodeQr(text: String): BitMatrix =
    QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))

/**
 * A QR code printed on a white card: dark modules with slightly rounded corners and
 * solid finder patterns, so any phone camera reads it at a glance.
 */
@Composable
fun QrCard(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { encodeQr(text) }
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFFF2F2F2))
            .padding(18.dp),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val n = matrix.width
            val cell = size.minDimension / n
            val ink = Color(0xFF050505)
            fun finder(x: Int, y: Int) = (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7)
            for (y in 0 until n) for (x in 0 until n) {
                if (!matrix[x, y] || finder(x, y)) continue
                drawRoundRect(ink, Offset(x * cell + cell * 0.06f, y * cell + cell * 0.06f), Size(cell * 0.88f, cell * 0.88f), CornerRadius(cell * 0.28f))
            }
            listOf(0 to 0, n - 7 to 0, 0 to n - 7).forEach { (fx, fy) ->
                val o = Offset(fx * cell, fy * cell)
                drawRoundRect(ink, o, Size(cell * 7, cell * 7), CornerRadius(cell * 1.6f))
                drawRoundRect(Color(0xFFF2F2F2), o + Offset(cell, cell), Size(cell * 5, cell * 5), CornerRadius(cell * 1.1f))
                drawRoundRect(ink, o + Offset(cell * 2, cell * 2), Size(cell * 3, cell * 3), CornerRadius(cell * 0.8f))
            }
        }
    }
}

/** The text of a QR code anywhere in [picture]. */
fun decodeQr(picture: BufferedImage): String? {
    val px = picture.getRGB(0, 0, picture.width, picture.height, null, 0, picture.width)
    // Where a picture is see-through people see white.
    for (i in px.indices) if (px[i] ushr 24 < 128) px[i] = -1
    val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true, DecodeHintType.ALSO_INVERTED to true)
    return runCatching { MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(picture.width, picture.height, px))), hints).text }.getOrNull()
}

fun decodeQr(file: File): String? = runCatching { ImageIO.read(file) }.getOrNull()?.let(::decodeQr)

private fun copied(): BufferedImage? = runCatching {
    val board = Toolkit.getDefaultToolkit().systemClipboard
    when {
        board.isDataFlavorAvailable(DataFlavor.imageFlavor) -> (board.getData(DataFlavor.imageFlavor) as java.awt.Image).let { i ->
            BufferedImage(i.getWidth(null), i.getHeight(null), BufferedImage.TYPE_INT_ARGB).also { b -> b.createGraphics().apply { drawImage(i, 0, 0, null); dispose() } }
        }
        board.isDataFlavorAvailable(DataFlavor.javaFileListFlavor) -> (board.getData(DataFlavor.javaFileListFlavor) as List<*>).firstOrNull()?.let { ImageIO.read(it as File) }
        else -> null
    }
}.getOrNull()

/** Reads a QR code from a picture: a file, or whatever was copied last, such as a cut-out of the screen. */
@Composable
fun QrScanner(onResult: (String) -> Unit, modifier: Modifier = Modifier, prefix: String = "fetch:") {
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    fun take(text: String?) { if (text != null && text.startsWith(prefix, ignoreCase = true)) onResult(text) else problem = if (text == null) "There is no QR code in that picture." else "That QR code isn't from Fetch." }
    Box(modifier.clip(RoundedCornerShape(18.dp)).background(c.surface).border(0.5.dp, c.stroke, RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Pick a picture with the code, or copy one and paste it here.", style = Fetch.type.small, color = c.textSecondary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(14.dp))
            FetchButton("Pick a picture", { scope.launch { Files.open(Files.PICTURES)?.let { f -> take(withContext(Dispatchers.IO) { decodeQr(f) }) } } }, icon = FetchIcons.Image)
            Spacer(Modifier.height(8.dp))
            FetchButton("Paste a picture", { scope.launch { val b = withContext(Dispatchers.IO) { copied() }; if (b == null) problem = "Nothing you copied is a picture." else take(decodeQr(b)) } }, secondary = true)
            problem?.let { Spacer(Modifier.height(12.dp)); Text(it, style = Fetch.type.small, color = c.danger, textAlign = TextAlign.Center) }
        }
    }
}
