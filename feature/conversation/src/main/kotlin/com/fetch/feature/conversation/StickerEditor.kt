package com.fetch.feature.conversation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.Motion
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.Slide
import com.fetch.core.designsystem.StickerArt
import com.fetch.core.designsystem.StickerPicture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val WORK = 512

/** The picture being cut out. Keeps the original, so what was rubbed out can be brought back. */
private class Cutting(val original: Bitmap) {
    var work: Bitmap = original.copy(Bitmap.Config.ARGB_8888, true)
    val undo = mutableStateListOf<Bitmap>()
    var version by mutableIntStateOf(0)

    fun keep() { undo += work.copy(Bitmap.Config.ARGB_8888, true); if (undo.size > 10) undo.removeAt(0) }
    fun undo() { undo.removeLastOrNull()?.let { work = it; version++ } }
    fun replace(b: Bitmap) { keep(); work = b.copy(Bitmap.Config.ARGB_8888, true); version++ }

    fun rub(from: Offset, to: Offset, width: Float, restore: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = width; strokeCap = Paint.Cap.ROUND
            if (restore) shader = BitmapShader(original, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) else xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        // A tap is a line of no length, which some versions of Android don't draw.
        Canvas(work).drawLine(from.x, from.y, to.x + 0.01f, to.y, p)
        version++
    }
}

private enum class Tool { ERASE, RESTORE }

/** Makes a sticker from a picture: cut the background away, tidy up by finger, add an outline. GIFs stay whole and moving. */
@Composable
fun StickerEditor(uri: Uri, onSave: (name: String, data: ByteArray, sheet: ByteArray?) -> Unit, onProblem: (String) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cutting by remember { mutableStateOf<Cutting?>(null) }
    var moving by remember { mutableStateOf<Pair<ByteArray, ByteArray>?>(null) }
    var tolerance by remember { mutableFloatStateOf(0.25f) }
    var tool by remember { mutableStateOf(Tool.ERASE) }
    var brush by remember { mutableFloatStateOf(0.35f) }
    var outline by remember { mutableIntStateOf(1) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    LaunchedEffect(uri) {
        withContext(Dispatchers.IO) {
            val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()?.takeIf { it.size < 25_000_000 } ?: return@withContext
            if (bytes.size > 3 && bytes.decodeToString(0, 3) == "GIF") Motion.fromGif(bytes, sticker = true)?.let { sheet -> Motion.firstFrame(sheet)?.let { moving = it to sheet } }
            if (moving == null) decodeUpright(bytes, WORK)?.let { cutting = Cutting(it) }
        }
        busy = false
        if (moving == null && cutting == null) { onProblem("Couldn't read that picture"); onDismiss() }
    }
    fun save() {
        val label = name.trim().ifEmpty { "sticker" }
        moving?.let { (first, sheet) -> onSave(label, first, sheet); onDismiss(); return }
        val cut = cutting ?: return
        busy = true
        scope.launch {
            val data = withContext(Dispatchers.Default) { StickerArt.pack(finish(cut.work, outline)) }
            busy = false
            if (data == null) onProblem("There's nothing left to save") else { onSave(label, data, null); onDismiss() }
        }
    }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(c.bg).navigationBarsPadding().imePadding().testTag("sticker_editor")) {
            FetchTopBar("New sticker", subtitle = if (moving != null) "moving" else null, onBack = onDismiss, actions = {
                val cut = cutting
                if (cut != null) IconBtn(FetchIcons.Undo, "Undo", cut::undo, enabled = cut.undo.isNotEmpty())
            })
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState(), enabled = cutting == null).padding(16.dp)) {
                moving?.let { (first, sheet) ->
                    Box(Modifier.fillMaxWidth().aspectRatio(1.1f).clip(RoundedCornerShape(16.dp)).background(c.surface), contentAlignment = Alignment.Center) { StickerPicture(first, sheet, "Preview", Modifier.fillMaxSize(0.8f)) }
                }
                cutting?.let { cut -> Board(cut, tool, 6 + brush * 60, outline, Modifier.weight(1f)) }
            }
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                cutting?.let { cut ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FetchButton("Cut out", {
                            busy = true
                            scope.launch { val b = withContext(Dispatchers.Default) { StickerArt.cut(cut.work, cut.original, tolerance) }; cut.replace(b); busy = false }
                        }, secondary = true, icon = FetchIcons.Wand, enabled = !busy)
                        Slide("Range", tolerance, Brush.linearGradient(listOf(c.surfaceHighest, c.strokeStrong)), c.text) { tolerance = it }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Pill("Eraser", tool == Tool.ERASE, { tool = Tool.ERASE })
                        Pill("Bring back", tool == Tool.RESTORE, { tool = Tool.RESTORE })
                        Slide("Brush", brush, Brush.linearGradient(listOf(c.surfaceHighest, c.strokeStrong)), c.text) { brush = it }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("No outline", "White", "Black").forEachIndexed { i, l -> Pill(l, outline == i, { outline = i }) } }
                    Spacer(Modifier.height(12.dp))
                }
                FetchTextField(name, { name = it.take(24) }, placeholder = "Name it")
                Spacer(Modifier.height(10.dp))
                FetchButton("Save sticker", ::save, Modifier.fillMaxWidth(), enabled = !busy, loading = busy && (cutting != null || moving != null))
            }
        }
    }
}

private fun finish(b: Bitmap, outline: Int): Bitmap {
    // Room for the line where the picture reaches its own edge.
    val pad = if (outline == 0) 0 else 14
    val roomy = Bitmap.createBitmap(b.width + 2 * pad, b.height + 2 * pad, Bitmap.Config.ARGB_8888).also { Canvas(it).drawBitmap(b, pad.toFloat(), pad.toFloat(), null) }
    return if (outline == 0) roomy else StickerArt.outline(roomy, if (outline == 1) android.graphics.Color.WHITE else android.graphics.Color.BLACK, 9f)
}

@Composable
private fun Board(cut: Cutting, tool: Tool, brush: Float, outline: Int, modifier: Modifier) {
    val c = Fetch.colors
    var finger by remember { mutableStateOf<Offset?>(null) }
    var drawing by remember { mutableStateOf(false) }
    // The outline is worked out again once the finger is up; following every move would stutter.
    var shown by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(cut.version, outline, drawing) { if (!drawing) shown = withContext(Dispatchers.Default) { finish(cut.work, outline) } }
    Canvas(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(0.5.dp, c.stroke, RoundedCornerShape(16.dp)).testTag("sticker_board").pointerInput(tool, brush, cut) {
            awaitEachGesture {
                fun at(o: Offset): Pair<Offset, Float> { val (origin, k) = place(Size(size.width.toFloat(), size.height.toFloat()), cut.original); return (o - origin) / k to k }
                val down = awaitFirstDown()
                down.consume()
                cut.keep()
                drawing = true
                var last = at(down.position).first
                val width = brush.dp.toPx() / at(down.position).second
                cut.rub(last, last, width, tool == Tool.RESTORE)
                finger = down.position
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    val next = at(ch.position).first
                    cut.rub(last, next, width, tool == Tool.RESTORE)
                    last = next
                    finger = ch.position
                    ch.consume()
                }
                finger = null
                drawing = false
            }
        },
    ) {
        checkers(c.surface, c.surfaceHigh)
        val (origin, k) = place(size, cut.original)
        @Suppress("UNUSED_EXPRESSION") cut.version
        val done = shown
        val b = if (drawing || done == null) cut.work else done
        val pad = (b.width - cut.original.width) / 2
        drawImage(b.asImageBitmap(), dstOffset = IntOffset((origin.x - pad * k).toInt(), (origin.y - pad * k).toInt()), dstSize = IntSize((b.width * k).toInt(), (b.height * k).toInt()))
        finger?.let { drawCircle(Color.White, brush.dp.toPx() / 2, it, style = Stroke(1.5.dp.toPx())); drawCircle(Color.Black, brush.dp.toPx() / 2 + 1.5.dp.toPx(), it, style = Stroke(1.dp.toPx())) }
    }
}

/** Where the picture lies on a board of [size], and how much it is magnified. */
private fun place(size: Size, b: Bitmap): Pair<Offset, Float> {
    val k = minOf(size.width / b.width, size.height / b.height) * 0.92f
    return Offset((size.width - b.width * k) / 2, (size.height - b.height * k) / 2) to k
}

private fun DrawScope.checkers(a: Color, b: Color) {
    drawRect(a)
    val s = 10.dp.toPx()
    var y = 0
    while (y * s < size.height) { var x = y % 2; while (x * s < size.width) { drawRect(b, Offset(x * s, y * s), Size(s, s)); x += 2 }; y++ }
}

/** Decodes a picture the right way up, its longer side at most [side]. */
internal fun decodeUpright(bytes: ByteArray, side: Int): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
    if (o.outWidth <= 0) return null
    var sample = 1
    while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= side) sample *= 2
    val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val turn = runCatching { android.media.ExifInterface(bytes.inputStream()).rotationDegrees() }.getOrDefault(0)
    val k = minOf(1f, side.toFloat() / maxOf(raw.width, raw.height))
    val m = android.graphics.Matrix().apply { postScale(k, k); postRotate(turn.toFloat()) }
    return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
}

private fun android.media.ExifInterface.rotationDegrees() = when (getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) { 6 -> 90; 3 -> 180; 8 -> 270; else -> 0 }
