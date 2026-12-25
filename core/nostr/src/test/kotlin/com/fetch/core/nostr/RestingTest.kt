package com.fetch.core.nostr

import com.fetch.core.crypto.Schnorr
import com.fetch.core.model.RelayState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/** A phone in a pocket keeps few connections and still misses nothing. */
class RestingTest {

    /** A relay that can be asked again and again, turned off and struck dumb. */
    private class Post(private var port: Int = 0) {
        private var server = MockWebServer()
        val sockets: MutableSet<WebSocket> = Collections.synchronizedSet(LinkedHashSet())
        val stored: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val sinces: MutableList<Long> = Collections.synchronizedList(mutableListOf())
        @Volatile var calls = 0
        @Volatile var refuses = false
        @Volatile var dumb = false

        init { up() }
        val url get() = "ws://127.0.0.1:$port/"

        private fun up() {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    calls++
                    return if (refuses) MockResponse().setResponseCode(503) else MockResponse().withWebSocketUpgrade(Line())
                }
            }
            server.start(port)
            port = server.port
        }

        fun cut() { refuses = true; synchronized(sockets) { sockets.toList() }.forEach { it.close(1001, "") } }
        fun close() = runCatching { server.shutdown() }

        private inner class Line : WebSocketListener() {
            private val subs = Collections.synchronizedSet(LinkedHashSet<String>())
            override fun onOpen(webSocket: WebSocket, response: Response) { sockets += webSocket; lines[webSocket] = subs }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { sockets -= webSocket; webSocket.close(1000, null) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { sockets -= webSocket }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (dumb) return
                val m = NostrJson.parseToJsonElement(text).jsonArray
                when (m[0].jsonPrimitive.content) {
                    "EVENT" -> {
                        val id = m[1].jsonObject.getValue("id").jsonPrimitive.content
                        webSocket.send("""["OK","$id",true,""]""")
                        put(m[1].toString())
                    }
                    "REQ" -> {
                        val sub = m[1].jsonPrimitive.content
                        if (m[2].jsonObject["ids"] == null) {
                            subs += sub
                            m[2].jsonObject["since"]?.let { sinces += it.jsonPrimitive.long }
                            synchronized(stored) { stored.toList() }.forEach { webSocket.send("""["EVENT","$sub",$it]""") }
                        }
                        webSocket.send("""["EOSE","$sub"]""")
                    }
                }
            }
        }

        private val lines = Collections.synchronizedMap(LinkedHashMap<WebSocket, MutableSet<String>>())
        fun put(event: String) { stored += event; synchronized(sockets) { sockets.toList() }.forEach { s -> lines[s]?.toList()?.forEach { s.send("""["EVENT","$it",$event]""") } } }
    }

    private val quick = PoolTiming(probe = 60_000, quietProbe = 60_000, answer = 400, visit = 300, visitMost = 1_500, linger = 500, round = 60_000, first = 100, most = 60_000)

    private class Bench(val posts: List<Post>, val pool: RelayPool, val got: MutableList<String>) {
        val up get() = pool.status.value.filter { it.state == RelayState.CONNECTED }.map { it.url }.toSet()
        fun of(url: String) = posts.first { it.url == url }
    }

    private suspend fun until(what: String, ms: Long = 5_000, ok: () -> Boolean) {
        assertTrue(what, withTimeoutOrNull(ms) { while (!ok()) delay(20); true } == true)
    }

    private fun bench(n: Int, timing: PoolTiming = quick, block: suspend Bench.() -> Unit) = runBlocking {
        val posts = List(n) { Post() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val pool = RelayPool(scope, timing = timing)
            val got = Collections.synchronizedList(mutableListOf<String>())
            scope.launch { pool.events.collect { got += it.event.id } }
            pool.start(posts.map { it.url })
            pool.subscribe("inbox", listOf(Filter(kinds = listOf(NostrEvent.KIND_WRAP), pTags = listOf("ab"), since = 1_000)))
            val b = Bench(posts, pool, got)
            until("everything connects") { b.up.size == n && posts.all { it.sinces.size == 1 } }
            b.block()
            pool.stop()
        } finally {
            scope.cancel()
            posts.forEach { it.close() }
        }
    }

    private fun event(n: Int) = NostrEvent.sign(Schnorr.generatePrivateKey(), System.currentTimeMillis() / 1000, NostrEvent.KIND_WRAP, listOf(listOf("p", "ab")), "event $n")
    private fun text(e: NostrEvent) = NostrJson.encodeToString(NostrEvent.serializer(), e)

    @Test
    fun whoSendsToThree_alwaysReachesSomebodyWhoRests() {
        for (all in 1..8) {
            val quiet = Pace.QUIET.keeps(all); val busy = Pace.BUSY.keeps(all)
            assertTrue("$all relays, $quiet kept", quiet + minOf(3, all) > all)
            assertTrue("$all relays, $busy kept", busy + minOf(3, all) > all)
            assertTrue("$all relays, $busy and $quiet kept", quiet + busy > all)
            assertEquals(all, Pace.ALL.keeps(all))
        }
        assertEquals(2, Pace.QUIET.keeps(4))
    }

    @Test
    fun inThePocket_twoOfFourStay_andAllComeBack() = bench(4) {
        pool.setPace(Pace.QUIET)
        until("two rest") { pool.status.value.count { it.state == RelayState.RESTING } == 2 && posts.sumOf { it.sockets.size } == 2 }
        assertEquals("the first ones of the list stay, for everybody the same", posts.take(2).map { it.url }.toSet(), up)
        pool.setPace(Pace.ALL)
        until("all are back") { up.size == 4 }
    }

    @Test
    fun aRound_bringsWhatTheKeptOnesNeverGot_andKeepsThatRelay() = bench(4) {
        pool.setPace(Pace.QUIET)
        until("two rest") { up.size == 2 }
        val e = event(1)
        posts[3].put(text(e))
        delay(200)
        assertFalse(e.id in got)
        pool.round()
        until("the event arrives") { e.id in got }
        until("only some stay") { up.size == 2 }
        assertTrue("the relay that knew more is kept", posts[3].url in up)
    }

    @Test
    fun comingBack_asksOnlyForWhatIsNew() = bench(4) {
        val now = System.currentTimeMillis() / 1000
        pool.setPace(Pace.QUIET)
        until("two rest") { up.size == 2 }
        pool.round()
        until("asked again") { posts[3].sinces.size == 2 }
        assertEquals("the first time everything", 1_000L, posts[3].sinces[0])
        assertTrue("then from a while before it rested: ${now - posts[3].sinces[1]} s", posts[3].sinces[1] in now - 3_700..now)
    }

    @Test
    fun afterATimeWithoutAnyRelay_everythingIsAskedForAgain() = bench(2, quick.copy(blind = 500)) {
        posts.forEach { it.cut() }
        until("nobody is there") { up.isEmpty() }
        delay(700)
        // Written long ago without a signal, and sent while we had none.
        posts.forEach { it.refuses = false }
        until("both are asked again") { posts.all { it.sinces.size == 2 } }
        assertEquals(listOf(1_000L, 1_000L), posts.map { it.sinces[1] })
    }

    @Test
    fun aSilentLineThatStillStands_isEnoughToAskOnlyForWhatIsNew() = bench(2, quick.copy(blind = 500)) {
        val now = System.currentTimeMillis() / 1000
        posts[1].cut()
        delay(700)
        posts[1].refuses = false
        until("it is asked again") { posts[1].sinces.size == 2 }
        assertTrue("${now - posts[1].sinces[1]} s", posts[1].sinces[1] in now - 3_700..now)
    }

    @Test
    fun aDeadLineThatOnlyLooksAlive_isNotTrusted() = bench(2, quick.copy(blind = 500)) {
        posts[0].dumb = true
        posts[1].cut()
        delay(700)
        posts[1].refuses = false
        until("it is asked again") { posts[1].sinces.size == 2 }
        assertEquals(1_000L, posts[1].sinces[1])
    }

    @Test
    fun aRound_waitsOnlyOnceForARelayThatNeverComes() = bench(3) {
        java.net.ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress()).use { hole ->
            pool.setRelays(posts.map { it.url } + "ws://127.0.0.1:${hole.localPort}/")
            pool.setPace(Pace.QUIET)
            until("one rests") { up.size == 2 }
            val began = System.currentTimeMillis()
            pool.round()
            val took = System.currentTimeMillis() - began
            assertTrue("$took ms", took < 1_000)
            assertEquals("the working one was visited", 2, posts[2].sinces.size)
        }
    }

    @Test
    fun theSameQuestion_isAskedOnceOnALine() = bench(2) {
        repeat(3) { pool.subscribe("inbox", listOf(Filter(kinds = listOf(NostrEvent.KIND_WRAP), pTags = listOf("ab"), since = 1_000))) }
        delay(300)
        assertEquals(listOf(1, 1), posts.map { it.sinces.size })
        // After it was taken back it is a new one.
        pool.unsubscribe("inbox")
        pool.subscribe("inbox", listOf(Filter(kinds = listOf(NostrEvent.KIND_WRAP), pTags = listOf("ab"), since = 1_000)))
        until("asked again") { posts.all { it.sinces.size == 2 } }
    }

    @Test
    fun somethingNewToListenFor_isAskedForFromItsBeginning() = bench(4) {
        pool.setPace(Pace.QUIET)
        until("two rest") { up.size == 2 }
        pool.subscribe("inbox", listOf(Filter(kinds = listOf(NostrEvent.KIND_WRAP), pTags = listOf("ab", "cd"), since = 900)))
        pool.round()
        until("asked again") { posts[3].sinces.size == 2 }
        assertEquals(900L, posts[3].sinces[1])
    }

    @Test
    fun aMessageFromThePocket_reachesAll_aReceiptWaitsForTheNextRound() = bench(4) {
        pool.setPace(Pace.QUIET)
        until("two rest") { up.size == 2 }
        val receipt = event(1)
        assertTrue(pool.publish(receipt, wide = false).ok)
        delay(300)
        assertEquals("nobody is woken for a receipt", 2, posts.count { it.stored.isNotEmpty() })
        val message = event(2)
        assertTrue(pool.publish(message).ok)
        until("the message is everywhere") { posts.all { p -> p.stored.any { message.id in it } } }
        until("and the receipt came along") { posts.all { p -> p.stored.any { receipt.id in it } } }
        until("then two rest again") { up.size == 2 }
        posts.forEach { p -> assertEquals("nothing is sent twice", p.stored.size, p.stored.distinct().size) }
    }

    @Test
    fun whenAKeptRelayGoes_anotherTakesOver() = bench(4) {
        pool.setPace(Pace.QUIET)
        until("two rest") { up.size == 2 }
        posts[0].cut()
        until("two others are there") { up.size == 2 && posts[0].url !in up }
        val e = event(1)
        posts[2].put(text(e)); posts[1].put(text(e))
        until("and they deliver") { e.id in got }
    }

    @Test
    fun aRelayThatNeverAnswers_isLeftAloneMoreAndMore() = bench(3, quick.copy(first = 20, most = 60_000)) {
        posts[2].cut()
        delay(1_500)
        val asked = posts[2].calls
        assertTrue("asked $asked times in 1.5 s", asked in 3..9)
        pool.setPace(Pace.QUIET)
        delay(600)
        val before = posts[2].calls
        delay(2_000)
        assertEquals("not at all in the pocket", before, posts[2].calls)
        posts[2].refuses = false
        pool.setPace(Pace.ALL)
        until("but at once when somebody looks") { up.size == 3 }
    }

    @Test
    fun aLineThatWentDead_isNoticedAndRenewed() = bench(2, quick.copy(probe = 200)) {
        val old = posts[0].sockets.single()
        posts[0].dumb = true
        until("it is given up") { old !in posts[0].sockets }
        posts[0].dumb = false
        until("and there is a new one") { posts[0].sockets.size == 1 && up.size == 2 }
        delay(700)
        assertEquals("who answers is left in peace", 1, posts[1].calls)
    }

    @Test
    fun withoutANetwork_nobodyIsAsked_andTheNextOneIsUsedAtOnce() = bench(2, quick.copy(first = 50)) {
        pool.setNetwork(null)
        posts.forEach { it.cut() }
        until("both are gone") { up.isEmpty() }
        delay(300)
        val asked = posts.sumOf { it.calls }
        delay(1_000)
        assertEquals(asked, posts.sumOf { it.calls })
        posts.forEach { it.refuses = false }
        pool.setNetwork("mobile")
        until("back at once", 1_000) { up.size == 2 }
    }

    @Test
    fun theOnlyRelays_neverRest() = bench(2) {
        pool.setPace(Pace.QUIET)
        delay(800)
        assertEquals(2, up.size)
    }
}
