package com.fetch.feature.intro

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Draws one frame of the intro onto a native canvas, edge to edge: green static,
 * the boot log, the LED skull (slam, laugh, punch into the lens) and the wordmark.
 *
 * Every size comes from the canvas itself, never from fixed pixels, so the same
 * frame fills a small phone, a tall phone, a tablet or a landscape screen. The
 * skull is two tiny bitmaps (head and jaw) scaled up without filtering, then an
 * LED grille is multiplied over it, so a frame costs a handful of draw calls.
 */
internal class IntroRenderer(typeface: Typeface, private val density: Float) {

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.typeface = typeface }
    private val fill = Paint()
    private val advance: Float = run {
        text.textSize = 100f
        text.measureText("0") / 100f
    }

    private val head = maskBitmap(SkullMask.HEAD)
    private val jaw = maskBitmap(SkullMask.JAW)
    private val pixels = Paint().apply { isFilterBitmap = false }
    private val tinted = Paint().apply { isFilterBitmap = false }
    private val grilleTile = grille()
    private val grilleShader = BitmapShader(grilleTile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    private val grillePaint = Paint().apply {
        shader = grilleShader
        xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
    }
    private val grilleMatrix = Matrix()
    private val dst = RectF()

    private val white = 0xFFF0F0F0.toInt()
    private val magenta = 0xFFE0249A.toInt()
    private val blue = 0xFF2A36F0.toInt()
    private val green = 0xFF35E06A.toInt()
    private val yellow = 0xFFE8E04A.toInt()
    private val phosphor = 0xFF46D27A.toInt()
    private val dimGreen = 0xFF2E8F52.toInt()
    private val grey = 0xFF8C8C8C.toInt()
    private val red = 0xFFE5484D.toInt()

    fun glitch(t: Long, tl: Timeline): Float {
        var g = 0f
        tl.glitches.forEach { r ->
            if (t in r) {
                val p = (t - r.first).toFloat() / (r.last - r.first + 1)
                g = max(g, 1f - p * 0.55f)
            }
        }
        if (t in tl.skullStart until tl.collapseStart && hash((t / 70).toInt(), 9) > 0.88f) g = max(g, 0.4f)
        if (tl.jaw(t) > 0.92f) g = max(g, 0.22f)
        return g
    }

    fun draw(c: Canvas, w: Float, h: Float, t: Long, tl: Timeline, skipping: Boolean) {
        c.drawColor(0xFF000000.toInt())
        val g = glitch(t, tl)
        when {
            t < tl.crtEnd -> drawStatic(c, w, h, t, 1f)
            tl.hasLog && t < tl.skullStart -> drawLog(c, w, h, t, tl, g)
            t < tl.wordStart -> drawSkullPhase(c, w, h, t, tl, g)
            else -> drawWordmark(c, w, h, t - tl.wordStart)
        }
        if (!skipping && tl === Timeline.FULL && t in 600 until tl.wordStart) {
            text.textSize = 10f * density
            text.letterSpacing = 0.14f
            text.color = 0x5CA1A1A1
            val label = "tap to skip"
            c.drawText(label, (w - text.measureText(label)) / 2, h - 36f * density, text)
            text.letterSpacing = 0f
        }
    }

    // ───────────────────────── static & log ─────────────────────────

    /** Analogue interference: green bands sliding across the whole screen. */
    private fun drawStatic(c: Canvas, w: Float, h: Float, t: Long, strength: Float) {
        val frame = (t / 40).toInt()
        val bands = 26
        for (i in 0 until bands) {
            val y = hash(i, frame) * h
            val bh = (0.004f + hash(i, frame + 1).pow(3) * 0.05f) * h
            val x = (hash(i, frame + 2) - 0.6f) * w
            val bw = w * (0.5f + hash(i, frame + 3) * 1.2f)
            fill.color = if (i % 5 == 0) phosphor else dimGreen
            fill.alpha = (strength * (30 + 120 * hash(i, frame + 4))).toInt()
            c.drawRect(x, y, x + bw, y + bh, fill)
        }
        // Fine grain, a few hundred specks.
        fill.color = phosphor
        val speck = max(1f, density)
        for (i in 0 until 260) {
            fill.alpha = (strength * 140 * hash(i, frame + 9)).toInt()
            val x = hash(i, frame + 5) * w
            val y = hash(i, frame + 6) * h
            c.drawRect(x, y, x + speck * (1 + 4 * hash(i, frame + 7)), y + speck, fill)
        }
    }

    private fun drawLog(c: Canvas, w: Float, h: Float, t: Long, tl: Timeline, g: Float) {
        // Size the text so the longest line spans the screen, within readable limits.
        val margin = max(12f * density, w * 0.035f)
        val size = ((w - 2 * margin) / (LOG_COLS * advance)).coerceIn(8.5f * density, 15f * density)
        text.textSize = size
        val lineH = size * 1.45f
        val top = max(28f * density, h * 0.045f)
        val per = (tl.logEnd - tl.logStart).toFloat() / BOOT_LOG.size
        val shown = ((t - tl.logStart) / per).toInt().coerceIn(0, BOOT_LOG.size)
        val maxLines = ((h - top - 24f * density) / lineH).toInt().coerceAtLeast(1)
        val first = max(0, shown - maxLines)
        for (i in first until shown) {
            val y = top + (i - first + 1) * lineH
            val dx = if (g > 0f && hash(i, (t / 40).toInt()) > 0.6f) (hash(i, 3) - 0.5f) * w * 0.08f * g else 0f
            drawLogLine(c, BOOT_LOG[i], margin + dx, y, g)
        }
        if ((t / 200) % 2 == 0L) {
            fill.color = phosphor
            fill.alpha = 230
            val y = top + (shown - first + 1) * lineH
            c.drawRect(margin, y - size * 0.8f, margin + size * advance, y + size * 0.15f, fill)
        }
        // The last lines tear into static just before the skull.
        val tail = 1f - ((tl.skullStart - t).toFloat() / 120f).coerceIn(0f, 1f)
        if (tail > 0f) drawStatic(c, w, h, t, tail * 0.8f)
    }

    private fun drawLogLine(c: Canvas, line: String, x: Float, y: Float, g: Float) {
        var cx = x
        val tag = line.take(8)
        val rest = line.drop(8)
        when (tag) {
            "[  OK  ]" -> {
                text.color = grey; c.drawText("[", cx, y, text); cx += text.measureText("[")
                text.color = phosphor; c.drawText("  OK  ", cx, y, text); cx += text.measureText("  OK  ")
                text.color = grey; c.drawText("]", cx, y, text); cx += text.measureText("]")
            }
            "[FAILED]" -> {
                text.color = grey; c.drawText("[", cx, y, text); cx += text.measureText("[")
                text.color = red; c.drawText("FAILED", cx, y, text); cx += text.measureText("FAILED")
                text.color = grey; c.drawText("]", cx, y, text); cx += text.measureText("]")
            }
            else -> {
                text.color = 0xFF5F7F68.toInt(); c.drawText(tag, cx, y, text); cx += text.measureText(tag)
            }
        }
        text.color = if (tag.startsWith("[    ")) 0xFF7FA08A.toInt() else 0xFFB8D8C2.toInt()
        if (g > 0.4f) {
            text.color = magenta; text.alpha = 150; c.drawText(rest, cx - 2 * density * g, y, text)
            text.color = blue; text.alpha = 150; c.drawText(rest, cx + 2 * density * g, y, text)
            text.color = 0xFFB8D8C2.toInt()
        }
        c.drawText(rest, cx, y, text)
    }

    // ───────────────────────── the skull ─────────────────────────

    /** Cell size at rest: as big as the screen allows, leaving room for the jaw to drop. */
    private fun restCell(w: Float, h: Float) = min(w * 0.9f / SkullMask.COLS, h * 0.7f / (SkullMask.ROWS + JAW_DROP))

    private fun drawSkullPhase(c: Canvas, w: Float, h: Float, t: Long, tl: Timeline, g: Float) {
        val local = t - tl.skullStart
        val frame = (t / 45).toInt()
        val open = tl.jaw(t)

        // Zoom: slams in from far too close, settles with a small overshoot, breathes while it
        // laughs, then lunges into the lens.
        var zoom = 1f
        if (local < SLAM) {
            val p = local.toFloat() / SLAM
            zoom = 1f + 2.6f * (1f - p).pow(3) - 0.07f * sin(PI.toFloat() * p) * (p)
        }
        zoom += 0.035f * open
        var fade = 1f
        if (t >= tl.collapseStart) {
            val p = ((t - tl.collapseStart).toFloat() / (tl.wordStart - tl.collapseStart)).coerceIn(0f, 1f)
            zoom *= 1f + 4.5f * p.pow(2.2f)
            fade = 1f - ((p - 0.55f) / 0.45f).coerceIn(0f, 1f)
        }

        val cell = restCell(w, h) * zoom
        // Hops: the head jumps to a new spot now and then, as on a stuttering feed.
        val hop = hash(frame / 3, 31)
        val hx = if (g > 0.2f || hop > 0.86f) (hash(frame, 32) - 0.5f) * 3f else 0f
        val hy = if (g > 0.2f || hop > 0.86f) (hash(frame, 33) - 0.5f) * 2f else 0f
        val bob = -open * 1.2f
        val cx = w / 2 + hx * cell
        val cy = h * 0.47f + (hy + bob) * cell
        // Snap to whole pixels so the LED grid never shimmers.
        val x0 = (cx - SkullMask.COLS * cell / 2).toInt().toFloat()
        val y0 = (cy - (SkullMask.ROWS + JAW_DROP * open) * cell / 2).toInt().toFloat()
        val drop = (JAW_DROP * open).toInt() * cell

        val alpha = (255 * fade).toInt()
        // Chromatic fringe: magenta behind the left edge, green behind the right.
        val fringe = cell * (0.6f + 2.4f * g)
        if (g > 0.08f || local < SLAM) {
            drawMask(c, x0 - fringe, y0, cell, drop, magenta, (190 * fade).toInt())
            drawMask(c, x0 + fringe, y0, cell, drop, green, (150 * fade).toInt())
        }
        drawMask(c, x0, y0, cell, drop, white, alpha)

        if (g > 0.22f) drawSlabs(c, w, x0, y0, cell, drop, frame, g, fade)
        if (g > 0.15f) drawBlocks(c, x0, y0, cell, frame, g, fade)

        // LED grille over everything drawn so far: square cells with RGB stripes and dark gaps.
        grilleMatrix.setScale(cell / GRILLE, cell / GRILLE)
        grilleMatrix.postTranslate(x0, y0)
        grilleShader.setLocalMatrix(grilleMatrix)
        grillePaint.isFilterBitmap = cell < 9f
        c.drawRect(0f, 0f, w, h, grillePaint)

        if (t >= tl.collapseStart && fade < 1f) drawStatic(c, w, h, t, (1f - fade) * 0.9f)
    }

    private fun drawMask(c: Canvas, x0: Float, y0: Float, cell: Float, drop: Float, color: Int, alpha: Int) {
        if (alpha <= 0) return
        val p = if (color == white) pixels else tinted.also { it.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN) }
        p.alpha = alpha
        dst.set(x0, y0, x0 + SkullMask.COLS * cell, y0 + SkullMask.ROWS * cell)
        c.drawBitmap(head, null, dst, p)
        dst.offset(0f, drop)
        c.drawBitmap(jaw, null, dst, p)
    }

    /**
     * Torn slabs: a band of rows repeats to the right in magenta and blue, stepping out
     * like a framebuffer whose stride went wrong.
     */
    private fun drawSlabs(c: Canvas, w: Float, x0: Float, y0: Float, cell: Float, drop: Float, frame: Int, g: Float, fade: Float) {
        val count = if (g > 0.6f) 2 else 1
        for (k in 0 until count) {
            val r0 = (hash(k, frame / 2 + 40) * (SkullMask.ROWS - 12)).toInt()
            val rows = 6 + (hash(k, frame / 2 + 41) * 16).toInt()
            val top = y0 + r0 * cell
            c.save()
            c.clipRect(0f, top, w, top + rows * cell)
            val steps = 2 + (g * 3).toInt()
            for (s in steps downTo 1) {
                val color = if (s % 2 == 0) blue else magenta
                drawMask(c, x0 + s * cell * (1 + (hash(k, frame + s) * 2).toInt()), y0, cell, drop, color, (210 * fade).toInt())
            }
            drawMask(c, x0 + cell, y0, cell, drop, white, (255 * fade).toInt())
            c.restore()
        }
    }

    /** Stuck pixels: small cell-aligned blocks of pure colour, mostly round the eyes. */
    private fun drawBlocks(c: Canvas, x0: Float, y0: Float, cell: Float, frame: Int, g: Float, fade: Float) {
        val n = (2 + g * 6).toInt()
        for (i in 0 until n) {
            val nearEye = hash(i, frame + 50) < 0.6f
            val col = if (nearEye) {
                (if (i % 2 == 0) SkullMask.EYE_COL_L else SkullMask.EYE_COL_R) + (hash(i, frame + 51) - 0.5f) * 10f
            } else {
                hash(i, frame + 52) * SkullMask.COLS
            }
            val row = if (nearEye) SkullMask.EYE_ROW + (hash(i, frame + 53) - 0.5f) * 8f else hash(i, frame + 54) * SkullMask.ROWS
            val bw = 1 + (hash(i, frame + 55) * 5).toInt()
            val bh = 1 + (hash(i, frame + 56) * 6).toInt()
            fill.color = when (i % 3) { 0 -> green; 1 -> yellow; else -> blue }
            fill.alpha = (fade * (170 + 85 * hash(i, frame + 57))).toInt()
            val left = x0 + col.toInt() * cell
            val top = y0 + row.toInt() * cell
            c.drawRect(left, top, left + bw * cell, top + bh * cell, fill)
        }
    }

    // ───────────────────────── wordmark ─────────────────────────

    private fun drawWordmark(c: Canvas, w: Float, h: Float, local: Long) {
        val word = "FETCH"
        text.textSize = (min(w, h) * 0.075f).coerceIn(20f * density, 44f * density)
        text.letterSpacing = 0.6f
        val frame = (local / 40).toInt()
        val chars = CharArray(word.length) { i ->
            val lock = 90L + i * 75L
            if (local >= lock) word[i] else SCRAMBLE[(hash(i, frame) * SCRAMBLE.length).toInt().coerceAtMost(SCRAMBLE.length - 1)]
        }
        val s = String(chars)
        // letterSpacing adds trailing space after the last glyph; trim it out of the centring.
        val tw = text.measureText(s) - text.textSize * 0.6f
        val x = (w - tw) / 2
        val y = h / 2 + text.textSize * 0.35f
        val split = max(0f, 1f - local / 320f) * 3f * density
        if (split > 0f) {
            text.color = magenta; text.alpha = 170; c.drawText(s, x - split, y, text)
            text.color = green; text.alpha = 140; c.drawText(s, x + split, y, text)
        }
        text.color = white
        text.alpha = 255
        c.drawText(s, x, y, text)
        text.letterSpacing = 0f

        val subAlpha = ((local - 380) / 260f).coerceIn(0f, 1f)
        if (subAlpha > 0f) {
            text.textSize = (text.textSize * 0.36f).coerceAtLeast(10f * density)
            text.letterSpacing = 0.14f
            text.color = 0xFF8A8A8A.toInt()
            text.alpha = (255 * subAlpha).toInt()
            val sub = "end-to-end  /  no servers"
            c.drawText(sub, (w - text.measureText(sub)) / 2, y + text.textSize * 2.6f, text)
            text.letterSpacing = 0f
        }
    }

    // ───────────────────────── assets ─────────────────────────

    private fun maskBitmap(part: Int): Bitmap {
        val px = IntArray(SkullMask.COLS * SkullMask.ROWS) { i ->
            if (SkullMask.cells[i / SkullMask.COLS][i % SkullMask.COLS] == part) -1 else 0
        }
        return Bitmap.createBitmap(px, SkullMask.COLS, SkullMask.ROWS, Bitmap.Config.ARGB_8888)
    }

    /** One LED cell: three vertical subpixel stripes with dark separators and a dark bottom gap. */
    private fun grille(): Bitmap {
        val stripes = intArrayOf(0xFFFF9CD8.toInt(), 0xFFA8FFB4.toInt(), 0xFF9CB4FF.toInt())
        val px = IntArray(GRILLE * GRILLE) { i ->
            val x = i % GRILLE
            val y = i / GRILLE
            val stripe = stripes[(x * 3 / GRILLE).coerceAtMost(2)]
            when {
                y >= GRILLE - 2 -> 0xFF161616.toInt()
                x % (GRILLE / 3) == 0 -> 0xFF3A3A3A.toInt()
                else -> stripe
            }
        }
        return Bitmap.createBitmap(px, GRILLE, GRILLE, Bitmap.Config.ARGB_8888)
    }

    companion object {
        private const val SLAM = 300L
        private const val JAW_DROP = 4.5f
        private const val GRILLE = 12
        private const val LOG_COLS = 46
        private const val SCRAMBLE = "!<>-_\\/[]{}=+*^?#%01"
        val BOOT_LOG = listOf(
            "[    0.000000] fetch: init identity vault",
            "[    0.000412] keystore: hw-backed, strongbox ok",
            "[    0.001930] crypto: x25519 ed25519 ok",
            "[    0.002207] crypto: xchacha20-poly1305 ok",
            "[    0.004211] argon2id: 64 MiB, t=3",
            "[  OK  ] Started Keystore unlock.",
            "[  OK  ] Mounted /data/fetch (sqlcipher).",
            "[  OK  ] Reached target Local Identity.",
            "         Starting relay pool...",
            "[    0.120544] relay: wss://relay.damus.io",
            "[    0.121090] relay: wss://nos.lol",
            "[    0.121871] relay: wss://relay.primal.net",
            "[    0.122012] relay: wss://offchain.pub",
            "[    0.122640] relay: wss://nostr.mom",
            "[  OK  ] Started relay pool.",
            "         Restoring ratchet sessions...",
            "[  OK  ] Restored ratchet sessions.",
            "[  OK  ] Loaded group sender keys.",
            "[  OK  ] Listening on sealed inbox.",
            "[    0.301337] gap: resend queue empty",
            "[  OK  ] Started outbox republisher.",
            "[  OK  ] Started presence heartbeat.",
            "[  OK  ] Reached target Encrypted Transport.",
            "         Looking for central server...",
            "[FAILED] No central server. As intended.",
            "[    0.666000] trace: metadata minimised",
            "[    0.667420] trace: sender sealed, kind 1059",
            "[  OK  ] Started screenshot watch.",
            "[  OK  ] Armed panic PIN.",
            "[  OK  ] Reached target Fetch.",
            "         Waking it up...",
        )
    }
}
