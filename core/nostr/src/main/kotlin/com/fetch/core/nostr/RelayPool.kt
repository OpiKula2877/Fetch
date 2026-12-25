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
import kotlinx.coroutines.flow.first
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
 *
 * While nobody looks, only some relays stay connected ([Pace]) and the others rest. They are visited in rounds and
 * whenever a message leaves, and get and give what was missed meanwhile.
 */
class RelayPool(
    private val scope: CoroutineScope,
    private val client: OkHttpClient = defaultClient(),
    private val timing: PoolTiming = PoolTiming(),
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
    private val lock = Any()
    /** As they stand in the settings. Everybody prefers the first ones, so that people meet. */
    private var order = emptyList<String>()
    @Volatile private var pace = Pace.ALL
    @Volatile private var kept = emptySet<String>()
    /** Until when the resting relays stay connected, and the job that sends them back to rest. */
    @Volatile private var visitUntil = 0L
    @Volatile private var visit: Job? = null
    @Volatile private var visitedAt = 0L
    private var pulse: Job? = null
    @Volatile private var network: String? = ""
    /** When any relay said anything the last time. */
    @Volatile private var heardAt = System.currentTimeMillis()
    /** What was told before this doesn't count: nobody can know what was missed. */
    @Volatile private var wholeFrom = 0L
    /** Relay -> until when it is kept, because it knew something the others didn't. */
    private val trusted = ConcurrentHashMap<String, Long>()
    /** Event -> the relay it came from, as long as none of the kept ones has brought it. */
    private val strays = ConcurrentHashMap<String, String>()
    /** Relay -> subscription -> how far it has told us everything. Outlives the connections. */
    private val told = ConcurrentHashMap<String, ConcurrentHashMap<String, Told>>()
    private val carried = ArrayDeque<Carried>()

    private class Told(val what: String, @Volatile var until: Long, val whole: Long)
    private class Carried(val text: String, val at: Long, val given: MutableSet<String>)

    fun start(urls: List<String>) {
        running = true
        setRelays(urls)
        beat()
    }

    fun stop() {
        running = false
        synchronized(lock) {
            pulse?.cancel()
            visit?.cancel(); visit = null
            visitUntil = 0
            kept = emptySet()
            relays.values.forEach { it.rest() }
            relays.clear()
        }
        publishStatus()
    }

    fun setRelays(urls: List<String>) {
        val wanted = urls.map { it.trim() }.filter { it.startsWith("wss://") || it.startsWith("ws://") }.distinct()
        synchronized(lock) {
            order = wanted
            (relays.keys - wanted.toSet()).forEach { relays.remove(it)?.rest() }
            if (running) {
                val new = wanted.filter { it !in relays.keys }
                new.forEach { url -> relays[url] = Relay(url) }
                if (pace == Pace.ALL) new.forEach { relays[it]?.open() } else if (new.isNotEmpty()) call()
            }
        }
        publishStatus()
    }

    // ───────────────────────── resting ─────────────────────────

    fun setPace(to: Pace) {
        synchronized(lock) {
            if (pace == to) return
            val was = pace
            pace = to
            if (!running) return
            if (to == Pace.ALL) {
                visit?.cancel(); visit = null
                kept = emptySet()
                strays.clear()
                relays.values.forEach { it.open(fresh = true) }
                check()
            } else if (was == Pace.ALL && relays.values.none { it.busy }) { visitedAt = System.currentTimeMillis(); settle() }
            else call()
        }
        beat()
    }

    /** The network the device is in, or null if there is none. Connections don't survive a change, but nobody tells them. */
    fun setNetwork(name: String?) {
        if (network == name) return
        network = name
        if (name == null || !running) return
        relays.values.filter { it.wanted }.forEach { it.open(fresh = true) }
        check(timing.answer / 2)
    }

    /** Asks everybody for news, also the relays that rest, and returns when that is done. */
    suspend fun round() {
        if (!running) return
        check()
        (synchronized(lock) { if (pace == Pace.ALL) null else call() })?.join()
    }

    /** What has to happen from time to time. An alarm calls this too: timers stand still while a phone sleeps. */
    suspend fun tend() {
        if (!running) return
        if (pace != Pace.ALL && System.currentTimeMillis() - visitedAt >= timing.round * 9 / 10) round() else check()
    }

    private fun beat() = synchronized(lock) {
        pulse?.cancel()
        pulse = scope.launch { while (running) { delay(if (pace == Pace.ALL) timing.probe else timing.quietProbe); tend() } }
    }

    /** Connects everybody for at least [least], then sends some back to rest. */
    private fun call(least: Long = timing.visit): Job {
        val now = System.currentTimeMillis()
        val going = visit?.takeIf { it.isActive }
        visitUntil = maxOf(visitUntil, now + least)
        visitedAt = now
        relays.values.forEach { it.open(fresh = going == null) }
        return going ?: scope.launch {
            while (true) {
                val left = visitUntil - System.currentTimeMillis()
                if (left <= 0 && (-left > timing.visitMost || relays.values.none { it.busy })) break
                delay(left.coerceIn(100, 1_000))
            }
            synchronized(lock) { if (pace != Pace.ALL && running) settle() }
        }.also { visit = it }
    }

    /** Picks who stays. */
    private fun settle() {
        visit = null
        val now = System.currentTimeMillis()
        strays.values.forEach { trusted[it] = now + timing.trust }
        strays.clear()
        val up = order.mapNotNull { relays[it] }.filter { it.state == RelayState.CONNECTED }
        val known = up.count { (trusted[it.url] ?: 0) > now }
        val stay = up.sortedWith(compareByDescending<Relay> { (trusted[it.url] ?: 0) > now }.thenBy { it.drops }).take(maxOf(pace.keeps(up.size), known))
        kept = stay.map { it.url }.toSet()
        // With too few, everybody goes on trying.
        if (up.size >= minOf(2, relays.size)) relays.values.forEach { if (it.url !in kept) it.rest() }
        publishStatus()
    }

    /** Asks every connection for a sign of life and renews the ones that stay silent. */
    /**
     * Whether some line stood all the time, so that nothing went past us. After a long silence the others are asked:
     * a phone that sleeps hears nothing either, but a line that still answers has lost nothing.
     */
    private suspend fun inTouch(): Boolean {
        if (System.currentTimeMillis() - heardAt < timing.blind) return true
        val asked = System.currentTimeMillis()
        val others = relays.values.filter { it.settled }
        others.forEach { it.check(timing.answer) }
        while (heardAt < asked && System.currentTimeMillis() - asked < timing.answer / 3 && others.any { it.settled }) delay(20)
        return heardAt >= asked
    }

    private fun check(patience: Long = timing.answer) = relays.values.forEach { it.check(patience) }

    fun subscribe(id: String, filters: List<Filter>) {
        subscriptions[id] = filters
        relays.values.forEach { it.ask(id, filters) }
    }

    fun unsubscribe(id: String) {
        subscriptions.remove(id)
        told.values.forEach { it.remove(id) }
        relays.values.forEach { it.refused(id); it.send(JsonArray(listOf(JsonPrimitive("CLOSE"), JsonPrimitive(id))).toString()) }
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

    /**
     * Sends to the relays that can take it and waits (up to [timeoutMs]) for their OK messages. If some rest, they get it
     * right afterwards; or, when it isn't [wide], on the next round. Whoever has the app open hears it either way.
     */
    suspend fun publish(event: NostrEvent, timeoutMs: Long = 6_000, wide: Boolean = true): PublishResult {
        val targets = ready()
        val text = JsonArray(listOf(JsonPrimitive("EVENT"), NostrJson.encodeToJsonElement(NostrEvent.serializer(), event))).toString()
        if (pace == Pace.QUIET && event.kind !in FLEETING) {
            synchronized(carried) {
                carried += Carried(text, System.currentTimeMillis(), targets.mapTo(HashSet()) { it.url })
                while (carried.size > MOST_CARRIED) carried.removeFirst()
            }
            if (wide) synchronized(lock) { if (running && pace == Pace.QUIET) { call(timing.linger); relays.values.forEach { it.deliver() } } }
        }
        val answers = Channel<Deferred<Pair<Boolean, String>>>(Channel.UNLIMITED)
        val waits = targets.associate { relay ->
            val key = relay.url + "|" + event.id
            val d = CompletableDeferred<Pair<Boolean, String>>()
            pendingOk[key] = d
            d.invokeOnCompletion { answers.trySend(d) }
            relay.send(text)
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

    private val telling = Any()
    /** One at a time: otherwise a look from a moment ago could replace a newer one, and stay. */
    private fun publishStatus() = synchronized(telling) {
        _status.value = relays.values.map { RelayStatus(it.url, it.state, it.latencyMs, it.lastError) }.sortedBy { it.url }
    }

    private fun onMessage(relay: Relay, text: String) {
        val arr = runCatching { NostrJson.parseToJsonElement(text).jsonArray }.getOrNull() ?: return
        when (arr.getOrNull(0)?.jsonPrimitive?.content) {
            "EVENT" -> {
                val ev = runCatching { NostrJson.decodeFromJsonElement(NostrEvent.serializer(), arr[2]) }.getOrNull() ?: return
                val fresh = synchronized(seen) { seen.put(ev.id, Unit) == null }
                if (relay.url in kept) strays.remove(ev.id) else if (fresh && kept.isNotEmpty()) strays[ev.id] = relay.url
                // It is told only once, so it waits until somebody listens.
                if (fresh && ev.isValid()) scope.launch { _events.subscriptionCount.first { it > 0 }; _events.emit(IncomingEvent(relay.url, ev)) }
            }
            "OK" -> {
                val id = arr.getOrNull(1)?.jsonPrimitive?.content ?: return
                val ok = arr.getOrNull(2)?.jsonPrimitive?.booleanOrNull ?: false
                val msg = arr.getOrNull(3)?.jsonPrimitive?.content.orEmpty()
                if (ok) relay.calm() else if (THROTTLED.containsMatchIn(msg)) relay.rest(banned = msg.startsWith("ban", ignoreCase = true) || msg.startsWith("blocked", ignoreCase = true))
                // "duplicate:" means the relay already has it, which is success for us.
                pendingOk["${relay.url}|$id"]?.complete((ok || msg.startsWith("duplicate")) to msg)
            }
            "EOSE" -> arr.getOrNull(1)?.jsonPrimitive?.content?.takeIf { it != ALIVE }?.let { relay.told(it); scope.launch { _eose.emit(relay.url to it) } }
            "NOTICE", "CLOSED" -> {
                val about = arr.getOrNull(1)?.jsonPrimitive?.content
                if (about == ALIVE) return
                if (arr.size > 2 && about != null) relay.refused(about)
                relay.lastError = arr.getOrNull(arr.size - 1)?.jsonPrimitive?.content
            }
        }
    }

    private inner class Relay(val url: String) {
        @Volatile var state = RelayState.DISCONNECTED
        @Volatile var latencyMs: Long? = null
        @Volatile var lastError: String? = null
        @Volatile private var socket: WebSocket? = null
        /** Whether it should be connected. */
        @Volatile var wanted = false
            private set
        /** How often it went away while it was needed. */
        @Volatile var drops = 0
            private set
        @Volatile private var heardAt = 0L
        /** Questions about the past that aren't answered yet. */
        private val asking = ConcurrentHashMap<String, Told>()
        /** What this line was asked already. A subscription that comes just as it opens would be asked for twice. */
        private val asked = ConcurrentHashMap<String, List<Filter>>()
        private var attempt = 0
        private var retryJob: Job? = null

        /** Still finding out whether it works, or still telling. */
        /** It didn't come up the last time. It may try again, but nobody stays awake for it. */
        @Volatile private var lame = false
        /** Connected, and it has been asked for what we missed. */
        @Volatile var settled = false
            get() = field && state == RelayState.CONNECTED
            private set
        val busy: Boolean get() = state == RelayState.CONNECTING && !lame || state == RelayState.CONNECTED && asking.isNotEmpty()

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

        /** Connects unless it is connected. [fresh]: without waiting for the pause between two attempts to end. */
        @Synchronized fun open(fresh: Boolean = false) {
            val new = !wanted
            wanted = true
            if (state == RelayState.CONNECTED || state == RelayState.CONNECTING || !new && !fresh) return
            attempt = 0
            retryJob?.cancel()
            connect()
        }

        /** Hangs up. What it has told so far is remembered. */
        @Synchronized fun rest() {
            wanted = false
            retryJob?.cancel()
            val s = socket
            socket = null
            asking.clear()
            if (state == RelayState.CONNECTING) lame = true
            if (state == RelayState.CONNECTED) { remember(); state = RelayState.RESTING }
            // One that didn't work goes on saying so.
            else if (state != RelayState.RESTING) state = if (lastError == null) RelayState.DISCONNECTED else RelayState.FAILED
            if (s != null && !s.close(1000, "bye")) s.cancel()
        }

        /** Until its last word it has told everything. */
        private fun remember() { val at = heardAt / 1000; told[url]?.values?.forEach { if (it.until < at) it.until = at } }

        @Synchronized private fun connect() {
            if (!wanted) return
            state = RelayState.CONNECTING
            publishStatus()
            val started = System.currentTimeMillis()
            socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    synchronized(this@Relay) {
                        // The answer can be faster than the line above, which is why this waits for the same lock.
                        if (socket !== webSocket) return webSocket.cancel()
                        attempt = 0
                        latencyMs = System.currentTimeMillis() - started
                        heardAt = System.currentTimeMillis()
                        lastError = null
                        asked.clear()
                        lame = false
                        subscriptions.keys.forEach { asking[it] = Told("", 0, 0) }
                        settled = false
                        state = RelayState.CONNECTED
                    }
                    publishStatus()
                    deliver()
                    scope.launch {
                        if (!inTouch()) wholeFrom = System.currentTimeMillis()
                        if (socket !== webSocket) return@launch
                        settled = true
                        subscriptions.forEach { (id, f) -> ask(id, f) }
                    }
                    // There were too few, and now there is one more to choose from.
                    if (pace != Pace.ALL && url !in kept) synchronized(lock) { if (running && pace != Pace.ALL && visit?.isActive != true) call() }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (socket !== webSocket) return
                    heardAt = System.currentTimeMillis()
                    if (settled) this@RelayPool.heardAt = heardAt
                    onMessage(this@Relay, text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); lost(webSocket, reason.ifBlank { "closed by the relay" }) }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket, reason)

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket, t.message ?: t.javaClass.simpleName)
            })
        }

        private fun lost(which: WebSocket, reason: String) {
            val helpless: Boolean
            synchronized(this) {
                if (socket !== which) return
                socket = null
                val was = state
                if (was == RelayState.CONNECTED) { remember(); drops++ } else lame = true
                asking.clear()
                state = if (attempt > 3) RelayState.FAILED else RelayState.DISCONNECTED
                lastError = reason
                // Whoever has been gone for long is asked less and less often, and without a network hardly at all.
                val pause = if (network == null) timing.most else (timing.first shl attempt.coerceAtMost(16)).coerceAtMost(timing.most)
                attempt++
                // Once it may come back by itself. If it doesn't, or leaves again and again, the others help out.
                helpless = network != null && (was != RelayState.CONNECTED || drops % 3 == 0)
                retryJob?.cancel()
                retryJob = scope.launch { delay(pause); connect() }
            }
            publishStatus()
            if (helpless && url in kept) synchronized(lock) {
                if (running && pace != Pace.ALL && url in kept) { kept = kept - url; if (visit?.isActive != true) call() }
            }
        }

        @Synchronized fun ask(id: String, filters: List<Filter>) {
            if (state != RelayState.CONNECTED || !settled || asked.put(id, filters) == filters) return
            val now = System.currentTimeMillis()
            val what = filters.map { it.copy(since = null) }.toString()
            val before = told[url]?.get(id)?.takeIf { it.what == what && now - it.whole < timing.whole && it.whole >= wholeFrom }
            asking[id] = Told(what, now / 1000, before?.whole ?: now)
            val since = if (before == null) filters else filters.map { f -> f.copy(since = f.since?.let { maxOf(it, before.until - timing.lookBack) }) }
            send(JsonArray(listOf(JsonPrimitive("REQ"), JsonPrimitive(id)) + since.map { it.toJson() }).toString())
        }

        /** Everything up to the question has arrived. */
        fun told(id: String) { asking.remove(id)?.takeIf { it.what.isNotEmpty() && subscriptions.containsKey(id) }?.let { told.getOrPut(url) { ConcurrentHashMap() }[id] = it } }

        fun refused(id: String) { asking.remove(id); asked.remove(id) }

        /** What was sent while it rested. */
        fun deliver() {
            if (state != RelayState.CONNECTED) return
            val mine = synchronized(carried) {
                val now = System.currentTimeMillis()
                carried.removeAll { now - it.at > CARRIED_FOR }
                carried.filter { url !in it.given }.take(MOST_AT_ONCE).onEach { it.given += url }
            }
            mine.forEach { spend(); send(it.text) }
        }

        fun check(patience: Long) {
            val s = socket ?: return
            if (state != RelayState.CONNECTED) return
            val at = System.currentTimeMillis()
            // No event has this id. The answer is short and comes from the relay itself.
            s.send(QUESTION)
            scope.launch {
                delay(patience)
                if (socket === s && heardAt < at) { lost(s, "no answer"); s.cancel() }
            }
        }

        fun send(text: String) {
            socket?.send(text)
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
        private const val MOST_CARRIED = 200
        private const val MOST_AT_ONCE = 10
        private const val CARRIED_FOR = 3_600_000L
        /** Relays pass these on and forget them. */
        private val FLEETING = 20_000..29_999
        private const val ALIVE = "alive"
        private val QUESTION = "[\"REQ\",\"$ALIVE\",{\"ids\":[\"${"0".repeat(64)}\"],\"limit\":1}]"
        private val THROTTLED = Regex("rate.?limit|too (many|much|fast)|slow down|^ban", RegexOption.IGNORE_CASE)

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            // It doesn't ping by itself, which would wake a phone twice a minute. The pool asks when it needs to know.
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .build()
    }
}
