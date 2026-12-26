package com.fetch.feature.conversation

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** What reactions do in the open chat. Each of them ends by leaving the chat, never by simply vanishing. */
class Bursts(private val clock: () -> Long = System::currentTimeMillis) {
    /** [place]: where the message is right now, as it may be scrolled meanwhile. */
    class Burst(val glyph: String, val message: String, val place: () -> Rect, val startedAt: Long, val seed: Int) {
        internal val act = Act.of(glyph)
        internal var over = false
        /** Different for every [i], and the same each time it is asked for. */
        internal fun any(i: Int): Float { var x = seed * 31 + i * 0x9E3779B9.toInt(); x = (x xor (x ushr 15)) * 0x2C1B3C6D; x = (x xor (x ushr 12)) * 0x297A2D39; return ((x xor (x ushr 15)) and 0xFFFFFF) / 16777216f }
        internal fun any(i: Int, from: Float, to: Float) = from + (to - from) * any(i)
    }

    val live = mutableStateListOf<Burst>()
    internal var now by mutableLongStateOf(clock())
    fun react(glyph: String, message: String, place: () -> Rect) { if (live.size < 6) { now = clock(); live += Burst(glyph, message, place, now, Random.nextInt()) } }
    internal fun tick() { now = clock(); live.removeAll { it.over || now - it.startedAt > LONGEST } }

    /** How far the message is pushed by what happens to it, in dp. */
    internal fun push(message: String): Offset {
        val b = live.firstOrNull { it.message == message } ?: return Offset.Zero
        val t = (now - b.startedAt) / 1000f
        fun hit(at: Float, by: Float) = if (t < at) 0f else by * exp(-(t - at) * 7f) * cos((t - at) * 26f)
        return when (b.act) {
            Act.THUMB -> Offset(0f, hit(THUMB_HIT, -13f))
            Act.SKULL -> Offset(0f, hit(SKULL_HIT, 9f))
            Act.LAUGH -> if (t in 0.35f..LAUGH_END) Offset(sin(t * 47f) * 1.6f, abs(sin(t * LAUGH_BEAT)) * 2f) else Offset.Zero
            Act.HEART -> Offset(0f, hit(BEATS[0], 3f) + hit(BEATS[1], 4f) + hit(BEATS[2], 5f))
            else -> Offset.Zero
        }
    }

    private companion object { const val LONGEST = 9_000L }
}

val LocalBursts = staticCompositionLocalOf<Bursts?> { null }

internal enum class Act {
    LAUGH, FIRE, HEART, THUMB, WOW, CRY, EYES, SKULL, /** Everything else, and what servers made themselves. */ BOUNCE;

    companion object {
        fun of(glyph: String) = when (glyph.replace("\uFE0F", "").replace(Regex("\uD83C[\uDFFB-\uDFFF]"), "")) {
            "😂", "🤣" -> LAUGH; "🔥" -> FIRE; "❤", "♥" -> HEART; "👍" -> THUMB; "😮", "😲", "😯" -> WOW; "😢", "😭" -> CRY; "👀" -> EYES; "💀", "☠" -> SKULL; else -> BOUNCE
        }
    }
}

private const val THUMB_HIT = 0.42f
private const val SKULL_HIT = 0.40f
private const val LAUGH_END = 2.5f
private const val LAUGH_BEAT = 15f
private val BEATS = floatArrayOf(0.5f, 0.95f, 1.4f)

/** Lies over the messages, and ends where they do: what falls or flies further goes behind what is around them. */
@Composable
fun BurstLayer(bursts: Bursts, modifier: Modifier = Modifier) {
    if (bursts.live.isEmpty()) return
    LaunchedEffect(Unit) { while (true) withFrameMillis { bursts.tick() } }
    val look = LocalRoomLook.current
    val measurer = rememberTextMeasurer()
    var origin by remember { mutableStateOf(Offset.Zero) }
    val texts = remember { HashMap<String, TextLayoutResult>() }
    val pictures = bursts.live.map { it.glyph }.distinct().associateWith { g -> rememberPicture(look?.emoji?.get(g.removeSurrounding(":"))) }
    Canvas(modifier.clipToBounds().testTag("reactions").onGloballyPositioned { origin = it.boundsInRoot().topLeft }) {
        val now = bursts.now
        bursts.live.forEach { b ->
            val t = (now - b.startedAt).coerceAtLeast(0) / 1000f
            val at = b.place().let { if (it.isEmpty) Rect(size.width / 2 - 1, size.height / 2 - 1, size.width / 2 + 1, size.height / 2 + 1) else it.translate(-origin) }
            val stage = Stage(this, b, t, at)
            b.over = when (b.act) {
                Act.LAUGH -> stage.laugh(); Act.FIRE -> stage.fire(); Act.HEART -> stage.heart(); Act.WOW -> stage.wow()
                Act.CRY -> stage.cry(); Act.EYES -> stage.eyes(); Act.SKULL -> stage.skull()
                else -> {
                    val pic = pictures[b.glyph]
                    val text = if (pic == null) texts.getOrPut(b.glyph) { measurer.measure(b.glyph, TextStyle(fontSize = 60.sp), maxLines = 1, softWrap = false) } else null
                    if (b.act == Act.THUMB) stage.thumb(pic, text) else stage.bounce(pic, text)
                }
            }
        }
    }
}

/** From 0 to 1 while [this] goes from [a] to [b]. */
private fun Float.part(a: Float, b: Float) = ((this - a) / (b - a)).coerceIn(0f, 1f)
private fun smooth(p: Float) = p * p * (3 - 2 * p)
private fun mix(a: Float, b: Float, p: Float) = a + (b - a) * p
/** Shoots a little over its goal and comes back. */
private fun spring(p: Float) = if (p <= 0) 0f else if (p >= 1) 1f else 1 - exp(-6f * p) * cos(p * 9f) * (1 - p)

/** One reaction, [t] seconds after it began, at the message [at]. What draws it says whether nothing of it is left. */
private class Stage(private val d: DrawScope, private val b: Bursts.Burst, private val t: Float, private val at: Rect) {
    private val u = d.run { 1.dp.toPx() }
    private val w = d.size.width
    private val h = d.size.height

    /** Where something [side] large stands on the message, and is still seen whole. */
    private fun above(side: Float, over: Float = 0.12f) = Offset(
        at.center.x.coerceIn(min(side * 0.6f, w / 2), max(w - side * 0.6f, w / 2)),
        (at.top - side * (0.5f - over)).coerceIn(min(side * 0.62f, h / 2), max(h - side * 0.55f, h / 2)),
    )

    private inline fun put(x: Float, y: Float, turn: Float = 0f, sx: Float = 1f, sy: Float = sx, crossinline draw: DrawScope.() -> Unit) =
        d.withTransform({ translate(x, y); rotate(turn, Offset.Zero); scale(sx, sy, Offset.Zero) }) { draw() }

    private fun drop(x: Float, y: Float, r: Float, turn: Float, color: Color = TEAR, alpha: Float = 1f) = put(x, y, turn) {
        val p = Path().apply { moveTo(0f, -r * 1.9f); cubicTo(r * 0.5f, -r * 0.9f, r, -r * 0.4f, r, r * 0.15f); cubicTo(r, r * 1.35f, -r, r * 1.35f, -r, r * 0.15f); cubicTo(-r, -r * 0.4f, -r * 0.5f, -r * 0.9f, 0f, -r * 1.9f); close() }
        drawPath(p, Brush.verticalGradient(listOf(Color(0xFF9BE0FF), color, TEAR_DARK), -r * 1.9f, r * 1.2f), alpha)
        drawOval(Color.White, Offset(-r * 0.55f, -r * 0.3f), Size(r * 0.42f, r * 0.7f), 0.55f * alpha)
    }

    // ───────────────────────── faces ─────────────────────────

    private fun DrawScope.head(r: Float, tall: Float = 1f, hot: Color = Color(0xFFF08A12)) {
        drawOval(Color.Black, Offset(-r * 1.02f, -r + r * 0.09f), Size(r * 2.04f, r * 2 * tall), 0.22f)
        drawOval(Brush.radialGradient(0f to Color(0xFFFFE773), 0.55f to Color(0xFFFFCB2E), 0.86f to Color(0xFFFBAE1E), 1f to hot, center = Offset(0f, -r * 0.3f), radius = r * 1.42f * tall), Offset(-r, -r), Size(r * 2, r * 2 * tall))
        drawOval(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.5f), Color.Transparent), -r * 0.95f, -r * 0.1f), Offset(-r * 0.66f, -r * 0.95f), Size(r * 1.32f, r * 0.8f))
    }

    private fun DrawScope.eye(x: Float, y: Float, r: Float, lookX: Float = 0f, lookY: Float = 0f, pupil: Float = 0.42f, open: Float = 1f) {
        drawOval(Color(0xFF6B3A06), Offset(x - r * 1.1f, y - r * 1.1f * open), Size(r * 2.2f, r * 2.2f * open), 0.55f)
        drawOval(Brush.radialGradient(listOf(Color.White, Color(0xFFE3E6EA)), Offset(x - r * 0.2f, y - r * 0.3f), r * 1.5f), Offset(x - r, y - r * open), Size(r * 2, r * 2 * open))
        val p = r * pupil
        drawOval(Color(0xFF17130F), Offset(x + lookX * r - p, y + lookY * r - p * open), Size(p * 2, p * 2 * open))
        drawCircle(Color.White, p * 0.3f * open, Offset(x + lookX * r - p * 0.35f, y + lookY * r - p * 0.4f * open), 0.9f)
    }

    private fun DrawScope.brow(x: Float, y: Float, long: Float, turn: Float, thick: Float) = withTransform({ translate(x, y); rotate(turn, Offset.Zero) }) {
        drawPath(Path().apply { moveTo(-long, thick * 0.4f); quadraticTo(0f, -long * 0.42f, long, thick * 0.4f) }, BROWN, style = Stroke(thick, cap = StrokeCap.Round))
    }

    /** Laughs so hard that it falls over and rolls away. */
    fun laugh(): Boolean {
        val side = 138 * u; val r = side / 2; val home = above(side)
        val come = spring(t.part(0f, 0.5f)); val beat = abs(sin(t * LAUGH_BEAT)) * t.part(0.3f, 0.5f)
        val wild = t.part(0.4f, LAUGH_END)
        val way = if (b.any(1) < 0.5f) -1f else 1f
        var x = home.x; var y = mix(at.center.y, home.y, come) - beat * 7 * u; var turn = sin(t * LAUGH_BEAT / 2) * (5 + 7 * wild) * t.part(0.3f, 0.6f)
        var flat = 1 + (0.5f - beat) * 0.09f
        val roll = t - LAUGH_END
        if (roll > 0) {
            // Over the edge of the message, down, and along the ground.
            val far = (if (way > 0) w - home.x else home.x) + side
            x = home.x + way * far * (roll / 1.7f).pow(1.7f)
            val ground = h - r * 0.98f; val (fall, hit) = fall(home.y, ground, 0f, 1_500 * u, roll, 0.42f)
            y = min(fall, ground); turn += way * roll * roll * 210; flat = 1 - hit * 0.16f
        }
        val shout = 0.55f + 0.45f * beat
        // What it cries flies to both sides.
        for (i in 0 until 46) {
            val born = 0.45f + i * 0.045f; val age = t - born
            if (age < 0 || age > 1.4f || born > LAUGH_END) continue
            val s = if (i % 2 == 0) -1f else 1f
            val vx = s * b.any(i * 3 + 7, 120f, 330f) * u; val vy = -b.any(i * 3 + 8, 120f, 330f) * u
            val px = home.x + s * r * 0.8f + vx * age; val py = home.y - r * 0.05f + vy * age + 620 * u * age * age
            drop(px, py, b.any(i * 3 + 9, 3f, 7f) * u, Math.toDegrees(kotlin.math.atan2((vy + 1240 * u * age).toDouble(), vx.toDouble())).toFloat() - 90)
        }
        put(x, y, turn, come * (2 - flat), come * flat) {
            head(r)
            // The mouth, with teeth above and a tongue below.
            val top = r * 0.12f; val deep = r * (0.32f + 0.42f * shout)
            val mouth = Path().apply { moveTo(-r * 0.62f, top); quadraticTo(0f, top + r * 0.16f, r * 0.62f, top); cubicTo(r * 0.58f, top + deep * 0.9f, r * 0.3f, top + deep * 1.1f, 0f, top + deep * 1.1f); cubicTo(-r * 0.3f, top + deep * 1.1f, -r * 0.58f, top + deep * 0.9f, -r * 0.62f, top); close() }
            drawPath(mouth, Brush.verticalGradient(listOf(Color(0xFF3A1605), Color(0xFF6E2C0B)), top, top + deep))
            clipPath(mouth) {
                drawOval(Color(0xFFE8504F), Offset(-r * 0.36f, top + deep * 0.62f), Size(r * 0.72f, r * 0.6f))
                drawPath(Path().apply { moveTo(-r * 0.7f, top - r * 0.1f); lineTo(r * 0.7f, top - r * 0.1f); lineTo(r * 0.6f, top + r * 0.17f); quadraticTo(0f, top + r * 0.35f, -r * 0.6f, top + r * 0.17f); close() }, Color(0xFFFDFDFD))
            }
            val jump = sin(t * 38) * 0.10f
            eye(-r * 0.46f, -r * 0.24f, r * 0.235f, jump, -0.05f, 0.34f); eye(r * 0.46f, -r * 0.24f, r * 0.235f, -jump, -0.05f, 0.34f)
            val angry = 1 - beat * 0.35f
            brow(-r * 0.4f, -r * 0.57f - beat * r * 0.05f, r * 0.2f, 34f * angry, r * 0.085f); brow(r * 0.4f, -r * 0.57f - beat * r * 0.05f, r * 0.2f, -34f * angry, r * 0.085f)
            for (s in floatArrayOf(-1f, 1f)) withTransform({ translate(s * r * 0.8f, r * 0.14f); rotate(s * -28f, Offset.Zero) }) {
                val q = r * (0.17f + 0.05f * beat)
                val p = Path().apply { moveTo(0f, -q * 1.9f); cubicTo(q * 0.6f, -q * 0.8f, q, -q * 0.3f, q, q * 0.3f); cubicTo(q, q * 1.6f, -q, q * 1.6f, -q, q * 0.3f); cubicTo(-q, -q * 0.3f, -q * 0.6f, -q * 0.8f, 0f, -q * 1.9f); close() }
                drawPath(p, Brush.verticalGradient(listOf(Color(0xFF8CD6FF), TEAR, TEAR_DARK), -q * 1.9f, q * 1.5f)); drawOval(Color.White, Offset(-q * 0.5f, -q * 0.2f), Size(q * 0.4f, q * 0.7f), 0.5f)
            }
        }
        return roll > 1.75f
    }

    /** Its jaw drops, it holds its breath, and then the air goes out of it. */
    fun wow(): Boolean {
        val side = 122 * u; val r = side / 2; val home = above(side)
        val come = spring(t.part(0f, 0.5f)); val gasp = smooth(t.part(0.35f, 1.5f)); val full = smooth(t.part(1.2f, 1.9f))
        val fly = t - 2.0f
        if (fly < 0) for (i in 0 until 26) {
            // All around is sucked in.
            val p = (t - 0.6f - i * 0.04f) / 0.5f; if (p !in 0f..1f) continue
            val a = b.any(i + 40) * 2 * PI.toFloat(); val far = b.any(i + 80, 1.3f, 2.4f) * r * (1 - p * p)
            val o = Offset(home.x + cos(a) * far, home.y + r * 0.42f + sin(a) * far); val o2 = Offset(home.x + cos(a) * (far + 12 * u), home.y + r * 0.42f + sin(a) * (far + 12 * u))
            d.drawLine(Color(0xFFFFD85A), o, o2, 2.2f * u, StrokeCap.Round, alpha = p)
        }
        var x = home.x; var y = mix(at.center.y, home.y, come); var turn = sin(t * 42) * full * 2.5f; var k = come * (1 + full * 0.2f); var jaw = gasp
        if (fly > 0) {
            // A balloon that nobody tied up.
            val way = if (b.any(1) < 0.5f) -1f else 1f
            fun path(s: Float): Offset {
                val out = smooth((s / 1.7f).coerceAtMost(1f)); val loop = min(w, 420 * u) * 0.2f * sin((s / 1.7f).coerceAtMost(1f) * PI.toFloat())
                return Offset(mix(home.x, if (way > 0) w * 0.82f else w * 0.18f, out) + sin(s * 9.5f) * loop * way, mix(home.y, -side * 1.3f, (s / 1.7f).pow(1.8f)) + (1 - cos(s * 9.5f)) * loop * 0.75f)
            }
            val o = path(fly); val o2 = path(fly + 0.02f)
            for (i in 1..9) { val s = fly - i * 0.035f; if (s > 0) path(s).let { p -> d.drawCircle(Color.White, (3 + i * 1.5f) * u, p, 0.22f * (1 - i / 10f)) } }
            x = o.x; y = o.y; turn = Math.toDegrees(kotlin.math.atan2((o2.y - o.y).toDouble(), (o2.x - o.x).toDouble())).toFloat() + 90 + sin(fly * 60) * 7
            k = 1.2f * (1 - 0.62f * (fly / 1.7f).coerceAtMost(1f)); jaw = 1 - 0.35f * fly / 1.7f
        }
        put(x, y, turn, k * (1 - 0.06f * gasp), k) {
            head(r, 1 + 0.13f * jaw)
            val big = r * (0.17f + 0.1f * jaw)
            eye(-r * 0.4f, -r * 0.22f, big, 0f, 0f, 0.5f - 0.22f * jaw); eye(r * 0.4f, -r * 0.22f, big, 0f, 0f, 0.5f - 0.22f * jaw)
            val up = r * (0.56f + 0.16f * jaw)
            brow(-r * 0.42f, -up, r * 0.2f, -10f, r * 0.075f); brow(r * 0.42f, -up, r * 0.2f, 10f, r * 0.075f)
            val mw = r * (0.16f + 0.17f * jaw); val mh = r * (0.16f + 0.38f * jaw); val my = r * 0.5f
            drawOval(Color(0xFF451C06), Offset(-mw, my - mh * 0.8f), Size(mw * 2, mh * 2))
            clipPath(Path().apply { addOval(Rect(-mw, my - mh * 0.8f, mw, my + mh * 1.2f)) }) { drawOval(Color(0xFFE8504F), Offset(-mw * 0.8f, my + mh * 0.55f), Size(mw * 1.6f, mh)) }
        }
        return fly > 1.75f
    }

    /** Cries until the chat is under water, and falls in. */
    fun cry(): Boolean {
        val side = 120 * u; val r = side / 2; val home = above(side)
        val come = spring(t.part(0f, 0.5f)); val fallen = t - 2.7f
        val high = min(h * 0.24f, 150 * u) * smooth(t.part(0.7f, 2.8f)) * (1 - smooth(t.part(3.9f, 5.0f)))
        val level = h - high
        val y0 = mix(at.center.y, home.y, come) + sin(t * 24) * 1.4f * u * t.part(0.4f, 0.8f)
        val y = if (fallen > 0) home.y + 1_100 * u * fallen * fallen else y0
        val wet = if (fallen > 0) sqrt(max(0f, level - home.y) / (1_100 * u)) else 99f
        val under = fallen > wet
        val yy = if (under) level + (fallen - wet) * 190 * u else y
        if (fallen < 0) for (s in floatArrayOf(-1f, 1f)) for (i in 0 until 30) {
            val born = 0.45f + i * 0.075f + (if (s > 0) 0.035f else 0f); val age = t - born; if (age < 0) continue
            val px = home.x + s * (r * 0.62f + (26 + 26 * b.any(i + (if (s > 0) 50 else 0))) * u * age * 2); val py = home.y + r * 0.05f - 60 * u * age + 700 * u * age * age
            if (py < level) drop(px, py, b.any(i + 90, 4f, 7.5f) * u, -s * 14 * (1 - age))
        }
        put(home.x, yy, if (fallen > 0) fallen * 26 else sin(t * 5) * 3, come) {
            head(r)
            val shut = if (t % 1.1f < 0.12f) 0.15f else 1f
            eye(-r * 0.36f, -r * 0.08f, r * 0.19f, 0.05f, 0.18f, 0.62f, shut); eye(r * 0.36f, -r * 0.08f, r * 0.19f, -0.05f, 0.18f, 0.62f, shut)
            brow(-r * 0.4f, -r * 0.44f, r * 0.19f, -24f, r * 0.075f); brow(r * 0.4f, -r * 0.44f, r * 0.19f, 24f, r * 0.075f)
            val q = r * 0.03f * sin(t * 30)
            drawPath(Path().apply { moveTo(-r * 0.3f, r * 0.58f + q); quadraticTo(0f, r * 0.3f, r * 0.3f, r * 0.58f - q) }, BROWN, style = Stroke(r * 0.09f, cap = StrokeCap.Round))
            for (s in floatArrayOf(-1f, 1f)) drawOval(Brush.verticalGradient(listOf(Color(0xFF9BE0FF), TEAR), 0f, r * 0.3f), Offset(s * r * 0.5f - r * 0.1f, r * 0.02f), Size(r * 0.2f, r * 0.26f), 0.9f)
        }
        if (under) for (i in 0 until 22) {
            // What it splashed.
            val age = fallen - wet; val vx = b.any(i + 130, -190f, 190f) * u; val vy = -b.any(i + 160, 180f, 430f) * u
            val py = level + vy * age + 620 * u * age * age; if (py < level) drop(home.x + vx * age, py, b.any(i + 190, 3f, 7f) * u, vx / u * 0.12f)
        }
        if (high > 0) {
            val stir = 1 + if (under) 2.4f * exp(-(fallen - wet) * 2.2f) else 0f
            fun water(shift: Float, up: Float, colors: List<Color>) = d.drawPath(Path().apply {
                moveTo(0f, h); var px = 0f
                while (px <= w + 8 * u) { val a = 3.4f * u * stir * (high / (40 * u)).coerceAtMost(1f); lineTo(px, level - up + sin(px / (46 * u) + t * 3.1f + shift) * a + sin(px / (21 * u) - t * 2.3f + shift) * a * 0.45f); px += 8 * u }
                lineTo(w, h); close()
            }, Brush.verticalGradient(colors, level - 8 * u, h))
            water(1.9f, 5 * u, listOf(Color(0x5E7FD0FF), Color(0x6E2F86E0))); water(0f, 0f, listOf(Color(0x8C55B6FA), Color(0xA81D62C4)))
        }
        return t > 5f
    }

    // ───────────────────────── the message burns ─────────────────────────

    private fun flame(x: Float, y: Float, wide: Float, tall: Float, lean: Float, color: Color) = d.drawPath(Path().apply {
        moveTo(x - wide / 2, y)
        cubicTo(x - wide * 0.62f, y - tall * 0.34f, x - wide * 0.08f + lean * 0.3f, y - tall * 0.52f, x + lean, y - tall)
        cubicTo(x + wide * 0.16f + lean * 0.4f, y - tall * 0.62f, x + wide * 0.66f, y - tall * 0.36f, x + wide / 2, y)
        cubicTo(x + wide * 0.4f, y + wide * 0.32f, x - wide * 0.4f, y + wide * 0.32f, x - wide / 2, y); close()
    }, color)

    /** Catches fire in the middle, burns, and slowly goes out. */
    fun fire(): Boolean {
        val lit = 0.32f
        val glow = smooth(t.part(lit, 0.75f)) * (1 - smooth(t.part(2.7f, 5.2f)))
        // What sets it on fire falls onto it.
        if (t < lit) { val p = t / lit; val y = mix(at.top - 150 * u, at.top + 6 * u, p * p); repeat(3) { i -> flame(at.center.x, y + 6 * u, (30 - i * 8) * u, (48 - i * 13) * u * (1 + 0.1f * sin(t * 50)), sin(t * 40) * 3 * u, FLAMES[i]) }; return false }
        val round = CornerRadius(min(16 * u, at.height / 2))
        val spread = 0.12f + 0.88f * smooth(t.part(lit, 0.95f))
        val black = smooth(t.part(0.7f, 2.2f)) * (1 - smooth(t.part(4.6f, 6.4f)))
        d.drawRoundRect(Color.Black, at.topLeft, at.size, round, alpha = 0.42f * black)
        val half = max(at.width / 2, 1f) * spread
        // Round, and stretched to the shape of the message, so that it has no edge.
        put(at.center.x, at.top - 4 * u, 0f, at.width / 2 + 70 * u, at.height / 2 + 78 * u) { drawCircle(Brush.radialGradient(listOf(Color(0xFFFF7A1A).copy(alpha = 0.36f * glow), Color(0xFFFF6A10).copy(alpha = 0.13f * glow), Color(0x00FF5A00)), Offset.Zero, 1f), 1f, Offset.Zero) }
        // Smoke, once there is less and less to burn.
        for (i in 0 until 22) {
            val age = t - (1.6f + i * 0.17f); if (age !in 0f..2.4f) continue
            val p = age / 2.4f; val x = at.left + at.width * b.any(i + 300) + sin(age * 2 + i) * 12 * u; val y = at.top - 20 * u - age * 74 * u; val s = (10 + 26 * p) * u
            d.drawCircle(Brush.radialGradient(listOf(Color(0xFF8B8B90).copy(alpha = 0.22f * (1 - p) * min(1f, p * 6)), Color.Transparent), Offset(x, y), s), s, Offset(x, y))
        }
        // Large tongues behind along the upper edge, small ones in front along the lower.
        fun row(y: Float, tall: Float, step: Float, from: Int, upTo: Int) {
            val n = (at.width / step).toInt().coerceIn(2, 60)
            for (layer in 0 until upTo) for (i in 0..n) {
                val x = at.left + 5 * u + (at.width - 10 * u) * i / n
                if (abs(x - at.center.x) > half) continue
                val id = from + i; val edge = 1 - 0.3f * (abs(x - at.center.x) / (at.width / 2)).pow(2)
                // Each goes out at its own time.
                val own = (glow * 1.5f - b.any(id + 600) * 0.5f).coerceIn(0f, 1f)
                val lick = 0.62f + 0.24f * sin(t * (7 + 5 * b.any(id)) + b.any(id + 100) * 6.3f) + 0.14f * sin(t * 19 + id * 2.1f)
                val high = tall * b.any(id + 200, 0.6f, 1.15f) * lick * own * edge * LAYER[layer]; if (high < 1.5f * u) continue
                flame(x, y, step * 1.9f * LAYER[layer] * min(1f, 0.35f + own), high, sin(t * 5 + id * 0.9f) * high * 0.16f, FLAMES[layer].copy(alpha = ALPHAS[layer] * min(1f, own * 2)))
            }
        }
        row(at.top + 5 * u, 74 * u, 11 * u, 0, 3)
        row(at.bottom - 1 * u, min(26 * u, at.height * 0.62f), 13 * u, 100, 3)
        for (i in 0 until 60) {
            val born = lit + 0.1f + i * 0.062f; val age = t - born; val live = b.any(i + 700, 0.7f, 1.5f)
            if (age !in 0f..live) continue
            val p = age / live; val x = at.center.x + (b.any(i + 760) - 0.5f) * 2 * half + sin(age * 6 + i) * 9 * u; val y = at.top - 16 * u - age * b.any(i + 820, 80f, 170f) * u
            d.drawCircle(if (p < 0.5f) Color(0xFFFFE08A) else Color(0xFFFF7A2A), b.any(i + 880, 1.1f, 2.4f) * u * (1 - p * 0.6f), Offset(x, y), (1 - p).pow(0.6f))
        }
        // The edge goes on glowing for a while.
        val ember = smooth(t.part(2.4f, 3.6f)) * (1 - smooth(t.part(4.9f, 6.4f)))
        if (ember > 0) {
            val wave = Brush.horizontalGradient((0..8).map { i -> Color(0xFFFF6A1F).copy(alpha = ember * (0.45f + 0.45f * sin(t * 3.4f + i * 1.7f)).coerceIn(0f, 1f)) }, at.left, at.right)
            d.drawRoundRect(wave, at.topLeft, at.size, round, style = Stroke(1.8f * u)); d.drawRoundRect(wave, at.topLeft, at.size, round, style = Stroke(5 * u), alpha = 0.3f)
        }
        return t > 6.4f
    }

    // ───────────────────────── heart, thumb, eyes, skull ─────────────────────────

    private fun hearts(x: Float, y: Float, s: Float, turn: Float, gloss: Boolean) = put(x, y, turn, s) {
        val p = Path().apply { moveTo(0f, 0.92f); cubicTo(-0.42f, 0.58f, -1f, 0.2f, -1f, -0.3f); cubicTo(-1f, -0.98f, -0.24f, -1.02f, 0f, -0.44f); cubicTo(0.24f, -1.02f, 1f, -0.98f, 1f, -0.3f); cubicTo(1f, 0.2f, 0.42f, 0.58f, 0f, 0.92f); close() }
        drawPath(p, Brush.radialGradient(listOf(Color(0xFFFF6B7E), Color(0xFFF22C46), Color(0xFFB70F2E)), Offset(-0.3f, -0.45f), 1.7f))
        if (gloss) withTransform({ translate(-0.55f, -0.46f); rotate(-38f, Offset.Zero) }) { drawOval(Color.White, Offset(-0.2f, -0.12f), Size(0.4f, 0.22f), 0.6f) }
    }

    /** Beats three times, and comes apart into many that rise out of the chat. */
    fun heart(): Boolean {
        val r = 50 * u; val home = above(r * 2, 0.34f); val burst = 1.85f
        val come = spring(t.part(0f, 0.45f))
        fun beat(at: Float) = if (t < at) 0f else exp(-(t - at) * 9f) * sin(min(1f, (t - at) * 9f) * PI.toFloat() / 2)
        if (t < burst + 0.6f) BEATS.forEachIndexed { i, a ->
            val p = (t - a) / 0.75f; if (p !in 0f..1f) return@forEachIndexed
            val grow = (8 + 44 * sqrt(p)) * u
            d.drawRoundRect(Color(0xFFF22C46), at.topLeft - Offset(grow, grow), Size(at.width + grow * 2, at.height + grow * 2), CornerRadius(16 * u + grow), alpha = 0.55f * (1 - p), style = Stroke((3.5f - 2.5f * p + i * 0.4f) * u))
        }
        if (t < burst) { val k = come * (1 + BEATS.map(::beat).sum() * 0.34f + 0.35f * t.part(1.6f, burst).pow(2)); hearts(home.x, mix(at.center.y, home.y, come), r * k, 0f, true); return false }
        val age = t - burst; var any = false
        for (i in 0 until 24) {
            val a = b.any(i) * 2 * PI.toFloat(); val out = (1 - exp(-age * 4.5f)) * b.any(i + 30, 0.4f, 2.1f) * r
            val x = home.x + cos(a) * out * 1.5f + sin(age * b.any(i + 60, 2f, 3.6f) + i) * 15 * u * min(1f, age); val s = b.any(i + 90, 7f, 19f) * u
            val y = home.y + sin(a) * out - (home.y + r * 2 + s) * (age / b.any(i + 120, 1.4f, 2.7f)).pow(1.6f)
            if (y > -s) { any = true; hearts(x, y, s * min(1f, 0.4f + age * 5), sin(age * 3 + i) * 16, s > 13 * u) }
        }
        return !any
    }

    private fun figure(pic: ImageBitmap?, text: TextLayoutResult?, x: Float, y: Float, side: Float, turn: Float, sx: Float = 1f, sy: Float = 1f) {
        if (pic != null) put(x, y, turn, sx, sy) { val s = side.toInt().coerceAtLeast(1); drawImage(pic, dstOffset = IntOffset(-s / 2, -s / 2), dstSize = IntSize(s, s)) }
        else if (text != null) { val k = side / max(1, text.size.width); put(x, y, turn, sx * k, sy * k) { drawText(text, topLeft = Offset(-text.size.width / 2f, -text.size.height / 2f)) } }
    }

    /** Punches the message from below. */
    fun thumb(pic: ImageBitmap?, text: TextLayoutResult?): Boolean {
        val side = 108 * u; val x = above(side).x; val rest = min(at.bottom + side * 0.40f, h - side * 0.35f)
        val leave = t - 1.75f
        val y: Float; val turn: Float; var k = 1f
        if (t < THUMB_HIT) { val p = t / THUMB_HIT; y = mix(h + side, rest, p * p * p); turn = mix(-28f, 0f, p) }
        else if (leave < 0) { val s = t - THUMB_HIT; y = rest + exp(-s * 6) * sin(s * 20) * 12 * u; turn = exp(-s * 4) * sin(s * 17) * 9 + smooth(t.part(0.9f, 1.15f)) * (1 - smooth(t.part(1.4f, 1.65f))) * -16; k = 1 + exp(-s * 9) * 0.22f }
        else { y = rest - 190 * u * leave + 1_050 * u * leave * leave; turn = leave * 150; }
        val s = t - THUMB_HIT
        if (s in 0f..0.5f) {
            val p = s / 0.5f; val o = Offset(x, at.bottom)
            d.drawRoundRect(Color(0xFFFFC93C), at.topLeft - Offset(30 * u * p, 30 * u * p), Size(at.width + 60 * u * p, at.height + 60 * u * p), CornerRadius(16 * u + 30 * u * p), alpha = 0.7f * (1 - p), style = Stroke(3 * u * (1 - p) + 0.5f * u))
            for (i in 0 until 14) { val a = PI.toFloat() * 2 * i / 14 + b.any(5); val near = (26 + 62 * sqrt(p)) * u; val far = near + (20 + 12 * b.any(i + 9)) * u * (1 - p); d.drawLine(Color(0xFFFFD85A), o + Offset(cos(a) * near, sin(a) * near), o + Offset(cos(a) * far, sin(a) * far), 3.4f * u * (1 - p) + 0.4f * u, StrokeCap.Round, alpha = 1 - p * 0.6f) }
        }
        figure(pic, text, x, y, side, turn, k, 2 - k)
        // A glint on it when it is pleased with itself.
        val g = t.part(1.0f, 1.5f); if (g > 0 && g < 1) put(x + side * 0.24f, y - side * 0.36f, g * 90, sin(g * PI.toFloat()) * 15 * u) { drawPath(Path().apply { moveTo(0f, -1f); quadraticTo(0.1f, -0.1f, 1f, 0f); quadraticTo(0.1f, 0.1f, 0f, 1f); quadraticTo(-0.1f, 0.1f, -1f, 0f); quadraticTo(-0.1f, -0.1f, 0f, -1f); close() }, Color.White) }
        return leave > 0 && y > h + side
    }

    /** Somebody looks over the edge of the message and reads it. Others open their eyes in the dark. */
    fun eyes(): Boolean {
        val r = 31 * u; val gap = 33 * u
        val x = at.center.x.coerceIn(min(gap + r * 1.4f, w / 2), max(w - gap - r * 1.4f, w / 2))
        // From below when there is no room above.
        val low = at.top < r * 2.7f; val way = if (low) 1f else -1f; val edge = if (low) at.bottom else at.top
        val up = when { t < 0.7f -> 0.42f * spring(t / 0.7f); t < 1.0f -> 0.42f; t < 3.2f -> mix(0.42f, 1f, spring(t.part(1.0f, 1.5f))); else -> 1 - smooth(t.part(3.2f, 3.45f)) }
        val y = edge + way * (-r * 1.25f + r * 2.6f * up)
        val lookX = when { t < 0.75f -> 0f; t < 1.0f -> -0.45f; t < 1.4f -> 0.45f; t < 2.6f -> { val p = ((t - 1.4f) % 0.6f) / 0.6f; if (p < 0.8f) mix(-0.48f, 0.48f, p / 0.8f) else mix(0.48f, -0.48f, (p - 0.8f) / 0.2f) }; else -> 0f }
        val lookY = -way * if (t in 1.4f..2.6f) 0.48f else 0.05f
        val shut = listOf(0.88f, 1.38f, 2.68f).minOf { abs(t - it) }.let { if (it < 0.09f) max(0.06f, it / 0.09f) else 1f }
        val stare = smooth(t.part(2.75f, 2.95f))
        for (i in 0 until 7) {
            val from = 0.9f + b.any(i + 10) * 1.1f; val open = smooth(t.part(from, from + 0.18f)) * (1 - smooth(t.part(3.0f + b.any(i + 20) * 0.2f, 3.3f + b.any(i + 20) * 0.2f))); if (open <= 0) continue
            val ex = w * (0.08f + 0.84f * ((i + 0.2f + 0.6f * b.any(i + 30)) / 7)); val ey = h * b.any(i + 40, 0.08f, 0.92f); if (ey in at.top - r * 3..at.bottom + r) continue
            val s = b.any(i + 50, 5f, 9f) * u; val dir = Offset(at.center.x - ex, at.center.y - ey).let { it / max(1f, it.getDistance()) } * 0.4f
            for (k in floatArrayOf(-1f, 1f)) d.eye(ex + k * s * 1.15f, ey, s, dir.x, dir.y, 0.5f, open * if (abs((t * 0.9f + b.any(i + 60)) % 1f - 0.5f) < 0.05f) 0.1f else 1f)
        }
        d.clipRect(top = if (low) edge else 0f, bottom = if (low) h else edge) {
            for (k in floatArrayOf(-1f, 1f)) withTransform({ translate(x + k * gap, y); scale(1 + stare * 0.1f, 1.24f + stare * 0.12f, Offset.Zero) }) { eye(0f, 0f, r, lookX, lookY, 0.46f - stare * 0.2f, shut) }
        }
        return t > 3.6f
    }

    private fun DrawScope.bone(r: Float, jaw: Boolean, glow: Float) {
        val light = Brush.verticalGradient(listOf(Color(0xFFFBFBF6), Color(0xFFD9D8CE), Color(0xFFA9A79B)), -r, r)
        val dark = Color(0xFF16151A)
        if (jaw) {
            drawPath(Path().apply { moveTo(-r * 0.5f, 0f); lineTo(r * 0.5f, 0f); cubicTo(r * 0.52f, r * 0.34f, r * 0.3f, r * 0.46f, 0f, r * 0.46f); cubicTo(-r * 0.3f, r * 0.46f, -r * 0.52f, r * 0.34f, -r * 0.5f, 0f); close() }, Brush.verticalGradient(listOf(Color(0xFFE6E5DC), Color(0xFF9F9D91)), 0f, r * 0.46f))
            for (i in -2..2) drawRoundRect(Color(0xFFFBFBF6), Offset(i * r * 0.16f - r * 0.068f, -r * 0.09f), Size(r * 0.136f, r * 0.2f), CornerRadius(r * 0.04f))
            return
        }
        drawPath(Path().apply {
            moveTo(-r * 0.46f, r * 0.62f); lineTo(-r * 0.5f, r * 0.36f); cubicTo(-r * 0.98f, r * 0.3f, -r, -r * 0.1f, -r * 0.94f, -r * 0.32f); cubicTo(-r * 0.8f, -r * 1.12f, r * 0.8f, -r * 1.12f, r * 0.94f, -r * 0.32f)
            cubicTo(r, -r * 0.1f, r * 0.98f, r * 0.3f, r * 0.5f, r * 0.36f); lineTo(r * 0.46f, r * 0.62f); close()
        }, light)
        for (s in floatArrayOf(-1f, 1f)) {
            drawOval(dark, Offset(s * r * 0.42f - r * 0.27f, -r * 0.24f), Size(r * 0.54f, r * 0.5f))
            if (glow > 0) drawCircle(Brush.radialGradient(listOf(Color(0xFFFF5340).copy(alpha = glow), Color(0x00FF2A1A)), Offset(s * r * 0.42f, 0f), r * 0.24f), r * 0.24f, Offset(s * r * 0.42f, 0f))
        }
        drawPath(Path().apply { moveTo(0f, r * 0.2f); lineTo(r * 0.12f, r * 0.42f); lineTo(-r * 0.12f, r * 0.42f); close() }, dark)
        for (i in -2..2) drawRoundRect(Color(0xFFFFFFFA), Offset(i * r * 0.17f - r * 0.073f, r * 0.52f), Size(r * 0.146f, r * 0.2f), CornerRadius(r * 0.04f))
        drawPath(Path().apply { moveTo(r * 0.2f, -r * 0.88f); lineTo(r * 0.3f, -r * 0.68f); lineTo(r * 0.2f, -r * 0.6f); lineTo(r * 0.34f, -r * 0.42f) }, Color(0xFF6E6C63), style = Stroke(r * 0.03f, cap = StrokeCap.Round))
    }

    /** Drops onto the message, laughs until its jaw falls off, and goes after it. */
    fun skull(): Boolean {
        val r = 54 * u; val home = above(r * 2.1f, 0.12f); val lose = 2.0f; val go = 2.65f
        val way = if (b.any(1) < 0.5f) -1f else 1f
        val s = t - SKULL_HIT
        var x = home.x; var y: Float; var turn: Float; var flat = 1f
        if (s < 0) { val p = t / SKULL_HIT; y = mix(-r * 1.5f, home.y, p * p); turn = way * 24 * (1 - p) }
        else { val hop = if (s < 0.42f) sin(s / 0.42f * PI.toFloat()) * 26 * u else 0f; y = home.y - hop; turn = -way * 10 * sin((s * 4).coerceAtMost(PI.toFloat())); flat = 1 - exp(-s * 14) * 0.18f }
        val laughing = t.part(0.95f, 1.1f) * (1 - t.part(lose, lose + 0.05f)); val chat = abs(sin(t * 21)) * laughing
        y -= chat * 5 * u; turn += sin(t * 10.5f) * 5 * laughing
        if (s in 0f..0.6f) for (i in 0 until 16) { val p = s / 0.6f; val a = PI.toFloat() * (1 + (i + 0.5f) / 16); d.drawCircle(Color(0xFFCFCDC2), b.any(i + 5, 2f, 5f) * u * (1 - p), Offset(home.x + cos(a) * (r * 0.6f + 74 * u * sqrt(p)), at.top + sin(a) * 26 * u * sqrt(p) + 30 * u * p * p), 0.7f * (1 - p)) }
        val alone = t - lose
        if (alone > 0) {
            // It notices, looks after it, and tips over.
            turn += -way * 14 * smooth(alone.part(0.2f, 0.5f))
            val jawY = home.y + r * 0.66f - 120 * u * alone + 1_000 * u * alone * alone
            put(home.x + way * 95 * u * alone, jawY, way * 330 * alone) { bone(r, true, 0f) }
        }
        val off = t - go
        if (off > 0) { x -= way * 130 * u * off; y += -70 * u * off + 950 * u * off * off; turn -= way * 230 * off }
        put(x, y, turn, 2 - flat, flat) {
            if (alone <= 0) withTransform({ translate(0f, r * (0.66f + 0.24f * chat)) }) { bone(r, true, 0f) }
            bone(r, false, smooth(t.part(0.8f, 1.1f)) * (0.75f + 0.25f * sin(t * 13)))
        }
        return off > 0 && y > h + r * 1.5f
    }

    // ───────────────────────── all others ─────────────────────────

    /** Where something is that falls from [from] onto [ground] and jumps up again and again, and how hard it is hitting it. */
    private fun fall(from: Float, ground: Float, up: Float, g: Float, time: Float, back: Float): Pair<Float, Float> {
        val high = max(0f, ground - from)
        val first = (up + sqrt(up * up + 2 * g * high)) / g
        if (time < first) return from - up * time + g * time * time / 2 to 0f
        var v = (g * first - up) * back; var left = time - first; var hard = 1f; val since = left
        var n = 0
        while (n++ < 12) { val long = 2 * v / g; if (left < long || long < 0.05f) break; left -= long; v *= back; hard *= back }
        val y = if (2 * v / g < 0.05f) ground else ground - (v * left - g * left * left / 2)
        return y to if (since < 0.09f || left < 0.09f) hard * (1 - left / 0.09f).coerceIn(0f, 1f) else 0f
    }

    /** Sprays out of the message, jumps off the bottom of the chat and leaves it on both sides. */
    fun bounce(pic: ImageBitmap?, text: TextLayoutResult?): Boolean {
        var any = false
        for (i in 0 until 16) {
            val age = t - i * 0.028f; if (age < 0) { any = true; continue }
            val side = b.any(i, 24f, 50f) * u; val way = if ((i + b.seed) % 2 == 0) -1f else 1f
            // However wide the chat is, all of them are out in good time, and none at the same one.
            val far = (if (way > 0) w - at.center.x else at.center.x) + side
            val x = at.center.x + way * far * age / b.any(i + 20, 1.5f, 3.6f)
            val (y, hit) = fall(at.center.y, h - side * 0.46f, b.any(i + 40, 230f, 620f) * u, 1_500 * u, age, b.any(i + 60, 0.68f, 0.84f))
            if (x < -side || x > w + side) continue
            any = true
            val pop = spring(age.part(0f, 0.3f)); val ground = h - 2 * u; val near = 1 - ((ground - y) / (120 * u)).coerceIn(0f, 1f)
            if (near > 0) d.drawOval(Color.Black, Offset(x - side * 0.4f * near, ground - 2 * u), Size(side * 0.8f * near, 4 * u), 0.22f * near)
            figure(pic, text, x, y + side * 0.14f * hit, side, way * age * b.any(i + 80, 120f, 340f), pop * (1 + 0.26f * hit), pop * (1 - 0.26f * hit))
        }
        return !any
    }

    private companion object {
        val TEAR = Color(0xFF3DA2F2); val TEAR_DARK = Color(0xFF1C6FCB); val BROWN = Color(0xFF6B3410)
        val FLAMES = listOf(Color(0xFFF0421A), Color(0xFFFF8A1C), Color(0xFFFFE066)); val LAYER = floatArrayOf(1f, 0.7f, 0.4f); val ALPHAS = floatArrayOf(0.82f, 0.9f, 0.95f)
    }
}
