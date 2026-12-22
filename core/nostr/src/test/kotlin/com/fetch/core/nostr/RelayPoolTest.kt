package com.fetch.core.nostr

import com.fetch.core.crypto.Schnorr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayPoolTest {

    @Test
    fun signedEvent_isValid_andTamperingBreaksIt() {
        val sk = Schnorr.generatePrivateKey()
        val ev = NostrEvent.sign(sk, 1_700_000_000, NostrEvent.KIND_WRAP, listOf(listOf("p", "ab")), "hello")
        assertTrue(ev.isValid())
        assertFalse(ev.copy(content = "hellO").isValid())
    }

    /** A tiny in-memory relay: stores events, answers OK, replays stored events on REQ. */
    private class FakeRelay : WebSocketListener() {
        val stored = mutableListOf<String>()
        override fun onMessage(webSocket: WebSocket, text: String) {
            val arr = NostrJson.parseToJsonElement(text).jsonArray
            when (arr[0].jsonPrimitive.content) {
                "EVENT" -> {
                    stored += arr[1].toString()
                    val id = NostrJson.decodeFromJsonElement(NostrEvent.serializer(), arr[1]).id
                    webSocket.send(JsonArray(listOf(JsonPrimitive("OK"), JsonPrimitive(id), JsonPrimitive(true), JsonPrimitive(""))).toString())
                }
                "REQ" -> {
                    val sub = arr[1].jsonPrimitive.content
                    stored.forEach { webSocket.send("[\"EVENT\",\"$sub\",$it]") }
                    webSocket.send("[\"EOSE\",\"$sub\"]")
                }
            }
        }
        override fun onOpen(webSocket: WebSocket, response: Response) {}
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    }

    @Test
    fun publish_getsOk_andSubscriberReceivesEvent() = runBlocking {
        val server = MockWebServer()
        val relay = FakeRelay()
        repeat(4) { server.enqueue(MockResponse().withWebSocketUpgrade(relay)) }
        server.start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val url = server.url("/").toString().replace("http", "ws")
        try {
            val pool = RelayPool(scope)
            pool.start(listOf(url))
            withTimeout(5_000) { pool.status.first { s -> s.any { it.state == com.fetch.core.model.RelayState.CONNECTED } } }

            val sk = Schnorr.generatePrivateKey()
            val ev = NostrEvent.sign(sk, 1_700_000_000, NostrEvent.KIND_WRAP, listOf(listOf("p", "ab")), "payload")
            val res = pool.publish(ev)
            assertTrue(res.ok)

            pool.subscribe("inbox", listOf(Filter(kinds = listOf(NostrEvent.KIND_WRAP))))
            val got = withTimeout(5_000) { pool.events.first() }
            assertEquals(ev.id, got.event.id)
            pool.stop()
        } finally {
            scope.cancel()
            runCatching { server.shutdown() }
        }
    }

    /** Answers every event the same way, or not at all, and counts them. */
    private class StubbornRelay(val answer: String?) : WebSocketListener() {
        @Volatile var events = 0
        override fun onMessage(webSocket: WebSocket, text: String) {
            val arr = NostrJson.parseToJsonElement(text).jsonArray
            if (arr[0].jsonPrimitive.content != "EVENT") return
            events++
            val id = NostrJson.decodeFromJsonElement(NostrEvent.serializer(), arr[1]).id
            if (answer != null) webSocket.send(JsonArray(listOf(JsonPrimitive("OK"), JsonPrimitive(id), JsonPrimitive(answer.isEmpty()), JsonPrimitive(answer))).toString())
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    }

    private fun withRelays(vararg listeners: WebSocketListener, block: suspend (RelayPool, List<String>) -> Unit) = runBlocking {
        val servers = listeners.map { l -> MockWebServer().apply { enqueue(MockResponse().withWebSocketUpgrade(l)); start() } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val urls = servers.map { it.url("/").toString().replace("http", "ws") }
            val pool = RelayPool(scope)
            pool.start(urls)
            withTimeout(5_000) { pool.status.first { s -> s.count { it.state == com.fetch.core.model.RelayState.CONNECTED } == urls.size } }
            block(pool, urls)
            pool.stop()
        } finally {
            scope.cancel()
            servers.forEach { runCatching { it.shutdown() } }
        }
    }

    private fun event(n: Int) = NostrEvent.sign(Schnorr.generatePrivateKey(), 1_700_000_000L + n, NostrEvent.KIND_WRAP, listOf(listOf("p", "ab")), "event $n")

    @Test
    fun relayThatThrottles_isLeftAlone() {
        val strict = StubbornRelay("rate-limited: you are noting too much")
        val open = StubbornRelay("")
        withRelays(strict, open) { pool, _ ->
            repeat(5) { assertTrue(pool.publish(event(it)).ok) }
            assertEquals("asked once, then given a rest", 1, strict.events)
            assertEquals(5, open.events)
        }
    }

    @Test
    fun busyMoment_isSpreadOverRelays() {
        val relays = List(4) { StubbornRelay("") }
        withRelays(*relays.toTypedArray()) { pool, _ ->
            repeat(20) { n -> val r = pool.publish(event(n)); assertTrue("event $n reached ${r.accepted.size}", r.accepted.size >= 2) }
            relays.forEach { assertTrue("one relay got ${it.events} of 20", it.events < 20) }
        }
    }

    @Test
    fun silentRelay_doesNotHideTheOthers() {
        withRelays(StubbornRelay(null), StubbornRelay("")) { pool, _ ->
            val r = pool.publish(event(1), timeoutMs = 600)
            assertTrue(r.ok)
            assertEquals(1, r.accepted.size)
        }
    }

    @Test
    fun silentRelay_doesNotHoldUpSending() {
        withRelays(StubbornRelay(null), StubbornRelay(""), StubbornRelay("")) { pool, _ ->
            val start = System.currentTimeMillis()
            assertEquals(2, pool.publish(event(1)).accepted.size)
            val took = System.currentTimeMillis() - start
            assertTrue("took $took ms", took < 3_000)
        }
    }
}
