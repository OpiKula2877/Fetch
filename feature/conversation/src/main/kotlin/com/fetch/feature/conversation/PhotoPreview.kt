package com.fetch.feature.conversation

import android.content.Context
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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fetch.core.data.MediaRepository
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.Slide
import com.fetch.core.designsystem.WholeScreen
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A line drawn over a photo. Points and width are parts of the photo's width, so they fit any size of it. */
class Line(val color: Color, val width: Float, val points: List<Offset>)

private val INKS = listOf(Color.White, Color.Black, Color(0xFFE5484D), Color(0xFFF5A524), Color(0xFF45C46B), Color(0xFF4AA8FF), Color(0xFFB277FF))

/** A look at one photo from the gallery before it goes. */
@Composable
fun PhotoPreview(uri: Uri, startCaption: String, onSend: (caption: String, shot: Shot) -> Unit, onProblem: (String) -> Unit, onDismiss: () -> Unit) {
    var shot by remember(uri) { mutableStateOf(Shot(uri)) }
    var caption by remember { mutableStateOf(startCaption) }
    PhotoPreview(listOf(shot), caption, { caption = it }, { shot = it }, { onSend(caption, shot); onDismiss() }, onProblem = { onProblem(it); onDismiss() }, onDismiss = onDismiss)
}

/**
 * A look at the photos before they go, all at once. The pencil stays away until it is asked for. [onMore] and
 * [onRemove] are there when the photos come from the camera; [problem] says why they came back.
 */
@Composable
fun PhotoPreview(
    shots: List<Shot>,
    caption: String,
    onCaption: (String) -> Unit,
    onDrawn: (Shot) -> Unit,
    onSend: () -> Unit,
    onProblem: (String) -> Unit,
    onDismiss: () -> Unit,
    onMore: (() -> Unit)? = null,
    onRemove: ((Shot) -> Unit)? = null,
    problem: String? = null,
) {
    val c = Fetch.colors
    val context = LocalContext.current
    // The newest one: it has just been taken.
    var picked by remember { mutableStateOf(shots.lastOrNull()?.uri) }
    val shot = shots.firstOrNull { it.uri == picked } ?: shots.lastOrNull() ?: return
    var photo by remember(shot.uri) { mutableStateOf<Bitmap?>(null) }
    var drawing by remember { mutableStateOf(false) }
    var ink by remember { mutableStateOf(INKS[2]) }
    var thick by remember { mutableFloatStateOf(0.3f) }
    val now by rememberUpdatedState(shot)
    LaunchedEffect(shot.uri) {
        photo = withContext(Dispatchers.IO) { upright(context, shot.uri, MediaRepository.MAX_IMAGE) }
        if (photo == null) onProblem("Couldn't read that image")
    }
    WholeScreen(onDismiss) {
        Column(Modifier.fillMaxSize().background(c.bg).navigationBarsPadding().imePadding().testTag("photo_preview")) {
            FetchTopBar(if (shots.size > 1) "Send ${shots.size} photos" else "Send photo", onBack = onDismiss, actions = {
                if (drawing) IconBtn(FetchIcons.Undo, "Undo", { onDrawn(shot.copy(lines = shot.lines.dropLast(1))) }, enabled = shot.lines.isNotEmpty())
                else if (onRemove != null) IconBtn(FetchIcons.Trash, "Remove this photo", { onRemove(shot) }, tint = c.text)
                IconBtn(if (drawing) FetchIcons.Check else FetchIcons.Edit, if (drawing) "Done drawing" else "Draw on it", { drawing = !drawing }, tint = c.text)
            })
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                photo?.let { b ->
                    Box(Modifier.aspectRatio(b.width.toFloat() / b.height, matchHeightConstraintsFirst = b.height > b.width * 1.3f)) {
                        Image(remember(b) { b.asImageBitmap() }, "Photo", contentScale = ContentScale.FillBounds, modifier = Modifier.matchParentSize())
                        var live by remember { mutableStateOf<Line?>(null) }
                        Canvas(
                            Modifier.matchParentSize().clipToBounds().testTag("photo_canvas").then(if (!drawing) Modifier else Modifier.pointerInput(ink, thick, shot.uri) {
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    down.consume()
                                    val w = size.width.toFloat()
                                    var line = Line(ink, 0.006f + thick * 0.05f, listOf(down.position / w))
                                    live = line
                                    while (true) {
                                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) break
                                        line = Line(line.color, line.width, line.points + ch.position / w)
                                        live = line
                                        ch.consume()
                                    }
                                    onDrawn(now.copy(lines = now.lines + line))
                                    live = null
                                }
                            }),
                        ) {
                            (shot.lines + listOfNotNull(live)).forEach { l ->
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
                } else {
                    if (problem != null) Text(problem, style = Fetch.type.small, color = c.danger)
                    if (onMore != null || shots.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState(), reverseScrolling = true), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (shots.size > 1) shots.forEachIndexed { i, s ->
                            key(s.uri) { Thumb(s, Modifier.size(52.dp).clickable { picked = s.uri }.semantics { contentDescription = "Photo ${i + 1} of ${shots.size}"; selected = s.uri == shot.uri }, chosen = s.uri == shot.uri) }
                        }
                        if (onMore != null) Row(
                            Modifier.height(52.dp).clip(RoundedCornerShape(14.dp)).background(c.surfaceHighest).border(0.5.dp, c.stroke, RoundedCornerShape(14.dp)).clickable(onClick = onMore).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(FetchIcons.Camera, null, tint = c.text, modifier = Modifier.size(18.dp))
                            Text("Take another", style = Fetch.type.bodyStrong, color = c.text)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FetchTextField(caption, { onCaption(it.take(1000)) }, Modifier.weight(1f), placeholder = "Add a caption")
                        Spacer(Modifier.width(8.dp))
                        FetchButton(if (shots.size > 1) "Send ${shots.size}" else "Send", onSend, enabled = photo != null, icon = FetchIcons.Send)
                    }
                }
            }
        }
    }
}

/** A small picture of a photo, drawing included. */
@Composable
internal fun Thumb(shot: Shot, modifier: Modifier, chosen: Boolean = false) {
    val c = Fetch.colors
    val context = LocalContext.current
    var small by remember(shot.uri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(shot.uri) { small = withContext(Dispatchers.IO) { upright(context, shot.uri, 200) } }
    val picture = remember(small, shot.lines) { small?.let { (if (shot.lines.isEmpty()) it else bake(it, shot.lines)).asImageBitmap() } }
    val shape = RoundedCornerShape(14.dp)
    Box(modifier.clip(shape).background(c.surface).border(if (chosen) 2.dp else 0.5.dp, if (chosen) c.text else c.stroke, shape)) {
        picture?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize().padding(if (chosen) 4.dp else 0.dp).clip(RoundedCornerShape(if (chosen) 10.dp else 14.dp))) }
    }
}

private fun upright(context: Context, uri: Uri, side: Int): Bitmap? =
    runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { decodeUpright(it, side) } }.getOrNull()

/** The photo as it is sent, drawing included, with its size. Takes a while. */
internal fun finished(context: Context, shot: Shot): Triple<ByteArray, Int, Int>? {
    val b = upright(context, shot.uri, MediaRepository.MAX_IMAGE) ?: return null
    val out = ByteArrayOutputStream()
    (if (shot.lines.isEmpty()) b else bake(b, shot.lines)).compress(Bitmap.CompressFormat.JPEG, if (shot.lines.isEmpty()) 82 else 84, out)
    return Triple(out.toByteArray(), b.width, b.height)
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
