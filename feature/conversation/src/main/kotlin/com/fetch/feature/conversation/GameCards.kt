package com.fetch.feature.conversation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.GameTable
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.ListRow
import com.fetch.core.model.Message
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.Games
import kotlin.math.min

private val WIDE = 272.dp

@Composable
internal fun GameBody(m: Message, fx: Fx.Game, fg: Color, sub: Color, modifier: Modifier) {
    val chat = LocalChat.current
    val table = chat?.table?.collectAsStateWithLifecycle()?.value ?: GameTable("", emptyList(), emptyMap())
    val state = remember(table.steps, m.id) { Games.play(m.id, m.senderId, fx, table.steps) }
    fun name(id: String?) = when (id) { null -> "somebody"; table.me -> "you"; m.senderId -> m.senderName; else -> table.names[id] ?: "the other player" }
    fun turn(id: String?) = if (id == table.me) "Your turn" else "${name(id)}'s turn"
    fun won(id: String?) = if (id == table.me) "You won" else "${name(id).replaceFirstChar { it.uppercase() }} won"
    val play: (String) -> Unit = { chat?.play(m.id, state.next, it) }
    Column(modifier.width(WIDE)) {
        val line = when (state) {
            is Games.Board -> when {
                state.over -> if (state.winner == null) "A draw" else won(state.winner)
                state.players.size == 1 && state.turn == 1 -> if (m.mine) "Waiting for somebody to start" else "Your move starts the game"
                else -> turn(state.players[state.turn])
            }
            is Games.Duel -> if (state.over) (if (state.winner == null) "A draw" else won(state.winner)) else "First pick, then both are shown"
            is Games.Word -> when {
                state.solved -> if (state.winner == table.me) "You got it" else "${name(state.winner).replaceFirstChar { it.uppercase() }} got it"
                state.over -> "Nobody got it"
                m.mine -> "They are guessing your word"
                else -> "Guess the word together"
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(Games.name(fx.game), style = Fetch.type.bodyStrong, color = fg, modifier = Modifier.weight(1f))
        }
        Text(line, style = Fetch.type.meta, color = if (state is Games.Board && state.canPlay(table.me)) fg else sub)
        Spacer(Modifier.height(9.dp))
        when (state) {
            is Games.Board -> BoardView(state, table.me, fg, sub, play)
            is Games.Duel -> DuelView(m, state, table.me, ::name, fg, sub)
            is Games.Word -> WordView(state, m.mine, fg, sub, play)
        }
        if (state is Games.Board && state.players.size == 2) {
            Spacer(Modifier.height(7.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                state.players.forEachIndexed { i, p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Canvas(Modifier.size(9.dp)) { stone(i + 1, center, size.minDimension / 2, fg) }
                        Spacer(Modifier.width(5.dp))
                        Text(name(p), style = Fetch.type.meta, color = sub, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** The host plays full discs, the guest rings: they read on every bubble colour. */
private fun DrawScope.stone(who: Int, at: Offset, r: Float, ink: Color) {
    if (who == 1) drawCircle(ink, r, at) else drawCircle(ink, r * 0.84f, at, style = Stroke(r * 0.32f))
}

@Composable
private fun BoardView(b: Games.Board, me: String, fg: Color, sub: Color, onPlay: (String) -> Unit) {
    val four = b.kind == Games.FOUR
    val mine = b.canPlay(me)
    var aim by remember(b.next) { mutableIntStateOf(-1) }
    var sent by remember(b.next) { mutableStateOf(false) }
    val may by rememberUpdatedState(mine && !sent)
    // The newest disc falls into place; the first look at an old game stays still.
    val fall = remember { Animatable(1f) }
    val first = remember { mutableStateOf(true) }
    LaunchedEffect(b.next) {
        if (first.value) { first.value = false; return@LaunchedEffect }
        fall.snapTo(0f); fall.animateTo(1f, tween(if (four) 380 else 160, easing = FastOutLinearInEasing))
    }
    Canvas(
        Modifier.width(WIDE).height(WIDE * b.height / b.width).semantics { contentDescription = if (four) "Board, 7 columns" else "Board, 11 by 11" }
            .pointerInput(b) {
                detectTapGestures { p ->
                    if (!may) return@detectTapGestures
                    val cell = size.width / b.width.toFloat()
                    val x = (p.x / cell).toInt().coerceIn(0, b.width - 1); val y = (p.y / cell).toInt().coerceIn(0, b.height - 1)
                    val spot = if (four) x else y * b.width + x
                    if (if (four) b.cells[x] != 0 else b.cells[spot] != 0) return@detectTapGestures
                    // Points are small, so the first tap only aims.
                    if (four || aim == spot) { sent = true; onPlay("$spot") } else aim = spot
                }
            },
    ) {
        val cell = size.width / b.width
        fun at(i: Int) = Offset((i % b.width + 0.5f) * cell, (i / b.width + 0.5f) * cell)
        if (four) {
            for (i in b.cells.indices) if (b.cells[i] == 0) drawCircle(fg.copy(alpha = 0.09f), cell * 0.41f, at(i))
        } else {
            val line = fg.copy(alpha = 0.16f)
            for (i in 0 until b.width) {
                val k = (i + 0.5f) * cell
                drawLine(line, Offset(k, cell / 2), Offset(k, size.height - cell / 2), 1f)
                drawLine(line, Offset(cell / 2, k), Offset(size.width - cell / 2, k), 1f)
            }
        }
        b.cells.forEachIndexed { i, who ->
            if (who == 0) return@forEachIndexed
            val dim = if (b.line.isNotEmpty() && i !in b.line) 0.32f else 1f
            val t = if (i == b.last) fall.value else 1f
            val to = at(i)
            val c = if (four && t < 1) Offset(to.x, -cell / 2 + (to.y + cell / 2) * t) else to
            val r = cell * 0.41f * if (four) 1f else 0.6f + 0.4f * t
            if (!four) drawCircle(Color.Transparent, r, c)
            stone(who, c, r, fg.copy(alpha = dim))
            if (i == b.last && b.line.isEmpty()) drawCircle(if (who == 1) (if (fg.red + fg.green + fg.blue > 1.5f) Color.Black else Color.White) else fg, r * 0.2f, c)
        }
        if (aim >= 0) drawCircle(fg.copy(alpha = 0.6f), cell * 0.42f, at(aim), style = Stroke(1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(7f, 6f))))
    }
    // The line stays even when empty, so the board doesn't jump with every turn.
    if (!four && !b.over) Text(if (!mine) " " else if (aim < 0) "${Device.TAP} a point" else "${Device.TAP} it again to place it", style = Fetch.type.meta, color = sub, modifier = Modifier.padding(top = 6.dp))
}

private val PICKS = listOf('r' to "✊", 'p' to "✋", 's' to "✌️")
private fun glyph(c: Char?) = PICKS.firstOrNull { it.first == c }?.second ?: "?"

@Composable
private fun DuelView(m: Message, d: Games.Duel, me: String, name: (String?) -> String, fg: Color, sub: Color) {
    val chat = LocalChat.current
    var busy by remember(d.next) { mutableStateOf(false) }
    // Both have picked, so ours may be seen now.
    LaunchedEffect(d.committed.size, d.shown.size) { if (d.committed.size == 2 && me in d.committed && me !in d.shown) chat?.showPick(m.id, d.next) }
    val seat = me in d.committed || d.committed.size < 2 && (m.mine || d.committed.none { it != m.senderId })
    if (me !in d.committed && seat && !d.over) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PICKS.forEach { (c, g) ->
                Box(
                    Modifier.weight(1f).height(62.dp).clip(RoundedCornerShape(14.dp)).background(fg.copy(alpha = 0.08f)).clickable(enabled = !busy && chat != null) { busy = true; chat?.pick(m.id, d.next, c) }
                        .semantics { contentDescription = when (c) { 'r' -> "Rock"; 'p' -> "Paper"; else -> "Scissors" } },
                    contentAlignment = Alignment.Center,
                ) { Text(g, fontSize = 27.sp) }
            }
        }
        return
    }
    val seats = d.players.take(2).let { if (it.size == 1) it + "" else it }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        seats.forEach { p ->
            val won = d.over && d.winner == p
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(fg.copy(alpha = if (won) 0.16f else 0.06f)).then(if (won) Modifier.border(1.dp, fg.copy(alpha = 0.7f), RoundedCornerShape(14.dp)) else Modifier).padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val shown = d.shown[p] ?: if (p == me) chat?.picked(m.id) else null
                Text(glyph(shown), fontSize = 30.sp, color = if (shown == null) sub else fg)
                Text(if (p.isEmpty()) "somebody" else name(p), style = Fetch.type.meta, color = sub, maxLines = 1)
                Text(when { p in d.shown -> " "; p in d.committed -> "picked"; else -> "thinking" }, style = Fetch.type.meta, color = sub)
            }
        }
    }
}

@Composable
private fun WordView(w: Games.Word, host: Boolean, fg: Color, sub: Color, onPlay: (String) -> Unit) {
    var busy by remember(w.next) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Gallows(w.wrong, fg, Modifier.size(74.dp, 82.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val shown = if (w.over || host) w.word else w.mask
            // Whole words stay on one line, unless one is longer than the bubble.
            Text(
                shown.split(' ').joinToString("   ") { it.toList().joinToString("\u00A0") },
                style = Fetch.type.title.copy(fontFamily = FontFamily.Monospace, lineHeight = 26.sp), color = fg,
            )
            if (host && !w.over) Text(w.mask.toList().joinToString(" "), style = Fetch.type.meta, color = sub)
            Text("${Games.LIVES - w.wrong} of ${Games.LIVES} lives left", style = Fetch.type.meta, color = sub, modifier = Modifier.padding(top = 5.dp))
        }
    }
    if (w.over || host) {
        if (w.tried.isNotEmpty()) Text("Tried: ${w.tried.joinToString(" ")}", style = Fetch.type.meta, color = sub, modifier = Modifier.padding(top = 6.dp))
        return
    }
    Spacer(Modifier.height(10.dp))
    val keys = ('A'..'Z') + if (w.word.any { it.isDigit() }) ('0'..'9').toList() else emptyList()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        keys.chunked(7).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { k ->
                    val used = k in w.tried
                    Box(
                        Modifier.weight(1f).height(33.dp).clip(RoundedCornerShape(8.dp)).background(if (used) Color.Transparent else fg.copy(alpha = 0.1f)).clickable(enabled = !used && !busy) { busy = true; onPlay("$k") },
                        contentAlignment = Alignment.Center,
                    ) { Text("$k", style = Fetch.type.small, color = if (used) (if (k in w.word) fg else sub.copy(alpha = 0.45f)) else fg, textAlign = TextAlign.Center) }
                }
                repeat(7 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** One stroke for every wrong letter. */
@Composable
private fun Gallows(wrong: Int, ink: Color, modifier: Modifier) = Canvas(modifier) {
    val w = size.width; val h = size.height
    val faint = ink.copy(alpha = 0.22f)
    fun line(x: Float, y: Float, x2: Float, y2: Float, c: Color) = drawLine(c, Offset(x * w, y * h), Offset(x2 * w, y2 * h), 2.dp.toPx(), StrokeCap.Round)
    line(0.05f, 0.97f, 0.55f, 0.97f, faint); line(0.2f, 0.97f, 0.2f, 0.03f, faint); line(0.2f, 0.03f, 0.7f, 0.03f, faint)
    if (wrong > 0) line(0.7f, 0.03f, 0.7f, 0.17f, ink)
    if (wrong > 1) drawCircle(ink, min(w, h) * 0.12f, Offset(0.7f * w, 0.28f * h), style = Stroke(2.dp.toPx()))
    if (wrong > 2) line(0.7f, 0.39f, 0.7f, 0.66f, ink)
    if (wrong > 3) line(0.7f, 0.46f, 0.52f, 0.56f, ink)
    if (wrong > 4) line(0.7f, 0.46f, 0.88f, 0.56f, ink)
    if (wrong > 5) line(0.7f, 0.66f, 0.55f, 0.84f, ink)
    if (wrong > 6) line(0.7f, 0.66f, 0.85f, 0.84f, ink)
}

@Composable
fun GameSheet(onStart: (kind: String, word: String?) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    var asking by remember { mutableStateOf(false) }
    var word by remember { mutableStateOf("") }
    FetchSheet(onDismiss) {
        if (!asking) {
            Text("Play", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            ListRow(Games.name(Games.GOMOKU), subtitle = "Two players, five stones in a line", icon = FetchIcons.Hash, onClick = { onStart(Games.GOMOKU, null) })
            ListRow(Games.name(Games.FOUR), subtitle = "Two players, drop four in a line", icon = FetchIcons.Game, onClick = { onStart(Games.FOUR, null) })
            ListRow(Games.name(Games.RPS), subtitle = "Nobody can wait and see", icon = FetchIcons.Smile, onClick = { onStart(Games.RPS, null) })
            ListRow(Games.name(Games.HANGMAN), subtitle = "You think of a word, the chat guesses", icon = FetchIcons.Edit, onClick = { asking = true })
        } else Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text("Your word", style = Fetch.type.title, color = c.text)
            Spacer(Modifier.height(12.dp))
            FetchTextField(word, { word = it.take(24) }, label = "Word or a few", placeholder = "midnight")
            Text(if (word.isNotBlank() && Games.cleanWord(word) == null) "3 to 24 characters, at least 3 letters from A to Z" else "Accents are left out. You only watch, the others guess.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(14.dp))
            FetchButton("Start", { Games.cleanWord(word)?.let { onStart(Games.HANGMAN, it) } }, Modifier.fillMaxWidth(), enabled = Games.cleanWord(word) != null)
        }
        Spacer(Modifier.height(12.dp))
    }
}
