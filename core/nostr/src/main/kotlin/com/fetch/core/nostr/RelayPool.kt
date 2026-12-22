package com.fetch.core.nostr

import com.fetch.core.model.RelayState
import com.fetch.core.model.RelayStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class IncomingEvent(val relay: String, val event: NostrEvent)

data class PublishResult(val eventId: String, val accepted: List<String>, val rejected: Map<String, String>) {
    val ok: Boolean get() = accepted.isNotEmpty()
}

/**
 * Keeps one WebSocket per relay, re-subscribes after reconnects and fans
 * events out through a single flow. Duplicate events (same id from several
 * relays) are dropped here so consumers see each event once.
 */
class RelayPool(
    private val scope: CoroutineScope,
    private val client: OkHttpClient = defaultClient(),
) {
    private val relays = ConcurrentHashMap<String, Relay>()
    private val subscriptions = ConcurrentHashMap<String, List<Filter>>()
    private val pendingOk = ConcurrentHashMap<String, CompletableDeferred<Pair<Boolean, String>>>()
    private val seen = object : LinkedHashMap<String, Unit>(2048, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > 20_000
    }

    private val _events = MutableSharedFlow<IncomingEvent>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.SUSPEND)
    val events: SharedFlow<IncomingEvent> = _events.asSharedFlow()

    private val _status = MutableStateFlow<List<RelayStatus>>(emptyList())
    val status: StateFlow<List<RelayStatus>> = _status.asStateFlow()

    /** Fires (relay url) when a relay sends EOSE for a subscription: history is fully delivered. */
    private val _eose = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 64)
    val eose: SharedFlow<Pair<String, String>> = _eose.asSharedFlow()

    @Volatile private var running = false

    fun start(urls: List<String>) {
        running = true
        setRelays(urls)
    }

    fun stop() {
        running = false
        relays.values.forEach { it.close() }
        relays.clear()
        publishStatus()
    }

    fun setRelays(urls: List<String>) {
        val wanted = urls.map { it.trim() }.filter { it.startsWith("wss://") || it.startsWith("ws://") }.toSet()
        (relays.keys - wanted).forEach { relays.remove(it)?.close() }
        if (running) (wanted - relays.keys).forEach { url -> relays[url] = Relay(url).also { it.connect() } }
        publishStatus()
    }

    fun subscribe(id: String, filters: List<Filter>) {
        subscriptions[id] = filters
        relays.values.forEach { it.sendReq(id, filters) }
    }

    fun unsubscribe(id: String) {
        subscriptions.remove(id)
        relays.values.forEach { it.send(JsonArray(listOf(JsonPrimitive("CLOSE"), JsonPrimitive(id))).toString()) }
    }

    val connectedCount: Int get() = relays.values.count { it.state == RelayState.CONNECTED }

    /**
     * Relays that can take an event right now. Public relays throttle and then ban clients that send
     * too fast, so each has an allowance; a busy moment is spread over the relays instead of hitting all.
     */
    private suspend fun ready(): List<Relay> {
        val end = System.currentTimeMillis() + MAX_WAIT
        while (true) {
            val connected = relays.values.filter { it.state == RelayState.CONNECTED }
            val awake = connected.filter { !it.resting }.ifEmpty { connected }
            val left = awake.associateWith { it.allowance() }
            val free = awake.filter { left.getValue(it) >= 1 }.sortedByDescending { left.getValue(it) }
            if (free.size >= minOf(ENOUGH, awake.size) || System.currentTimeMillis() >= end) {
                // With plenty in reserve everybody gets it; when it runs low, only the least busy ones.
                val low = free.any { left.getValue(it) < BURST / 2 }
                return free.ifEmpty { awake }.take(if (low) SPREAD else Int.MAX_VALUE).onEach { it.spend() }
            }
            delay(50)
        }
    }

    /** Sends to the relays that can take it and waits (up to [timeoutMs]) for their OK messages. */
    suspend fun publish(event: NostrEvent, timeoutMs: Long = 6_000): PublishResult {
        val targets = ready()
        val answers = Channel<Deferred<Pair<Boolean, String>>>(Channel.UNLIMITED)
        val waits = targets.associate { relay ->
            val key = relay.url + "|" + event.id
            val d = CompletableDeferred<Pair<Boolean, String>>()
            pendingOk[key] = d
            d.invokeOnCompletion { answers.trySend(d) }
            relay.send(JsonArray(listOf(JsonPrimitive("EVENT"), NostrJson.encodeToJsonElement(NostrEvent.serializer(), event))).toString())
            relay.url to d
        }
        withTimeoutOrNull(timeoutMs) {
            var good = 0
            repeat(waits.size) {
                // Safe on enough relays: the slow ones get a moment longer, not the whole timeout.
                val d = (if (good >= ENOUGH) withTimeoutOrNull(STRAGGLERS) { answers.receive() } else answers.receive()) ?: return@withTimeoutOrNull
                if (d.await().first) good++
            }
        }
        // One silent relay must not hide what the others answered.
        val accepted = mutableListOf<String>()
        val rejected = mutableMapOf<String, String>()
        waits.filterValues { it.isCompleted }.forEach { (url, d) ->
            val (ok, msg) = d.await()
            if (ok) accepted += url else rejected[url] = msg
        }
        waits.keys.forEach { url -> pendingOk.remove("$url|${event.id}") }
        return PublishResult(event.id, accepted, rejected)
    }

    private fun publishStatus() {
        _status.value = relays.values.map { RelayStatus(it.url, it.state, it.latencyMs, it.lastError) }.sortedBy { it.url }
    }

    private fun onMessage(relay: Relay, text: String) {
        val arr = runCatching { NostrJson.parseToJsonElement(text).jsonArray }.getOrNull() ?: return
        when (arr.getOrNull(0)?.jsonPrimitive?.content) {
            "EVENT" -> {
                val ev = runCatching { NostrJson.decodeFromJsonElement(NostrEvent.serializer(), arr[2]) }.getOrNull() ?: return
                val fresh = synchronized(seen) { seen.put(ev.id, Unit) == null }
                if (fresh && ev.isValid()) scope.launch { _events.emit(IncomingEvent(relay.url, ev)) }
            }
            "OK" -> {
                val id = arr.getOrNull(1)?.jsonPrimitive?.content ?: return
                val ok = arr.getOrNull(2)?.jsonPrimitive?.booleanOrNull ?: false
                val msg = arr.getOrNull(3)?.jsonPrimitive?.content.orEmpty()
                if (ok) relay.calm() else if (THROTTLED.containsMatchIn(msg)) relay.rest(banned = msg.startsWith("ban", ignoreCase = true) || msg.startsWith("blocked", ignoreCase = true))
                // "duplicate:" means the relay already has it, which is success for us.
                pendingOk["${relay.url}|$id"]?.complete((ok || msg.startsWith("duplicate")) to msg)
            }
            "EOSE" -> arr.getOrNull(1)?.jsonPrimitive?.content?.let { scope.launch { _eose.emit(relay.url to it) } }
            "NOTICE", "CLOSED" -> relay.lastError = arr.getOrNull(arr.size - 1)?.jsonPrimitive?.content
        }
    }

    private inner class Relay(val url: String) {
        @Volatile var state = RelayState.DISCONNECTED
        @Volatile var latencyMs: Long? = null
        @Volatile var lastError: String? = null
        @Volatile private var socket: WebSocket? = null
        @Volatile private var closed = false
        private var attempt = 0
        private var retryJob: Job? = null

        @Volatile private var restUntil = 0L
        private var strikes = 0
        private var tokens = BURST
        private var countedAt = System.currentTimeMillis()

        val resting: Boolean get() = System.currentTimeMillis() < restUntil

        /** It asked us to slow down: leave it alone for a while, longer each time. */
        @Synchronized fun rest(banned: Boolean) {
            if (resting && !banned) return
            restUntil = System.currentTimeMillis() + if (banned) BAN_REST else (REST shl strikes.coerceAtMost(5))
            strikes++
            tokens = 0.0
        }

        @Synchronized fun calm() { strikes = 0 }

        /** How many events it can take right now. */
        @Synchronized fun allowance(): Double {
            val now = System.currentTimeMillis()
            tokens = (tokens + (now - countedAt) / 1000.0 * PER_SECOND).coerceAtMost(BURST)
            countedAt = now
            return tokens
        }

        @Synchronized fun spend() { tokens = (tokens - 1).coerceAtLeast(0.0) }

        fun connect() {
            if (closed) return
            state = RelayState.CONNECTING
            publishStatus()
            val started = System.currentTimeMillis()
            socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    attempt = 0
                    latencyMs = System.currentTimeMillis() - started
                    state = RelayState.CONNECTED
                    lastError = null
                    publishStatus()
                    subscriptions.forEach { (id, f) -> sendReq(id, f) }
                }

                override fun onMessage(webSocket: WebSocket, text: String) = onMessage(this@Relay, text)

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = scheduleReconnect(reason)

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                    scheduleReconnect(t.message ?: t.javaClass.simpleName)
            })
        }

        private fun scheduleReconnect(reason: String) {
            if (closed) return
            state = if (attempt > 3) RelayState.FAILED else RelayState.DISCONNECTED
            lastError = reason
            publishStatus()
            val backoff = (1_000L shl attempt.coerceAtMost(6)).coerceAtMost(60_000L)
            attempt++
            retryJob?.cancel()
            retryJob = scope.launch {
                delay(backoff)
                if (!closed) connect()
            }
        }

        fun sendReq(id: String, filters: List<Filter>) {
            if (state != RelayState.CONNECTED) return
            send(JsonArray(listOf(JsonPrimitive("REQ"), JsonPrimitive(id)) + filters.map { it.toJson() }).toString())
        }

        fun send(text: String) {
            socket?.send(text)
        }

        fun close() {
            closed = true
            retryJob?.cancel()
            socket?.close(1000, "bye")
            state = RelayState.DISCONNECTED
        }
    }

    companion object {
        private const val BURST = 12.0
        private const val PER_SECOND = 1.5
        /** An event on this many relays is safe enough to skip the ones that need a break. */
        private const val ENOUGH = 2
        private const val SPREAD = 3
        private const val STRAGGLERS = 800L
        private const val MAX_WAIT = 3_000L
        private const val REST = 30_000L
        private const val BAN_REST = 20 * 60_000L
        private val THROTTLED = Regex("rate.?limit|too (many|much|fast)|slow down|^ban", RegexOption.IGNORE_CASE)

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .pingInterval(30, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .build()
    }
}
