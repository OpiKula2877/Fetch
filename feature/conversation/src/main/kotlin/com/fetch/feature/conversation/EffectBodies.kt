package com.fetch.feature.conversation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.drawText
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.common.Synth
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.GeistMono
import com.fetch.core.designsystem.Sfx
import com.fetch.core.designsystem.StickerPicture
import com.fetch.core.designsystem.Time
import com.fetch.core.designsystem.digits
import com.fetch.core.model.Message
import com.fetch.core.protocol.Fx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** The open chat, for messages that do something. Null where messages are only quoted. */
val LocalChat = staticCompositionLocalOf<ConversationViewModel?> { null }

/** Flying bits drawn over the whole chat: reactions. */
class Bursts {
    class Burst(val glyph: String, val center: Offset, val startedAt: Long, val seed: Int)

    val live = androidx.compose.runtime.mutableStateListOf<Burst>()
    fun emoji(glyph: String, center: Offset) = add(Burst(glyph, center, System.currentTimeMillis(), Random.nextInt()))
    private fun add(b: Burst) { if (live.size < 6) live += b }
}

val LocalBursts = staticCompositionLocalOf<Bursts?> { null }

/** The time, as often as a countdown to [until] needs it: rarely when it is far away. */
@Composable
fun rememberNow(until: Long): State<Long> = produceState(System.currentTimeMillis(), until) {
    while (value < until + 2_000) {
        // Wake right after the second turns, so digits don't skip.
        delay(if (until - value > 3_600_000) 1_000 - value % 1_000 else 200)
        value = System.currentTimeMillis()
    }
}

/** What stands in a bubble instead of plain words. */
@Composable
fun EffectBody(m: Message, fx: Fx, fg: Color, sub: Color) {
    val inside = Modifier.padding(start = 12.dp, end = 12.dp, top = 9.dp)
    when (fx) {
        is Fx.Sealed -> SealedBody(m, fx, fg, sub, inside)
        is Fx.Event -> EventBody(m, fx, fg, sub, inside)
        is Fx.Game -> GameBody(m, fx, fg, sub, inside)
        is Fx.Theme -> ThemeBody(fx, fg, sub, inside)
        else -> RichText(m.body, Fetch.type.body, fg, inside)
    }
}

@Composable
internal fun Label(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String?, fg: Color, sub: Color, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(fg.copy(alpha = 0.09f)), contentAlignment = Alignment.Center) { Icon(icon, null, tint = fg, modifier = Modifier.size(15.dp)) }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, style = Fetch.type.bodyStrong, color = fg)
            if (text != null) Text(text, style = Fetch.type.meta, color = sub)
        }
    }
}

// ───────────────────────── sealed ─────────────────────────

@Composable
private fun SealedBody(m: Message, fx: Fx.Sealed, fg: Color, sub: Color, modifier: Modifier) {
    val chat = LocalChat.current
    val open = chat?.unsealed?.collectAsStateWithLifecycle()?.value?.get(m.id)
    var asking by remember { mutableStateOf(false) }
    if (open != null) {
        Column(modifier) {
            RichText(open, Fetch.type.body, fg)
            Row(Modifier.clip(RoundedCornerShape(6.dp)).clickable { chat.reseal(m) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(FetchIcons.Lock, null, tint = sub, modifier = Modifier.size(10.dp))
                Spacer(Modifier.width(5.dp))
                Text("open until you leave · lock now", style = Fetch.type.meta, color = sub)
            }
        }
        return
    }
    Column(modifier.width(220.dp).clip(RoundedCornerShape(10.dp)).clickable(enabled = chat != null) { asking = true }) {
        Label(FetchIcons.Lock, "Sealed", if (fx.hint.isBlank()) "${Device.TAP} and enter the password" else "Hint: ${fx.hint}", fg, sub)
        Spacer(Modifier.height(8.dp))
        // Blacked-out lines. Their number says nothing about the real length.
        listOf(1f, 0.82f, 0.55f).forEach { w -> Box(Modifier.padding(bottom = 4.dp).fillMaxWidth(w).height(9.dp).clip(RoundedCornerShape(2.dp)).background(fg.copy(alpha = 0.85f))) }
    }
    if (asking && chat != null) UnsealDialog(fx.hint, onTry = { chat.unseal(m, it) }, onDismiss = { asking = false })
}

// ───────────────────────── sticker ─────────────────────────

/** A sticker somebody made, as large as they sent it. */
@Composable
fun SentSticker(m: Message, fx: Fx.Sticker, load: suspend (Message) -> java.io.File?) {
    val bytes by produceState<ByteArray?>(null, m.id, m.attachment?.localPath) { value = load(m)?.let { f -> withContext(Dispatchers.IO) { runCatching { f.readBytes() }.getOrNull() } } }
    val w = (m.attachment?.width ?: 1).coerceAtLeast(1)
    val h = (m.attachment?.height ?: 1).coerceAtLeast(1)
    val side = fx.size.coerceIn(Fx.MIN_STICKER, Fx.MAX_STICKER).dp
    val ratio = if (fx.sheet != null) 1f else (w.toFloat() / h).coerceIn(0.2f, 5f)
    val shape = if (ratio >= 1) Modifier.width(side).aspectRatio(ratio) else Modifier.height(side).aspectRatio(ratio, matchHeightConstraintsFirst = true)
    StickerPicture(bytes, fx.sheet, "Sticker ${fx.name}", shape.padding(2.dp))
}

/** Bits flying over the chat. */
@Composable
fun BurstLayer(bursts: Bursts, modifier: Modifier = Modifier) {
    if (bursts.live.isEmpty()) return
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { withFrameMillis { now = System.currentTimeMillis() }; bursts.live.removeAll { now - it.startedAt > LIFE } }
    }
    val look = LocalRoomLook.current
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val style = Fetch.type.display
    var origin by remember { mutableStateOf(Offset.Zero) }
    val pictures = bursts.live.map { it.glyph }.distinct().associateWith { g -> rememberPicture(look?.emoji?.get(g.removeSurrounding(":"))) }
    Canvas(modifier.onGloballyPositioned { origin = it.boundsInRoot().topLeft }) {
        bursts.live.forEach { b ->
            val t = ((now - b.startedAt) / LIFE.toFloat()).coerceIn(0f, 1f)
            val r = Random(b.seed)
            val at = b.center - origin
            repeat(13) { i ->
                val angle = -PI / 2 + (r.nextFloat() - 0.5f) * PI * 1.35
                val speed = (90 + r.nextFloat() * 170).dp.toPx()
                val x = at.x + (kotlin.math.cos(angle) * speed * t).toFloat()
                val y = at.y + (sin(angle) * speed * t).toFloat() + 210.dp.toPx() * t * t
                val scale = (0.55f + r.nextFloat() * 0.9f) * (if (t < 0.12f) t / 0.12f else 1f)
                val fade = ((1 - t) * 2.4f).coerceAtMost(1f)
                val spin = (r.nextFloat() - 0.5f) * 220 * t
                val pic = pictures[b.glyph]
                val side = 24.dp.toPx() * scale
                drawContext.canvas.save()
                drawContext.transform.translate(x, y)
                drawContext.transform.rotate(spin, Offset.Zero)
                if (pic != null) drawImage(pic, dstOffset = androidx.compose.ui.unit.IntOffset((-side / 2).toInt(), (-side / 2).toInt()), dstSize = androidx.compose.ui.unit.IntSize(side.toInt().coerceAtLeast(1), side.toInt().coerceAtLeast(1)), alpha = fade)
                else {
                    val l = measurer.measure(b.glyph, style)
                    drawContext.transform.scale(scale, scale, Offset.Zero)
                    drawText(l, topLeft = Offset(-l.size.width / 2f, -l.size.height / 2f), alpha = fade)
                }
                drawContext.canvas.restore()
            }
        }
    }
}

private const val LIFE = 1_500L
