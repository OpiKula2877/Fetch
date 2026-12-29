package com.fetch.windows

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.int
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/** A Nostr relay in memory, enough for Fetch: stores events, answers filters by kind, tag, author and time. */
class TestRelay : AutoCloseable {
    private val server = MockWebServer()
    private val events = mutableListOf<JsonObject>()
    private val listening = HashMap<WebSocket, HashMap<String, List<JsonObject>>>()
    /** Lets a test lose events on their way in. */
    @Volatile var drop: (JsonObject) -> Boolean = { false }
    /** How long an event is on its way, in milliseconds. Real relays are far away. */
    @Volatile var lag = 0L
    private val post = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "slow relay").apply { isDaemon = true } }
    /** Lets a test turn new blobs away. */
    @Volatile var full = false
    /** What time the media server says it is. Null: nothing. */
    @Volatile var time: (() -> Long)? = null
    val url: String
    val media: String
    val blobs = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    init {
        server.dispatcher = object : Dispatcher() {
            // Next to the relay it keeps blobs, the way a Blossom server does.
            override fun dispatch(request: RecordedRequest): MockResponse = answer(request).apply { if (headers["Upgrade"] == null) time?.let { setHeader("Date", java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(java.time.Instant.ofEpochMilli(it()).atZone(java.time.ZoneOffset.UTC))) } }

            private fun answer(request: RecordedRequest): MockResponse = when {
                request.method == "PUT" && full -> MockResponse().setResponseCode(507)
                request.method == "PUT" -> { val at = "blob${blobs.size}"; blobs[at] = request.body.readByteArray(); MockResponse().setBody("""{"url":"$media/$at"}""") }
                request.getHeader("Upgrade") != null -> MockResponse().withWebSocketUpgrade(Socket())
                else -> blobs[request.path.orEmpty().trim('/')]?.let { MockResponse().setBody(okio.Buffer().write(it)) } ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
        url = "ws://127.0.0.1:${server.port}"
        media = "http://127.0.0.1:${server.port}"
    }

    val count: Int get() = synchronized(events) { events.size }

    private inner class Socket : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { synchronized(events) { listening[webSocket] = HashMap() } }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { synchronized(events) { listening.remove(webSocket) }; webSocket.close(1000, null) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { synchronized(events) { listening.remove(webSocket) } }
        override fun onMessage(webSocket: WebSocket, text: String) {
            val m = Json.parseToJsonElement(text).jsonArray
            synchronized(events) {
                when (m[0].jsonPrimitive.content) {
                    "EVENT" -> {
                        val e = m[1].jsonObject
                        val id = e.getValue("id").jsonPrimitive.content
                        webSocket.send(buildJsonArray { add(JsonPrimitive("OK")); add(JsonPrimitive(id)); add(JsonPrimitive(true)); add(JsonPrimitive("")) }.toString())
                        if (drop(e) || events.any { it["id"] == e["id"] }) return
                        if (e.getValue("kind").jsonPrimitive.int !in 20_000..29_999) events += e
                        listening.forEach { (w, subs) -> subs.forEach { (sub, filters) -> if (filters.any { fits(it, e) }) carry(w, event(sub, e)) } }
                    }
                    "REQ" -> {
                        val sub = m[1].jsonPrimitive.content
                        val filters = m.drop(2).map { it.jsonObject }
                        listening.getOrPut(webSocket) { HashMap() }[sub] = filters
                        filters.flatMap { f -> events.filter { fits(f, it) }.sortedByDescending { it.getValue("created_at").jsonPrimitive.long }.take(f["limit"]?.jsonPrimitive?.int ?: 10_000) }
                            .distinctBy { it["id"] }.forEach { webSocket.send(event(sub, it)) }
                        webSocket.send("""["EOSE","$sub"]""")
                    }
                    "CLOSE" -> listening[webSocket]?.remove(m[1].jsonPrimitive.content)
                }
            }
        }
    }

    private fun carry(to: WebSocket, text: String) { if (lag == 0L) to.send(text) else post.schedule({ to.send(text) }, lag, java.util.concurrent.TimeUnit.MILLISECONDS) }

    private fun event(sub: String, e: JsonObject) = JsonArray(listOf(JsonPrimitive("EVENT"), JsonPrimitive(sub), e)).toString()

    private fun fits(f: JsonObject, e: JsonObject): Boolean = f.all { (k, v) ->
        when {
            k == "ids" -> e["id"] in v.jsonArray
            k == "authors" -> e["pubkey"] in v.jsonArray
            k == "kinds" -> e["kind"] in v.jsonArray
            k == "since" -> e.getValue("created_at").jsonPrimitive.long >= v.jsonPrimitive.long
            k == "until" -> e.getValue("created_at").jsonPrimitive.long <= v.jsonPrimitive.long
            k.startsWith("#") -> e.getValue("tags").jsonArray.any { t -> t.jsonArray.let { it.size > 1 && it[0].jsonPrimitive.content == k.drop(1) && it[1] in v.jsonArray } }
            else -> true
        }
    }

    override fun close() { post.shutdownNow(); runCatching { server.shutdown() } }
}
