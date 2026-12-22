package com.fetch.core.qr

import android.Manifest
import android.content.pm.PackageManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.util.concurrent.Executors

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

/** Camera viewfinder that reports the first QR payload starting with [prefix]. */
@Composable
fun QrScanner(onResult: (String) -> Unit, modifier: Modifier = Modifier, prefix: String = "fetch:") {
    val context = LocalContext.current
    val c = Fetch.colors
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }

    Box(modifier.clip(RoundedCornerShape(18.dp)).background(c.surface).border(0.5.dp, c.stroke, RoundedCornerShape(18.dp))) {
        if (granted) {
            CameraPreview(prefix, onResult)
            Viewfinder()
        } else {
            Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Camera access is needed to scan a code.", style = Fetch.type.small, color = c.textSecondary)
                Spacer(Modifier.height(12.dp))
                FetchButton("Allow camera", { ask.launch(Manifest.permission.CAMERA) }, secondary = true)
            }
        }
    }
}

@Composable
private fun CameraPreview(prefix: String, onResult: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(onResult)
    val executor = remember { Executors.newSingleThreadExecutor() }
    var delivered by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { executor.shutdown() } }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val view = PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
            val future = ProcessCameraProvider.getInstance(ctx)
            future.addListener({
                val provider = future.get()
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                val reader = MultiFormatReader().apply {
                    setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.ALSO_INVERTED to true))
                }
                val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                analysis.setAnalyzer(executor) { image ->
                    val text = decode(reader, image)
                    image.close()
                    if (text != null && text.startsWith(prefix, ignoreCase = true) && !delivered) {
                        delivered = true
                        ContextCompat.getMainExecutor(context).execute { latest(text) }
                    }
                }
                runCatching {
                    provider.unbindAll()
                    provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }
            }, ContextCompat.getMainExecutor(ctx))
            view
        },
    )
}

private fun decode(reader: MultiFormatReader, image: ImageProxy): String? {
    val plane = image.planes[0]
    val buf = plane.buffer
    val data = ByteArray(plane.rowStride * image.height)
    buf.get(data, 0, minOf(buf.remaining(), data.size))
    val source = PlanarYUVLuminanceSource(data, plane.rowStride, image.height, 0, 0, image.width, image.height, false)
    return runCatching { reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text }.getOrNull().also { reader.reset() }
}

@Composable
private fun Viewfinder() {
    val c = Fetch.colors
    Canvas(Modifier.fillMaxSize()) {
        val side = size.minDimension * 0.62f
        val left = (size.width - side) / 2
        val top = (size.height - side) / 2
        val arm = side * 0.14f
        val w = 2.dp.toPx()
        val col = c.text
        listOf(
            Offset(left, top) to (1 to 1), Offset(left + side, top) to (-1 to 1),
            Offset(left, top + side) to (1 to -1), Offset(left + side, top + side) to (-1 to -1),
        ).forEach { (p, d) ->
            drawLine(col, p, p + Offset(arm * d.first, 0f), w, StrokeCap.Round)
            drawLine(col, p, p + Offset(0f, arm * d.second), w, StrokeCap.Round)
        }
    }
}
