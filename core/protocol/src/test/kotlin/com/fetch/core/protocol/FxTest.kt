package com.fetch.core.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FxTest {
    private val now = 1_800_000_000_000L

    private fun roundTrip(b: Body): Body = WireJson.decodeFromString(Body.serializer(), WireJson.encodeToString(Body.serializer(), b))

    @Test fun everyKind_survivesTheWire() {
        val text = listOf(
            Fx.Event("Party", now, "Here", "Bring snacks"), Fx.Game(Games.HANGMAN, "ab"), Fx.Move("g", 3, "7"), Fx.Theme("fetch-theme:x"),
        )
        text.forEach { assertEquals(it, roundTrip(Body.Text("x", fxw = it.wire())).fx) }
        listOf(Fx.Clip("airhorn"), Fx.Round).forEach { assertEquals(it, roundTrip(Body.Media("a/b", 1, fxw = it.wire())).fx) }
        val link = roundTrip(Body.Text("https://a.com", fxw = Fx.Link("https://a.com", "A", "about", byteArrayOf(1)).wire())).fx as Fx.Link
        assertEquals("https://a.com A about 1", "${link.url} ${link.title} ${link.about} ${link.picture!!.size}")
        assertEquals("a link is still only text for versions that don't know previews", "see https://a.com", Fx.fallback(link, "see https://a.com"))
        assertFalse(link.secret)
        val sticker = roundTrip(Body.Media("image/webp", 1, fxw = Fx.Sticker("rip", 200, byteArrayOf(1, 2)).wire())).fx as Fx.Sticker
        assertEquals("rip", sticker.name)
        assertEquals(200, sticker.size)
        assertEquals(2, sticker.sheet!!.size)
    }

    /** How 1.0.0 declared a text message. */
    @Serializable
    private data class OldText(val text: String, @SerialName("rp") val replyTo: String? = null)

    @Test fun version100_readsTheFallback_andNeverTheSecret() {
        val old = Json { ignoreUnknownKeys = true }
        val fx = Sealing.seal("the surprise", "melon")
        val wire = WireJson.encodeToString(Body.serializer(), Body.Text(Fx.fallback(fx), "r1", fxw = fx.wire()))
        val read = old.decodeFromString(OldText.serializer(), wire)
        assertEquals(Fx.fallback(fx), read.text)
        assertEquals("r1", read.replyTo)
        assertTrue(fx.secret)
        assertFalse(wire.contains("surprise"))
    }

    @Test fun unknownOrBrokenKinds_areJustText() {
        assertNull(roundTrip(Body.Text("hi", fxw = FxW("hologram", "{}"))).fx)
        assertNull(roundTrip(Body.Text("hi", fxw = FxW(Fx.EVENT, "not json"))).fx)
        // A sticker needs a picture and an event needs none: neither works on the other's kind of message.
        assertNull(Body.Text("hi", fxw = Fx.Sticker("x", 100).wire()).fx)
        assertNull(Body.Media("image/png", 1, fxw = Fx.Event("Party", now).wire()).fx)
        assertNull(Body.Delete("x").fx)
    }

    @Test fun sealed_opensWithThePasswordOnly() {
        val s = Sealing.seal("meet at nine", "swordfish", "a fish")
        assertEquals("meet at nine", Sealing.open(s, "swordfish"))
        assertEquals("meet at nine", Sealing.open(s, " swordfish "))
        assertNull(Sealing.open(s, "Swordfish"))
        assertNull(Sealing.open(s, ""))
        val again = Sealing.seal("meet at nine", "swordfish")
        assertFalse(s.data.contentEquals(again.data))
        assertFalse(WireJson.encodeToString(Fx.Sealed.serializer(), s).contains("nine"))
    }

    /** Friends with 1.3.2 and older chats still have them. */
    @Test fun kindsThatAreNoMore_areTheirWords() {
        fun text(kind: String, data: String = "") = roundTrip(Body.Text("in short", fxw = FxW(kind, data))) as Body.Text
        assertEquals("tick", text("bomb", """{"text":"tick","at":$now}""").plain().text)
        assertEquals(now, Retired.of(FxW("bomb", """{"text":"tick","at":$now}"""))!!.until)
        assertEquals("later", text("capsule", """{"text":"later","at":$now}""").plain().text)
        assertEquals("gone", text("burn", """{"text":"gone","seconds":10}""").plain().text)
        assertTrue(Retired.of(FxW("burn", """{"text":"gone"}"""))!!.seconds > 0)
        listOf("ink", "quake", "nuke", "sweep").forEach { assertEquals("in short", text(it).plain().text) }
        assertEquals("in short", text("bomb", "not json").plain().text)
        (Retired.kinds + "bomb").forEach { assertNull(it, text(it, "{}").fx); assertNull(text(it, "{}").plain().fxw) }
        assertNull(Retired.of(FxW(Fx.LINK, "{}")))
        assertNull(Retired.of(null))
    }

    @Test fun versions_compareByNumber() {
        assertTrue(Versions.newer("v1.1.0", "1.0.0"))
        assertTrue(Versions.newer("1.10.0", "1.9.9"))
        assertTrue(Versions.newer("2", "1.9"))
        assertFalse(Versions.newer("1.1.0", "1.1.0"))
        assertFalse(Versions.newer("1.1", "1.1.0"))
        assertFalse(Versions.newer("1.0.9", "1.1.0"))
        assertFalse(Versions.newer("latest", "1.0.0"))
        assertFalse(Versions.newer("", "1.0.0"))
    }

    // ── games ──

    private var t = 0L
    private fun step(who: String, n: Int, move: String) = Games.Step("m${t}", who, now + t++, Fx.Move("g", n, move))
    private fun board(kind: String, vararg s: Games.Step) = Games.play("g", "ada", Fx.Game(kind), s.toList()) as Games.Board

    @Test fun gomoku_takesTurns_andFiveWin() {
        val moves = mutableListOf<Games.Step>()
        for (i in 0 until 4) { moves += step("bob", i * 2, "$i"); moves += step("ada", i * 2 + 1, "${11 + i}") }
        // Out of turn, on a taken cell, from a third person: all ignored.
        moves += step("ada", 8, "50"); moves += step("bob", 8, "0"); moves += step("eve", 8, "60")
        val before = board(Games.GOMOKU, *moves.toTypedArray())
        assertFalse(before.over)
        assertTrue(before.canPlay("bob"))
        assertFalse(before.canPlay("ada"))
        val b = board(Games.GOMOKU, *(moves + step("bob", 8, "4")).toTypedArray())
        assertTrue(b.over)
        assertEquals("bob", b.winner)
        assertEquals(setOf(0, 1, 2, 3, 4), b.line)
    }

    @Test fun gomoku_isTheSame_whateverOrderMessagesArriveIn() {
        val moves = listOf(step("bob", 0, "5"), step("ada", 1, "6"), step("bob", 2, "7"))
        assertEquals(board(Games.GOMOKU, *moves.toTypedArray()), board(Games.GOMOKU, *moves.reversed().toTypedArray()))
    }

    @Test fun connectFour_discsFall_andDiagonalsCount() {
        // Columns so that bob gets a rising diagonal from the bottom left.
        val order = listOf(0, 1, 1, 2, 2, 3, 2, 3, 3, 6, 3)
        val b = board(Games.FOUR, *order.mapIndexed { i, c -> step(if (i % 2 == 0) "bob" else "ada", i, "$c") }.toTypedArray())
        assertEquals(1, b.cells.withIndex().count { it.index == 35 && it.value == 2 })
        assertEquals("bob", b.winner)
        assertEquals(4, b.line.size)
    }

    @Test fun fullColumn_isRefused() {
        val seven = (0 until 7).map { step(if (it % 2 == 0) "bob" else "ada", it, "0") }
        assertEquals(6, board(Games.FOUR, *seven.toTypedArray()).next)
    }

    @Test fun rps_needsBothLocks_andRefusesAChangedMind() {
        val (ca, ra) = Games.commit('r')
        val (cb, rb) = Games.commit('s')
        val locks = listOf(step("ada", 0, ca), step("bob", 0, cb))
        fun duel(s: List<Games.Step>) = Games.play("g", "ada", Fx.Game(Games.RPS), s) as Games.Duel
        assertFalse(duel(locks).over)
        assertEquals("ada", duel(locks + step("ada", 1, ra) + step("bob", 1, rb)).winner)
        val (_, cheat) = Games.commit('p')
        assertFalse(duel(locks + step("ada", 1, ra) + step("bob", 1, cheat)).over)
        assertNotEquals(ca, Games.commit('r').first)
    }

    @Test fun hangman_isGuessedTogether_andHostCantHelp() {
        val g = Fx.Game(Games.HANGMAN, Veil.on("NIGHT OWL", "ada"))
        assertFalse(g.word.contains("NIGHT"))
        fun word(vararg s: Games.Step) = Games.play("g", "ada", g, s.toList()) as Games.Word
        assertEquals("_____ ___", word(step("ada", 0, "N")).mask)
        val part = word(step("bob", 0, "n"), step("eve", 0, "x"), step("bob", 0, "n"))
        assertEquals("N____ ___", part.mask)
        assertEquals(1, part.wrong)
        val won = word(*"nightowl".mapIndexed { i, c -> step(if (i % 2 == 0) "bob" else "eve", i, "$c") }.toTypedArray())
        assertTrue(won.solved)
        assertEquals("eve", won.winner)
        val lost = word(*"qzxjkvbm".mapIndexed { i, c -> step("bob", i, "$c") }.toTypedArray())
        assertTrue(lost.over)
        assertFalse(lost.solved)
        assertEquals("ada", lost.winner)
    }

    // ── levels ──

    @Test fun levels_growSlower_andNeverSkip() {
        assertEquals(0, Levels.of(0))
        assertEquals(0, Levels.of(99))
        assertEquals(1, Levels.of(100))
        assertEquals(2, Levels.of(300))
        assertEquals(Levels.MAX, Levels.of(Long.MAX_VALUE))
        for (l in 1..Levels.MAX) assertEquals(l, Levels.of(Levels.needed(l)))
        assertEquals(0.5f, Levels.progress(200), 0.001f)
    }
}
