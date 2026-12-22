package com.fetch.feature.settings

import android.graphics.Bitmap
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fetch.core.designsystem.Banner
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.ProfilePicture
import com.fetch.core.designsystem.Slide
import com.fetch.core.model.ProfileLook

private const val CLOSEST = 5f

/** Moves and zooms a picture behind the frame of a banner, with the profile picture where it will cover it. */
@Composable
internal fun BannerEditor(picture: Bitmap, avatar: ByteArray?, name: String, look: ProfileLook, onDone: (RectF) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val image = remember(picture) { picture.asImageBitmap() }
    var zoom by remember { mutableFloatStateOf(1f) }
    /** The picture's middle, away from the frame's, in frame widths. */
    var shift by remember { mutableStateOf(Offset.Zero) }
    var busy by remember { mutableStateOf(false) }

    // Everything in widths of the frame: it is 1 wide and [tall] high.
    val tall = 1 / Banner.RATIO
    val shape = picture.width / picture.height.toFloat()
    val fit = if (shape > Banner.RATIO) tall * shape else 1f
    fun room(z: Float) = Offset((fit * z - 1) / 2, (fit * z / shape - tall) / 2)
    fun move(by: Offset, z: Float) {
        zoom = z.coerceIn(1f, CLOSEST)
        val most = room(zoom)
        shift = Offset((shift.x + by.x).coerceIn(-most.x, most.x), (shift.y + by.y).coerceIn(-most.y, most.y))
    }
    val most = room(zoom)
    fun part(): RectF {
        val w = fit * zoom; val h = w / shape
        val left = (w - 1) / 2 - shift.x; val top = (h - tall) / 2 - shift.y
        return RectF((left / w).coerceIn(0f, 1f), (top / h).coerceIn(0f, 1f), ((left + 1) / w).coerceIn(0f, 1f), ((top + tall) / h).coerceIn(0f, 1f))
    }

    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(c.bg).navigationBarsPadding().testTag("banner_editor")) {
            FetchTopBar("Banner", onBack = onDismiss)
            BoxWithConstraints(
                Modifier.fillMaxWidth().weight(1f).clipToBounds().pointerInput(picture) {
                    detectTransformGestures { _, pan, scale, _ -> move(Offset(pan.x / size.width, pan.y / size.width), zoom * scale) }
                },
            ) {
                val px = constraints.maxWidth.toFloat()
                val top = (constraints.maxHeight - px * tall) / 2
                Canvas(Modifier.fillMaxSize()) {
                    val w = px * fit * zoom; val h = w / shape
                    val at = IntOffset(((px - w) / 2 + shift.x * px).toInt(), (top + (px * tall - h) / 2 + shift.y * px).toInt())
                    drawImage(image, dstOffset = at, dstSize = IntSize(w.toInt(), h.toInt()), filterQuality = FilterQuality.Medium)
                    // What is outside stays visible, only darker.
                    drawRect(c.bg.copy(alpha = 0.72f), Offset.Zero, Size(size.width, top))
                    drawRect(c.bg.copy(alpha = 0.72f), Offset(0f, top + px * tall), Size(size.width, size.height - top - px * tall))
                    drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.45f to c.bg.copy(alpha = 0.2f), 1f to c.bg.copy(alpha = 0.85f), startY = top, endY = top + px * tall), Offset(0f, top), Size(px, px * tall))
                    drawRect(Color.White, Offset(1f, top), Size(px - 2, px * tall), style = Stroke(1.dp.toPx()))
                    // An arrow on each side that still has picture left; it goes out at the end of the road.
                    val s = 5.dp.toPx(); val gap = 12.dp.toPx(); val mid = top + px * tall / 2
                    fun arrow(tip: Offset, dir: Offset, left: Float) {
                        val color = if (left > 0.004f) Color.White else Color.White.copy(alpha = 0.18f)
                        val side = Offset(dir.y, dir.x)
                        drawLine(color, tip, tip - dir * s + side * s, 1.6.dp.toPx(), StrokeCap.Round)
                        drawLine(color, tip, tip - dir * s - side * s, 1.6.dp.toPx(), StrokeCap.Round)
                    }
                    arrow(Offset(gap, mid), Offset(-1f, 0f), most.x - shift.x)
                    arrow(Offset(px - gap, mid), Offset(1f, 0f), most.x + shift.x)
                    arrow(Offset(px / 2, top - gap), Offset(0f, -1f), most.y - shift.y)
                    arrow(Offset(px / 2, top + px * tall * (Banner.FACE_Y + Banner.FACE_R) + gap * 1.6f), Offset(0f, 1f), most.y + shift.y)
                }
                with(LocalDensity.current) {
                    val high = px * tall
                    val r = 47.dp
                    Box(Modifier.offset((px / 2).toDp() - r, (top + high).toDp() - 56.dp).background(c.bg, CircleShape).padding(3.dp)) { ProfilePicture(name, avatar, look = look, size = 88.dp) }
                }
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text("Drag to move, pinch to zoom. The bright part is your banner; it fades towards the bottom.", style = Fetch.type.small, color = c.textSecondary)
                Spacer(Modifier.height(10.dp))
                Slide("Zoom", (zoom - 1) / (CLOSEST - 1), Brush.linearGradient(listOf(c.surfaceHighest, c.strokeStrong)), c.text) { move(Offset.Zero, 1 + it * (CLOSEST - 1)) }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FetchButton("Reset", { zoom = 1f; shift = Offset.Zero }, Modifier.weight(1f), secondary = true)
                    FetchButton("Use it", { busy = true; onDone(part()) }, Modifier.weight(1f), loading = busy, enabled = !busy)
                }
            }
        }
    }
}

/** Something to paint over: the used part framed, and black where the profile picture sits. */
internal fun bannerTemplate(): Bitmap {
    val w = 1680
    val h = (w / Banner.RATIO).toInt()
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(out)
    canvas.drawColor(0xFF2A2D33.toInt())
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    // A quiet grid with the middle marked, to measure by.
    p.color = 0x22FFFFFF; p.strokeWidth = 2f
    var x = 0f
    while (x <= w) { canvas.drawLine(x, 0f, x, h.toFloat(), p); x += w / 14f }
    var y = 0f
    while (y <= h) { canvas.drawLine(0f, y, w.toFloat(), y, p); y += h / 5f }
    // The page swallows the lower half bit by bit.
    p.shader = android.graphics.LinearGradient(0f, h * 0.45f, 0f, h.toFloat(), 0x00000000, 0x99000000.toInt(), android.graphics.Shader.TileMode.CLAMP)
    canvas.drawRect(0f, h * 0.45f, w.toFloat(), h.toFloat(), p)
    p.shader = null
    p.style = Paint.Style.STROKE; p.strokeWidth = 8f; p.color = 0xFFFFFFFF.toInt()
    canvas.drawRect(4f, 4f, w - 4f, h - 4f, p)
    p.style = Paint.Style.FILL; p.color = 0xFF000000.toInt()
    canvas.drawCircle(w / 2f, h * Banner.FACE_Y, h * Banner.FACE_R, p)
    p.style = Paint.Style.STROKE; p.strokeWidth = 4f; p.color = 0xFFFFFFFF.toInt(); p.pathEffect = DashPathEffect(floatArrayOf(18f, 14f), 0f)
    canvas.drawCircle(w / 2f, h * Banner.FACE_Y, h * Banner.FACE_R, p)
    p.style = Paint.Style.FILL; p.pathEffect = null; p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    fun say(text: String, tx: Float, ty: Float, size: Float, align: Paint.Align, alpha: Int = 255) {
        p.textSize = size; p.textAlign = align; p.color = 0xFFFFFF or (alpha shl 24); canvas.drawText(text, tx, ty, p)
    }
    say("Paint anywhere inside the white frame", w / 2f, h * 0.20f, 46f, Paint.Align.CENTER)
    say("$w × $h", w / 2f, h * 0.30f, 32f, Paint.Align.CENTER, 170)
    say("fades out from here down", 48f, h * 0.56f, 30f, Paint.Align.LEFT, 170)
    say("profile picture", w / 2f, h * 0.80f, 32f, Paint.Align.CENTER, 200)
    say("covers this", w / 2f, h * 0.87f, 32f, Paint.Align.CENTER, 200)
    return out
}
