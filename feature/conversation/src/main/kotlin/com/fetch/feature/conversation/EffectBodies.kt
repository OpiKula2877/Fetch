package com.fetch.feature.conversation

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.systemGestureExclusion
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.drawText
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.common.Synth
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

/** Flying bits drawn over the whole chat: reactions and small blasts. */
class Bursts {
    class Burst(val glyph: String?, val center: Offset, val startedAt: Long, val seed: Int)

    val live = androidx.compose.runtime.mutableStateListOf<Burst>()
    fun emoji(glyph: String, center: Offset) = add(Burst(glyph, center, System.currentTimeMillis(), Random.nextInt()))
    fun boom(center: Offset) = add(Burst(null, center, System.currentTimeMillis(), Random.nextInt()))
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

/** Digits as on an old clock: the unlit segments show through. */
@Composable
fun Led(text: String, color: Color, modifier: Modifier = Modifier, size: Int = 18) {
    val style = Fetch.type.mono.copy(fontFamily = GeistMono, fontWeight = FontWeight(500), fontSize = size.sp, lineHeight = (size * 1.2).sp, letterSpacing = 1.sp)
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFF0A0303)).border(0.5.dp, color.copy(alpha = 0.35f), RoundedCornerShape(6.dp)).padding(horizontal = 9.dp, vertical = 3.dp), contentAlignment = Alignment.Center) {
        Text(text.map { if (it.isDigit()) '8' else it }.joinToString(""), style = style, color = color.copy(alpha = 0.10f))
        Text(text, style = style, color = color)
    }
}

/** What stands in a bubble instead of plain words. */
@Composable
fun EffectBody(m: Message, fx: Fx, fg: Color, sub: Color) {
    val inside = Modifier.padding(start = 12.dp, end = 12.dp, top = 9.dp)
    when (fx) {
        is Fx.Sealed -> SealedBody(m, fx, fg, sub, inside)
        is Fx.Bomb -> BombBody(m, fx, fg, inside)
        is Fx.Capsule -> CapsuleBody(fx, fg, sub, inside)
        is Fx.Burn -> BurnBody(m, fx, fg, sub, inside)
        is Fx.Nuke -> NukeBody(m, fx, fg, sub, inside)
        is Fx.Event -> EventBody(m, fx, fg, sub, inside)
        is Fx.Game -> GameBody(m, fx, fg, sub, inside)
        is Fx.Theme -> ThemeBody(fx, fg, sub, inside)
        is Fx.Sweep -> Label(FetchIcons.Undo, "<SWEEP_TIME>", "Time turned back", fg, sub, inside)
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
        Label(FetchIcons.Lock, "Sealed", if (fx.hint.isBlank()) "Tap and enter the password" else "Hint: ${fx.hint}", fg, sub)
        Spacer(Modifier.height(8.dp))
        // Blacked-out lines. Their number says nothing about the real length.
        listOf(1f, 0.82f, 0.55f).forEach { w -> Box(Modifier.padding(bottom = 4.dp).fillMaxWidth(w).height(9.dp).clip(RoundedCornerShape(2.dp)).background(fg.copy(alpha = 0.85f))) }
    }
    if (asking && chat != null) UnsealDialog(fx.hint, onTry = { chat.unseal(m, it) }, onDismiss = { asking = false })
}

// ───────────────────────── bomb ─────────────────────────

@Composable
private fun BombBody(m: Message, fx: Fx.Bomb, fg: Color, modifier: Modifier) {
    val now by rememberNow(fx.at)
    val context = LocalContext.current
    val bursts = LocalBursts.current
    var centre by remember { mutableStateOf(Offset.Unspecified) }
    val left = fx.at - now
    // Only a bomb seen ticking blows up in front of us.
    val lit = remember { mutableStateOf(left > 0) }
    LaunchedEffect(left <= 0) {
        if (left <= 0 && lit.value && centre.isSpecified) {
            lit.value = false
            bursts?.boom(centre)
            Sfx.play(context, Synth.pop(), Synth.RATE)
        }
    }
    val gone = ((now - fx.at) / 700f).coerceIn(0f, 1f)
    Column(
        modifier.onGloballyPositioned { centre = it.boundsInRoot().center }
            .graphicsLayer { alpha = 1 - gone; scaleX = 1 + gone * 0.12f; scaleY = scaleX; rotationZ = if (left in 1..3_000) sin(now / 40f) * 0.6f else 0f },
    ) {
        RichText(fx.text, Fetch.type.body, fg)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(FetchIcons.Bomb, "Goes off", tint = fg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            val hot = left < 10_000 && (now / 500) % 2 == 0L
            Led(digits(left), if (hot) Color(0xFFFF8A80) else Color(0xFFFF3B30), size = 15)
        }
    }
}

// ───────────────────────── capsule ─────────────────────────

@Composable
private fun CapsuleBody(fx: Fx.Capsule, fg: Color, sub: Color, modifier: Modifier) {
    val now by rememberNow(fx.at)
    if (now >= fx.at) {
        Column(modifier) {
            RichText(fx.text, Fetch.type.body, fg)
            Text("capsule from the past, opened ${Time.short(fx.at)}", style = Fetch.type.meta, color = sub, modifier = Modifier.padding(top = 3.dp))
        }
        return
    }
    Column(modifier.width(210.dp)) {
        Label(FetchIcons.Hourglass, "Time capsule", "opens ${Time.day(fx.at)}, ${Time.clock(fx.at)}", fg, sub)
        Spacer(Modifier.height(8.dp))
        Text(digits(fx.at - now), style = Fetch.type.title.copy(fontFamily = GeistMono), color = fg)
    }
}

// ───────────────────────── burn ─────────────────────────

/** Keeps screenshots and recordings out while something burns. */
private object Secrecy { var open = 0 }

@Composable
private fun NoScreenshots() {
    val window = (LocalContext.current as? Activity)?.window ?: return
    DisposableEffect(window) {
        if (Secrecy.open++ == 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (--Secrecy.open == 0) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

@Composable
private fun BurnBody(m: Message, fx: Fx.Burn, fg: Color, sub: Color, modifier: Modifier) {
    val chat = LocalChat.current
    val ends = m.expiresAt
    when {
        m.mine -> Column(modifier) {
            RichText(fx.text, Fetch.type.body, fg)
            Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(FetchIcons.Flame, null, tint = sub, modifier = Modifier.size(11.dp))
                Spacer(Modifier.width(4.dp))
                Text("burns ${fx.seconds} s after they open it", style = Fetch.type.meta, color = sub)
            }
        }
        ends == null -> Column(modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = chat != null) { chat?.openBurning(m) }.padding(end = 6.dp)) {
            Label(FetchIcons.Flame, "Burns after reading", "Tap to open. You get ${fx.seconds} s.", fg, sub)
        }
        else -> {
            NoScreenshots()
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(ends) { while (now < ends) withFrameMillis { now = System.currentTimeMillis() } }
            val left = (ends - 1_600 - now).coerceAtLeast(0)
            val fire = ((now - (ends - 1_600)) / 1_500f).coerceIn(0f, 1f)
            Column(modifier.burning(fire, m.id.hashCode())) {
                RichText(fx.text, Fetch.type.body, fg)
                Row(Modifier.padding(top = 4.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(12.dp)) { drawArc(fg, -90f, 360f * left / (fx.seconds * 1000f), false, style = Stroke(1.6.dp.toPx())) }
                    Spacer(Modifier.width(6.dp))
                    Text("${(left + 999) / 1000} s", style = Fetch.type.meta, color = sub)
                }
            }
        }
    }
}

/** Eats the content from below with a ragged, glowing edge. */
private fun Modifier.burning(progress: Float, seed: Int): Modifier = if (progress <= 0f) this else
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val r = Random(seed)
        val steps = 26
        val edge = size.height * (1.15f - 1.35f * progress)
        val line = List(steps + 1) { i -> Offset(size.width * i / steps, edge + (r.nextFloat() - 0.5f) * 16.dp.toPx() + sin(i * 0.9f + progress * 9) * 5.dp.toPx()) }
        val gone = Path().apply { moveTo(0f, size.height + 40); line.forEach { lineTo(it.x, it.y) }; lineTo(size.width, size.height + 40); close() }
        drawPath(gone, Color.Black, blendMode = BlendMode.Clear)
        val glow = Path().apply { line.forEachIndexed { i, o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } }
        drawPath(glow, Color(0x55FF6A00), style = Stroke(9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(glow, Color(0xFFFFB347), style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        repeat(16) {
            val x = r.nextFloat() * size.width
            val rise = (r.nextFloat() + progress * 1.4f) % 1f
            drawCircle(Color(0xFFFF9A3C).copy(alpha = (1 - rise) * 0.9f), (0.6f + r.nextFloat()) * 1.4.dp.toPx(), Offset(x + sin(rise * 6 + it) * 6.dp.toPx(), edge - rise * 46.dp.toPx()))
        }
    }

// ───────────────────────── ink ─────────────────────────

/** Words under a layer of ink that comes off under the finger. */
@Composable
fun InkText(text: String, id: String, fg: Color, ground: Color, modifier: Modifier = Modifier) {
    val strokes = remember(id) { androidx.compose.runtime.mutableStateListOf<Offset>() }
    val rubbed = remember(id) { HashSet<Int>() }
    val clear = remember(id) { Animatable(0f) }
    var cleared by remember(id) { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(cleared) { if (cleared) clear.animateTo(1f, tween(450)) else while (true) { delay(90); tick++ } }
    Box(
        // Rubbing starts near the edge of the screen, where Android would take it for going back, also a moment after it is clear.
        modifier.systemGestureExclusion().semantics { contentDescription = if (cleared) text else "Hidden in ink, rub to read" }.pointerInput(id, cleared) {
            if (cleared) return@pointerInput
            val cols = 12
            val rows = (size.height / 14.dp.toPx()).toInt().coerceIn(1, 20)
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                fun rub(o: Offset) {
                    strokes += o
                    val x = (o.x / size.width * cols).toInt()
                    val y = (o.y / size.height * rows).toInt()
                    for (dx in -1..1) if (x + dx in 0 until cols && y in 0 until rows) rubbed += y * cols + x + dx
                    if (rubbed.size > cols * rows * 0.62f) cleared = true
                }
                var moved = false
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    if (!moved && (ch.position - down.position).getDistance() < 3.dp.toPx()) continue
                    if (!moved) { strokes += Offset.Unspecified; rub(down.position); moved = true }
                    rub(ch.position)
                    ch.consume()
                }
            }
        },
    ) {
        RichText(text, Fetch.type.body, fg, Modifier.graphicsLayer { alpha = if (cleared || strokes.isNotEmpty()) 1f else 0f })
        if (clear.value < 1f) Canvas(Modifier.matchParentSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; alpha = 1 - clear.value }) {
            val pad = 3.dp.toPx()
            drawRoundRect(ground, Offset(-pad, -pad / 2), Size(size.width + 2 * pad, size.height + pad), CornerRadius(6.dp.toPx()))
            val r = Random(id.hashCode())
            val n = (size.width * size.height / 5.dp.toPx() / 5.dp.toPx()).toInt().coerceIn(80, 1400)
            repeat(n) {
                val phase = r.nextFloat() * 6.28f
                val at = Offset(r.nextFloat() * size.width + sin(tick * 0.35f + phase) * 2.dp.toPx(), r.nextFloat() * size.height + sin(tick * 0.27f + phase * 2) * 1.6.dp.toPx())
                drawCircle(fg.copy(alpha = 0.25f + 0.65f * r.nextFloat()), (0.35f + r.nextFloat() * 0.65f) * 0.95.dp.toPx(), at)
            }
            val wipe = Path()
            var fresh = true
            strokes.forEach { o -> if (o == Offset.Unspecified) fresh = true else if (fresh) { wipe.moveTo(o.x, o.y); fresh = false } else wipe.lineTo(o.x, o.y) }
            drawPath(wipe, Color.Black, style = Stroke(24.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = BlendMode.Clear)
        }
    }
}

// ───────────────────────── nuke ─────────────────────────

@Composable
private fun NukeBody(m: Message, fx: Fx.Nuke, fg: Color, sub: Color, modifier: Modifier) {
    val chat = LocalChat.current
    val swept = chat?.blasts?.collectAsStateWithLifecycle()?.value?.firstOrNull { it.id == m.id }?.swept == true
    val now by rememberNow(fx.at)
    val left = fx.at - now
    Column(modifier.width(196.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(FetchIcons.Nuke, null, tint = if (swept) sub else fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("<NUKE>", style = Fetch.type.mono, color = if (swept) sub else fg)
        }
        Spacer(Modifier.height(8.dp))
        Led(if (swept) "--:--" else digits(left), if (swept) Color(0xFF7A4A47) else Color(0xFFFF3B30), Modifier.fillMaxWidth(), size = 26)
        Text(
            when { swept -> "time was turned back"; left > 0 -> "goes off ${Time.day(fx.at).lowercase()} at ${Time.clock(fx.at)}"; else -> "went off" },
            style = Fetch.type.meta, color = sub, modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
        )
    }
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
    val pictures = bursts.live.mapNotNull { it.glyph }.distinct().associateWith { g -> rememberPicture(look?.emoji?.get(g.removeSurrounding(":"))) }
    Canvas(modifier.onGloballyPositioned { origin = it.boundsInRoot().topLeft }) {
        bursts.live.forEach { b ->
            val t = ((now - b.startedAt) / LIFE.toFloat()).coerceIn(0f, 1f)
            val r = Random(b.seed)
            val at = b.center - origin
            if (b.glyph == null) {
                boom(at, t, r)
            } else repeat(13) { i ->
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

private fun androidx.compose.ui.graphics.drawscope.DrawScope.boom(at: Offset, t: Float, r: Random) {
    val flash = (1 - t * 5).coerceAtLeast(0f)
    if (flash > 0) drawCircle(Color.White.copy(alpha = flash), 90.dp.toPx() * (0.4f + t * 4), at)
    drawCircle(Color.White.copy(alpha = (1 - t) * 0.5f), 170.dp.toPx() * (1 - (1 - t) * (1 - t)), at, style = Stroke((1 - t) * 5.dp.toPx() + 0.5f))
    repeat(46) {
        val a = r.nextFloat() * 2 * PI
        val v = (40 + r.nextFloat() * 230).dp.toPx()
        val ease = 1 - (1 - t) * (1 - t)
        val p = Offset(at.x + (kotlin.math.cos(a) * v * ease).toFloat(), at.y + (sin(a) * v * ease).toFloat() + 130.dp.toPx() * t * t)
        val hot = r.nextFloat()
        drawCircle(androidx.compose.ui.graphics.lerp(Color(0xFFFFD9A0), Color(0xFF6A6A6A), (t * 1.6f + hot * 0.3f).coerceAtMost(1f)).copy(alpha = (1 - t).coerceIn(0f, 1f)), (1 + r.nextFloat() * 3).dp.toPx() * (1 - t * 0.5f), p)
    }
}
