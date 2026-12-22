package com.fetch.core.protocol

import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex

/**
 * Small games played by messages. Every phone replays the moves on its own and skips the ones that break
 * the rules, so nobody has to be trusted and nothing has to be stored but the messages.
 */
object Games {
    const val GOMOKU = "gomoku"
    const val FOUR = "four"
    const val RPS = "rps"
    const val HANGMAN = "hangman"
    val all = listOf(GOMOKU, FOUR, RPS, HANGMAN)

    fun name(kind: String) = when (kind) {
        GOMOKU -> "Five in a row"
        FOUR -> "Connect four"
        RPS -> "Rock paper scissors"
        HANGMAN -> "Hangman"
        else -> "Game"
    }

    /** One message of a game: who sent it, when, and what it says. */
    data class Step(val id: String, val player: String, val at: Long, val move: Fx.Move)

    sealed interface State {
        /** The next step's number. */
        val next: Int
        val over: Boolean
        /** Null for a draw or while the game runs. */
        val winner: String?
    }

    /** Boards: 0 is empty, 1 the player who started the game, 2 the other. */
    data class Board(
        val kind: String, val width: Int, val height: Int, val cells: List<Int>, val players: List<String>,
        override val next: Int, override val over: Boolean, override val winner: String?, val line: Set<Int> = emptySet(), val last: Int = -1,
    ) : State {
        /** The seat whose turn it is: 0 or 1. The guest opens, because the host already spoke. */
        val turn: Int get() = (next + 1) % 2
        fun canPlay(me: String) = !over && (players.getOrNull(turn) == me || (players.size == 1 && turn == 1 && me != players[0]))
    }

    data class Duel(
        val players: List<String>, val committed: Set<String>, val shown: Map<String, Char>,
        override val next: Int, override val over: Boolean, override val winner: String?,
    ) : State

    data class Word(
        val mask: String, val tried: Set<Char>, val wrong: Int, val word: String,
        override val next: Int, override val over: Boolean, override val winner: String?, val solved: Boolean,
    ) : State

    const val LIVES = 7

    /** [id] is the message that started the game, [host] who wrote it. */
    fun play(id: String, host: String, g: Fx.Game, steps: List<Step>): State {
        val mine = steps.filter { it.move.game == id }.sortedWith(compareBy({ it.move.n }, { it.at }, { it.id }))
        return when (g.game) {
            GOMOKU -> board(g.game, 11, 11, 5, host, mine)
            FOUR -> board(g.game, 7, 6, 4, host, mine)
            RPS -> duel(host, mine)
            else -> word(host, Veil.off(g.word, host), mine)
        }
    }

    private fun board(kind: String, w: Int, h: Int, need: Int, host: String, steps: List<Step>): Board {
        var b = Board(kind, w, h, List(w * h) { 0 }, listOf(host), 0, false, null)
        for (s in steps) {
            if (b.over) break
            if (s.move.n != b.next || !b.canPlay(s.player)) continue
            val at = s.move.move.toIntOrNull() ?: continue
            val cell = if (kind == FOUR) drop(b, at) else at.takeIf { it in b.cells.indices && b.cells[it] == 0 }
            cell ?: continue
            val players = if (b.players.size == 1 && s.player != host) b.players + s.player else b.players
            val cells = b.cells.toMutableList().also { it[cell] = b.turn + 1 }
            val line = line(cells, w, h, cell, need)
            b = b.copy(
                cells = cells, players = players, next = b.next + 1, over = line.isNotEmpty() || cells.none { it == 0 },
                winner = s.player.takeIf { line.isNotEmpty() }, line = line, last = cell,
            )
        }
        return b
    }

    /** Where a disc falls in [column], or null if it doesn't fit. */
    private fun drop(b: Board, column: Int): Int? =
        if (column !in 0 until b.width) null else (b.height - 1 downTo 0).map { it * b.width + column }.firstOrNull { b.cells[it] == 0 }

    private fun line(cells: List<Int>, w: Int, h: Int, from: Int, need: Int): Set<Int> {
        val who = cells[from]
        val x0 = from % w
        val y0 = from / w
        for ((dx, dy) in listOf(1 to 0, 0 to 1, 1 to 1, 1 to -1)) {
            val run = mutableSetOf(from)
            for (dir in intArrayOf(1, -1)) {
                var x = x0 + dx * dir
                var y = y0 + dy * dir
                while (x in 0 until w && y in 0 until h && cells[y * w + x] == who) { run += y * w + x; x += dx * dir; y += dy * dir }
            }
            if (run.size >= need) return run
        }
        return emptySet()
    }

    // Rock paper scissors: both lock in a hash first and only then show, so nobody can wait and see.

    fun commit(choice: Char): Pair<String, String> {
        val salt = Rand.bytes(8).toHex()
        return "c" + hash(choice, salt) to "r$choice$salt"
    }

    private fun hash(choice: Char, salt: String) = sha256("fetch-rps|$choice|$salt".toByteArray()).toHex()

    private fun duel(host: String, steps: List<Step>): Duel {
        val locks = linkedMapOf<String, String>()
        val shown = linkedMapOf<String, Char>()
        val ordered = steps.sortedWith(compareBy({ it.at }, { it.id }))
        ordered.filter { it.move.move.startsWith("c") }.forEach { s ->
            val seats = locks.keys.count { it != host }
            if (s.player !in locks && (s.player == host || seats == 0)) locks[s.player] = s.move.move.drop(1)
        }
        ordered.filter { it.move.move.startsWith("r") && it.move.move.length > 2 }.forEach { s ->
            val choice = s.move.move[1]
            if (choice in "rps" && locks[s.player] == hash(choice, s.move.move.drop(2))) shown.putIfAbsent(s.player, choice)
        }
        val players = listOf(host) + locks.keys.filter { it != host }
        val over = shown.size == 2
        val winner = if (!over) null else {
            val (a, b) = players.map { shown.getValue(it) }
            when { a == b -> null; "$a$b" in setOf("rs", "sp", "pr") -> players[0]; else -> players[1] }
        }
        return Duel(players, locks.keys.toSet(), shown, steps.size, over, winner)
    }

    // Hangman: whoever starts it thinks of the word, everybody else guesses together.

    private fun word(host: String, word: String, steps: List<Step>): Word {
        val w = word.uppercase()
        val tried = linkedSetOf<Char>()
        var wrong = 0
        var last: String? = null
        fun solved() = w.isNotEmpty() && w.filter { it.isLetterOrDigit() }.all { it in tried }
        for (s in steps.sortedWith(compareBy({ it.at }, { it.id }))) {
            if (wrong >= LIVES || solved()) break
            val c = s.move.move.uppercase().singleOrNull()?.takeIf { it.isLetterOrDigit() } ?: continue
            if (s.player == host || !tried.add(c)) continue
            if (c !in w) wrong++ else last = s.player
        }
        val solved = solved()
        return Word(
            w.map { if (!it.isLetterOrDigit() || it in tried) it else '_' }.joinToString(""), tried, wrong, w,
            steps.size, solved || wrong >= LIVES, when { solved -> last; wrong >= LIVES -> host; else -> null }, solved,
        )
    }

    /** A word everybody can type on A to Z: accents go, other alphabets don't work. */
    fun cleanWord(text: String): String? =
        java.text.Normalizer.normalize(text.trim().uppercase(), java.text.Normalizer.Form.NFD).filterNot { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
            .replace(Regex("\\s+"), " ").takeIf { w -> w.length in 3..24 && w.count { it in 'A'..'Z' || it in '0'..'9' } >= 3 && w.none { it.isLetterOrDigit() && it !in 'A'..'Z' && it !in '0'..'9' } }
}
