package com.fetch.feature.conversation

import android.graphics.Bitmap
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fetch.core.data.MediaRepository
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.Slide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** A line drawn over a photo. Points and width are parts of the photo's width, so they fit any size of it. */
private class Line(val color: Color, val width: Float, val points: List<Offset>)

private val INKS = listOf(Color.White, Color.Black, Color(0xFFE5484D), Color(0xFFF5A524), Color(0xFF45C46B), Color(0xFF4AA8FF), Color(0xFFB277FF))

/** A look at the photo before it goes. The pencil stays away until it is asked for. */
@Composable
fun PhotoPreview(uri: Uri, startCaption: String, onSend: (caption: String, drawn: Triple<ByteArray, Int, Int>?) -> Unit, onProblem: (String) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var caption by remember { mutableStateOf(startCaption) }
    var drawing by remember { mutableStateOf(false) }
    var ink by remember { mutableStateOf(INKS[2]) }
    var thick by remember { mutableFloatStateOf(0.3f) }
    var busy by remember { mutableStateOf(false) }
    val lines = remember { mutableStateListOf<Line>() }
    LaunchedEffect(uri) {
        photo = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { decodeUpright(it, MediaRepository.MAX_IMAGE) } }.getOrNull() }
        if (photo == null) { onProblem("Couldn't read that image"); onDismiss() }
    }
    fun send() {
        val b = photo ?: return
        busy = true
        scope.launch {
            val drawn = if (lines.isEmpty()) null else withContext(Dispatchers.Default) {
                val out = ByteArrayOutputStream()
                bake(b, lines.toList()).compress(Bitmap.CompressFormat.JPEG, 84, out)
                Triple(out.toByteArray(), b.width, b.height)
            }
            onSend(caption, drawn)
            onDismiss()
        }
    }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(c.bg).navigationBarsPadding().imePadding().testTag("photo_preview")) {
            FetchTopBar("Send photo", onBack = onDismiss, actions = {
                if (drawing) IconBtn(FetchIcons.Undo, "Undo", { lines.removeLastOrNull() }, enabled = lines.isNotEmpty())
                IconBtn(if (drawing) FetchIcons.Check else FetchIcons.Edit, if (drawing) "Done drawing" else "Draw on it", { drawing = !drawing }, tint = c.text)
            })
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                photo?.let { b ->
                    Box(Modifier.aspectRatio(b.width.toFloat() / b.height, matchHeightConstraintsFirst = b.height > b.width * 1.3f)) {
                        Image(remember(b) { b.asImageBitmap() }, "Photo", contentScale = ContentScale.FillBounds, modifier = Modifier.matchParentSize())
                        var live by remember { mutableStateOf<Line?>(null) }
                        Canvas(
                            Modifier.matchParentSize().clipToBounds().testTag("photo_canvas").then(if (!drawing) Modifier else Modifier.pointerInput(ink, thick) {
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    down.consume()
                                    val w = size.width.toFloat()
                                    var now = Line(ink, 0.006f + thick * 0.05f, listOf(down.position / w))
                                    live = now
                                    while (true) {
                                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) break
                                        now = Line(now.color, now.width, now.points + ch.position / w)
                                        live = now
                                        ch.consume()
                                    }
                                    lines += now
                                    live = null
                                }
                            }),
                        ) {
                            (lines + listOfNotNull(live)).forEach { l ->
                                val path = Path().apply { l.points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x * size.width, p.y * size.width) else lineTo(p.x * size.width, p.y * size.width) } }
                                if (l.points.size == 1) drawCircle(l.color, l.width * size.width / 2, l.points[0] * size.width)
                                else drawPath(path, l.color, style = Stroke(l.width * size.width, cap = StrokeCap.Round, join = StrokeJoin.Round))
                            }
                        }
                    }
                }
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (drawing) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        INKS.forEachIndexed { i, k ->
                            Box(
                                Modifier.size(30.dp).clip(CircleShape).border(if (ink == k) 2.dp else 0.5.dp, if (ink == k) c.text else c.stroke, CircleShape).clickable { ink = k }.padding(4.dp).clip(CircleShape).background(k)
                                    .semantics { contentDescription = "Colour ${i + 1}" },
                            )
                        }
                    }
                    Slide("Pencil", thick, Brush.linearGradient(listOf(c.surfaceHighest, c.strokeStrong)), c.text) { thick = it }
                } else Row(verticalAlignment = Alignment.CenterVertically) {
                    FetchTextField(caption, { caption = it.take(1000) }, Modifier.weight(1f), placeholder = "Add a caption")
                    Spacer(Modifier.width(8.dp))
                    FetchButton("Send", ::send, enabled = photo != null && !busy, loading = busy, icon = FetchIcons.Send)
                }
            }
        }
    }
}

private fun bake(b: Bitmap, lines: List<Line>): Bitmap {
    val out = b.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = android.graphics.Canvas(out)
    val w = b.width.toFloat()
    lines.forEach { l ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = l.color.toArgb(); strokeWidth = l.width * w; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        if (l.points.size == 1) canvas.drawCircle(l.points[0].x * w, l.points[0].y * w, l.width * w / 2, p.apply { style = Paint.Style.FILL })
        else canvas.drawPath(android.graphics.Path().apply { l.points.forEachIndexed { i, o -> if (i == 0) moveTo(o.x * w, o.y * w) else lineTo(o.x * w, o.y * w) } }, p.apply { style = Paint.Style.STROKE })
    }
    return out
}
