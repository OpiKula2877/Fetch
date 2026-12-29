package com.fetch.core.data.engine

import androidx.room.withTransaction
import com.fetch.core.common.Clock
import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.Schnorr
import com.fetch.core.crypto.b64
import com.fetch.core.crypto.toHex
import com.fetch.core.database.ConversationEntity
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.InviteCodeEntity
import com.fetch.core.database.MessageEntity
import com.fetch.core.database.PollVoteEntity
import com.fetch.core.database.ProcessedEventEntity
import com.fetch.core.database.ReactionEntity
import com.fetch.core.database.ServerAssetEntity
import com.fetch.core.database.ServerEntity
import com.fetch.core.database.ServerKeyEntity
import com.fetch.core.database.ServerLogEntity
import com.fetch.core.database.ServerWaitingEntity
import com.fetch.core.model.ConversationType
import com.fetch.core.model.DeliveryState
import com.fetch.core.model.MessageKind
import com.fetch.core.model.SystemEvent
import com.fetch.core.nostr.Filter
import com.fetch.core.nostr.NostrEvent
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.BotClock
import com.fetch.core.protocol.BotKitW
import com.fetch.core.protocol.Bots
import com.fetch.core.protocol.CastFrame
import com.fetch.core.protocol.Chunk
import com.fetch.core.protocol.Chunks
import com.fetch.core.protocol.Denied
import com.fetch.core.protocol.Envelope
import com.fetch.core.protocol.Frame
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.Levels
import com.fetch.core.protocol.ScoresW
import com.fetch.core.protocol.fx
import com.fetch.core.protocol.HeadW
import com.fetch.core.protocol.HostPrivateW
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.InviteCode
import com.fetch.core.protocol.InviteW
import com.fetch.core.protocol.KeysW
import com.fetch.core.protocol.LocalKeys
import com.fetch.core.protocol.LogEntryW
import com.fetch.core.protocol.LogHash
import com.fetch.core.protocol.MemberW
import com.fetch.core.protocol.OpenedFrame
import com.fetch.core.protocol.Perm
import com.fetch.core.protocol.Reassembler
import com.fetch.core.protocol.RoomKind
import com.fetch.core.protocol.RoomW
import com.fetch.core.protocol.ServerCast
import com.fetch.core.protocol.ServerCrypto
import com.fetch.core.protocol.ServerDown
import com.fetch.core.protocol.ServerOp
import com.fetch.core.protocol.ServerRules
import com.fetch.core.protocol.ServerSecretsW
import com.fetch.core.protocol.ServerStateW
import com.fetch.core.protocol.Trigger
import com.fetch.core.protocol.UpW
import com.fetch.core.protocol.WireJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer

/** What the server engine needs from the network. */
internal interface ServerNet {
    val events: Flow<NostrEvent>
    val connected: StateFlow<Boolean>
    fun subscribe(id: String, filters: List<Filter>)
    fun unsubscribe(id: String)
    /** Seals [frame] to one person; tracked frames are re-published until [ack]. */
    suspend fun wrap(keys: LocalKeys, to: Transport.Target, frame: Frame, messageId: String?, track: Boolean): NostrEvent
    suspend fun publish(event: NostrEvent, messageId: String?, tracked: Boolean): Boolean
    suspend fun ack(messageIds: List<String>, recipientId: String)
    suspend fun forget(messageIds: List<String>)
}

/** Who we are. */
internal interface ServerSelf {
    val ready: Boolean
    val keys: LocalKeys
    val name: String
    /** Small avatar, at most a few KB. */
    val avatar: ByteArray?
    /** The profile's colours, frame and effect, serialized. */
    val look: ByteArray?
    /** Moving picture. */
    val motion: ByteArray?
}

/** What the server engine tells the rest of the app. */
internal interface ServerHooks {
    val openConversation: String?
    suspend fun message(server: ServerEntity, conversationId: String, room: String, author: String, text: String, thread: String?)
    fun joinRequest(server: ServerEntity, name: String)
    fun news(server: ServerEntity, text: String)
    fun typing(conversationId: String, name: String, active: Boolean)
    /** Somebody sits in a voice room, or left it. */
    suspend fun voice(conversationId: String, who: IdentityW, tag: String, inside: Boolean)
    /** Somebody asks who is around. */
    suspend fun voiceProbe(serverId: String)
    /** Something other than server news that came to an address we only use on one server. */
    suspend fun direct(from: IdentityW, frame: Frame)
    fun error(text: String)
    fun saveMedia(id: String, mime: String, bytes: ByteArray): String?
    suspend fun markRead(conversationId: String)
}

/** Who we want to be on one server. With [ownKeys] not even our contacts can recognise us there. */
data class Mask(val name: String, val avatar: ByteArray? = null, val ownKeys: Boolean = false)

internal data class ServerTiming(
    /** The host says "still here" this often. */
    val beat: Long = 2 * 60_000L,
    /** Silence after which a standby phone takes over: three missed beats. */
    val takeover: Long = 6 * 60_000L,
    /** A host or stand-in heard within this time is there. */
    val alive: Long = 5 * 60_000L,
    /** Somebody who stands in and was gone for longer, asleep or closed, doesn't go on by themselves. */
    val nap: Long = 60 * 60_000L,
    /** How long a returning host listens for somebody who took over meanwhile. */
    val check: Long = 8_000L,
    /** Grace for relays delivering out of order before asking for missing entries. */
    val gap: Long = 4_000L,
    /** Wait after a sync's end marker before checking what's missing. */
    val settle: Long = 3_000L,
    /** Pause between bulk events, so relays don't rate-limit a history download. */
    val bulkGap: Long = 120L,
    val resync: Long = 15 * 60_000L,
    val tick: Long = 15_000L,
    /** For this long after starting to host, requests are collected and answered in the order they were sent. */
    val backlogWindow: Long = 12_000L,
    val backlogSettle: Long = 1_500L,
)

/**
 * Servers without a server. One phone (the owner's, or a certified backup's) is the host: it checks
 * every request against [ServerRules], gives it a place in the room's log and broadcasts it once to
 * all members under the current epoch key. Members keep the full log, verify it with hashes and
 * fetch only what is missing.
 *
 * While no host is there, any member can stand in ([stand]). A stand-in decides nothing and gets no keys: members show
 * each other what they write, and the host files it when it is back.
 */
internal class ServerCore(
    private val db: FetchDatabase,
    private val net: ServerNet,
    private val self: ServerSelf,
    private val hooks: ServerHooks,
    private val clock: Clock,
    private val scope: CoroutineScope,
    private val timing: ServerTiming = ServerTiming(),
) {
    private val dao = db.servers()
    private val conversations = db.conversations()
    private val messages = db.messages()
    private val reactions = db.reactions()
    private val seen = db.events()

    private val mutex = Mutex()
    private val subscriptionLock = Mutex()
    private val live = mutableMapOf<String, Live>()
    private val reassembler = Reassembler()
    private val bulk = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var jobs = emptyList<Job>()
    @Volatile private var connectedSince = 0L
    @Volatile private var foreground = false
    @Volatile private var topics = emptyMap<String, Pair<String, Long>>()
    @Volatile private var inboxes = emptyMap<String, String>()
    /** Whether a server lives here. */
    @Volatile private var hosts = false
    /** Addresses we use on a single server, and which one. */
    @Volatile private var ownInboxes = emptyMap<String, String>()

    private val _online = MutableStateFlow<Map<String, Map<String, Long>>>(emptyMap())
    /** serverId -> member -> when their presence runs out. */
    val online: StateFlow<Map<String, Map<String, Long>>> = _online

    private val _nextBotRun = MutableStateFlow<Long?>(null)
    /** When a bot on a server we host has to speak next. */
    val nextBotRun: StateFlow<Long?> = _nextBotRun

    /** Who we are on this server: ourselves, or somebody only this server knows. */
    private fun keysOf(l: Live): LocalKeys =
        if (!l.row.ownKeys) self.keys else l.own ?: ServerCrypto.ownKeys(self.keys.signPrivate, l.id).also { l.own = it }

    private val Live.me: String get() = keysOf(this).identity.sign
    /** We keep it going for a host that is away. */
    private val Live.stands: Boolean get() = row.standIn != null && row.status == ACTIVE && row.standIn == me
    private val Live.myName: String get() = row.myName ?: self.name

    private class Live(var row: ServerEntity) {
        var state: ServerStateW? = row.stateJson?.let { json(ServerStateW.serializer(), it) }
        var secrets: ServerSecretsW? = row.secretsJson?.let { json(ServerSecretsW.serializer(), it) }
        var private: HostPrivateW = row.privateJson?.let { json(HostPrivateW.serializer(), it) } ?: HostPrivateW()
        /** epoch -> keys. The two newest are kept so nothing sent around a rotation is lost. */
        val keys = sortedMapOf<Long, KeysW>()
        /** Hosting and done checking that nobody else is. Only then do we answer requests. */
        var serving = false
        var servingSince = 0L
        var lastSyncAsked = 0L
        var lastProbe = 0L
        /** A sync is on its way; asking again now would only download everything twice. */
        var syncOpen = false
        var syncQueued = false
        /** When the last piece of history was stored; checks wait until the stream has gone quiet. */
        var lastLogAt = 0L
        var lastCount = 0L
        var lastBeatSent = 0L
        var syncRound = 0
        /** After a change of host: the highest seq per room we had from the previous one. */
        var reconcile: Map<String, Long>? = null
        val gapJobs = mutableMapOf<String, Job>()
        val opTimes = mutableMapOf<String, ArrayDeque<Long>>()
        var lastKitAt = 0L
        var backlog = mutableListOf<Pair<OpenedFrame, UpW>>()
        var backlogJob: Job? = null
        /** Rule -> the time it was last looked at for, so a rule is settled once per time. */
        val botSlots = mutableMapOf<String, Long>()
        /** Rule -> when it last made the bot speak because of somebody. */
        val botSpoke = mutableMapOf<String, Long>()
        val botPosts = ArrayDeque<Long>()
        /** Member -> when bots last changed their roles. Every change may mean new keys for everybody. */
        val botRoles = mutableMapOf<String, ArrayDeque<Long>>()
        var own: LocalKeys? = null
        /** When its host said that it goes off. What was sent before that is no sign of life. */
        var offAt = 0L
        /** When the next bomb in one of the rooms goes off. */
        var nextEnd: Long? = null
        /** Points per member while we host, and what of it hasn't been published. */
        var scores: MutableMap<String, Long>? = null
        var scoresDirty = false
        var scoresAt = 0L
        val scored = mutableMapOf<String, Long>()
        /** Room -> member -> last sign of them sitting there. */
        val voices = mutableMapOf<String, MutableMap<String, Long>>()
        var voicesAt = 0L
        /** Whether the stand-in was asked for what we lack since we are connected, and how often in a row. */
        var asked = false
        var askRound = 0
        /** Room -> how far the stand-in's copy of the log was looked through. */
        val reach = mutableMapOf<String, Long>()
        /** Member -> when we last sent them our copy. */
        val served = mutableMapOf<String, Long>()
        /** When somebody was last announced as the stand-in. */
        var calledAt = 0L
        var filing: Job? = null

        val id get() = row.id
        val epochKeys: KeysW? get() = keys[row.epoch]
    }

    // ───────────────────────── lifecycle ─────────────────────────

    fun start() {
        if (jobs.isNotEmpty()) return
        jobs = listOf(
            scope.launch { net.events.collect { ev -> guard("event") { onEvent(ev) } } },
            scope.launch { net.connected.collect { up -> connectedSince = if (up) clock.now() else 0L; if (up) guard("connect") { onConnected() } } },
            scope.launch { for (job in bulk) { guard("bulk") { job() }; delay(timing.bulkGap) } },
            scope.launch {
                guard("load") { mutex.withLock { load() } }
                updateSubscriptions()
                if (net.connected.value) guard("connect") { onConnected() }
                while (isActive) {
                    // Wakes early when a bot is due, so nine o'clock means nine o'clock.
                    val pause = if (foreground || hosts) timing.tick else timing.tick * 4
                    val due = _nextBotRun.value?.let { it - clock.now() + 20 } ?: pause
                    delay(due.coerceIn(20, pause))
                    guard("tick") { tick() }
                }
            },
        )
    }

    fun stop() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        live.values.forEach { l -> l.gapJobs.values.forEach { it.cancel() }; l.backlogJob?.cancel(); l.serving = false }
        live.clear()
        connectedSince = 0L
        _nextBotRun.value = null
        // The next start subscribes again, from where we are by then.
        topics = emptyMap()
        inboxes = emptyMap()
        ownInboxes = emptyMap()
    }

    private suspend fun guard(what: String, block: suspend () -> Unit) {
        try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { trace { "server $what failed: $e" } }
    }

    private suspend fun load() {
        if (!self.ready) return
        dao.all().forEach { row -> if (row.id !in live) live[row.id] = Live(row).also { loadKeys(it); it.nextEnd = messages.nextEndIn(it.id) } }
    }

    private suspend fun loadKeys(l: Live) {
        l.keys.clear()
        dao.keys(l.id).groupBy { it.epoch }.forEach { (epoch, ks) ->
            val main = ks.firstOrNull { it.roomId.isEmpty() } ?: return@forEach
            l.keys[epoch] = KeysW(epoch, main.keyBytes, ks.filter { it.roomId.isNotEmpty() }.associate { it.roomId to it.keyBytes })
        }
    }

    private suspend fun server(id: String): Live {
        live[id]?.let { return it }
        return dao.get(id)?.let { Live(it).also { l -> loadKeys(l); l.nextEnd = messages.nextEndIn(l.id); live[id] = l } } ?: throw FetchException("Server not found")
    }

    private suspend fun onConnected() {
        val ids = mutex.withLock { load(); live.values.forEach { it.asked = false; it.askRound = 0 }; live.values.filter { it.row.status == ACTIVE }.map { it.id } }
        updateSubscriptions()
        ids.forEach { id ->
            val hosting = mutex.withLock { live[id]?.row?.hosting == true && live[id]?.serving == false }
            if (hosting) scope.launch { guard("resume") { resumeHosting(id) } }
            else scope.launch { delay(timing.settle); guard("sync") { requestSync(id, probe = true) } }
        }
        if (foreground) announce(true)
    }

    /** Back from a restart: somebody may have taken over, so listen before speaking. */
    private suspend fun resumeHosting(id: String) {
        locked { memberCast(server(id), ServerCast.Probe) }
        delay(timing.check)
        locked {
            val l = server(id)
            if (l.row.hosting && !l.serving) beginServing(l)
        }
        updateSubscriptions()
    }

    private suspend fun Out.beginServing(l: Live) {
        l.serving = true
        l.servingSince = clock.now()
        save(l) { copy(hosting = true, activeHost = l.me) }
        // Tells everybody that this phone understands what 1.0 didn't.
        l.state?.takeIf { it.features != ServerRules.FEATURES }?.let { s ->
            commit(l, s, ServerRules.Outcome(s.copy(features = ServerRules.FEATURES, version = s.version + 1), l.private))
        }
        trace { "hosting ${l.id.take(6)} term=${l.row.term}" }
        after += { updateSubscriptions() }
        beat(l)
        fileWaiting(l)
    }

    /** Looks for due bots right now: the phone's alarm calls this when it slept through the timer. */
    suspend fun wake() = guard("wake") { tick() }

    private suspend fun tick() {
        val now = clock.now()
        locked {
            live.values.filter { it.row.status == ACTIVE }.forEach { l ->
                if (l.serving && now - l.lastBeatSent >= timing.beat) beat(l)
                if (l.serving) { runTimedBots(l, now); countVoices(l, now); publishScores(l, now) }
                blowUp(l, now)
                keepStanding(l, now)
                val since = connectedSince
                val silent = !l.row.hosting && !(l.row.paused && owns(l)) && l.secrets != null && since > 0 &&
                    now - maxOf(l.row.lastBeat, since) >= timing.takeover
                if (silent && mayHost(l)) {
                    trace { "taking over ${l.id.take(6)}" }
                    save(l) { copy(term = term + 1, hosting = true) }
                    beginServing(l)
                    val s = l.state
                    if (s != null) notice(l, "${s.member(l.me)?.name ?: l.myName}'s device is hosting now", "HOST")
                }
                // A sync nobody answered is asked for again as long as the host is around.
                val lost = l.syncOpen && now - maxOf(l.lastSyncAsked, l.lastLogAt) >= timing.settle * 10 && now - l.row.lastBeat < timing.beat * 2
                if (!l.row.hosting && (lost || now - l.lastSyncAsked >= timing.resync)) after += { requestSync(l.id) }
            }
        }
        _online.update { all -> all.mapValues { (_, m) -> m.filterValues { it > now } } }
    }

    private fun planBots() {
        val now = clock.now()
        _nextBotRun.value = live.values.filter { it.serving && it.row.status == ACTIVE }.flatMap { it.private.bots }.flatMap { it.rules }
            .filter { it.enabled }.mapNotNull { BotClock.next(it.on, it.since, now) }
            .plus(live.values.filter { it.serving && it.row.status == ACTIVE }.mapNotNull { it.nextEnd }).minOrNull()
    }

    private fun mayHost(l: Live): Boolean {
        val s = l.state ?: return false
        return s.owner == l.me && l.secrets?.sign != null || s.backup == l.me && s.backupCert != null
    }

    private fun owns(l: Live) = l.secrets?.sign != null && l.state?.owner == l.me

    /**
     * Turns our own server off, or on again. While it is off nothing of it runs here: no beats, no bots, no answers.
     * What members send waits on the relays and in their outboxes. A backup host takes over right away.
     */
    suspend fun pause(id: String, off: Boolean) {
        locked {
            val l = server(id)
            if (l.row.status != ACTIVE || !owns(l)) throw FetchException("Only the owner can do that")
            if (l.row.paused == off) return@locked
            if (off) {
                if (l.row.hosting) cast(l, beatOf(l, off = true))
                l.serving = false
                l.offAt = clock.now()
                save(l) { copy(turnedOff = true, hosting = false, lastBeat = if (hosting) 0 else lastBeat) }
                after += { updateSubscriptions() }
            } else {
                // With the backup at work we catch up first and then ask for the wheel. Otherwise it goes on like after a
                // restart: somebody may have taken over without us hearing it. Offline both wait for the connection.
                val taken = l.row.activeHost != null && l.row.activeHost != l.me
                save(l) { copy(turnedOff = false, hosting = !taken) }
                if (net.connected.value) after += { if (taken) requestSync(id, probe = true) else scope.launch { guard("resume") { resumeHosting(id) } } }
            }
        }
    }

    fun setForeground(on: Boolean) { foreground = on }

    /** Presence for everyone on our servers; relays don't keep it. */
    suspend fun announce(on: Boolean) = locked {
        live.values.filter { it.row.status == ACTIVE }.forEach { memberCast(it, ServerCast.Here(on)) }
    }

    /** Opening a server: make sure it is fresh. */
    suspend fun refresh(id: String) {
        val stale = mutex.withLock { live[id]?.let { it.row.status == ACTIVE && !it.row.hosting && clock.now() - it.lastSyncAsked > 60_000 } == true }
        if (stale) requestSync(id, probe = true)
    }

    // ───────────────────────── output ─────────────────────────

    /** Work collected under the lock and done after it: publishing never blocks state. */
    private inner class Out {
        val events = mutableListOf<Triple<NostrEvent, String?, Boolean>>()
        val after = mutableListOf<suspend () -> Unit>()

        /** Member to host. */
        suspend fun up(l: Live, up: UpW, track: Boolean = true) {
            val to = l.state?.identity ?: IdentityW(l.id, l.row.dhKey, l.row.inboxKey)
            chunks(l.id, WireJson.encodeToString(UpW.serializer(), up)).forEach { f ->
                events += Triple(net.wrap(keysOf(l), Transport.Target(l.id, to.dh, to.inbox), f, up.id.takeIf { track }, track), up.id.takeIf { track }, track)
            }
        }

        /** Host to one member. Bulk pieces go through the paced queue and aren't kept in the outbox. */
        suspend fun down(l: Live, to: IdentityW, d: ServerDown, id: String? = null, inBulk: Boolean = false, keys: LocalKeys = hostKeys(l)) {
            chunks(l.id, WireJson.encodeToString(ServerDown.serializer(), d)).forEach { f ->
                val target = Transport.Target(to.sign, to.dh, to.inbox)
                if (inBulk) bulk.trySend { net.publish(net.wrap(keys, target, f, null, false), null, false) }
                else events += Triple(net.wrap(keys, target, f, id, id != null), id, id != null)
            }
        }

        private fun chunks(serverId: String, text: String) = Chunks.split(text.toByteArray(), Chunks.DIRECT_SIZE)
            .map { Frame.ServerChunk(serverId, it.transfer, it.index, it.total, it.data) }

        /** Host to everyone. */
        fun cast(l: Live, c: ServerCast, stored: Boolean = true) {
            val k = hostKeys(l)
            publishCast(l, k.signPrivate, k.identity.sign, c, stored)
        }

        /** Typing, presence and probes, signed by ourselves and never stored. What was written without a host is [stored]. */
        fun memberCast(l: Live, c: ServerCast, stored: Boolean = false) = publishCast(l, keysOf(l).signPrivate, l.me, c, stored)

        private fun publishCast(l: Live, sign: ByteArray, from: String, c: ServerCast, stored: Boolean) {
            val key = l.epochKeys?.serverKey ?: return
            val now = clock.now()
            val at = now / 1000 - if (stored) Rand.int(Transport.JITTER_SECONDS) else 0
            ServerCrypto.sealCast(l.id, key, sign, from, l.row.term, now, c).forEach { content ->
                val ev = NostrEvent.sign(Schnorr.generatePrivateKey(), at, if (stored) NostrEvent.KIND_WRAP else KIND_EPHEMERAL, listOf(listOf("p", ServerCrypto.topic(key))), content)
                events += Triple(ev, null, false)
            }
        }
    }

    private suspend fun <T> locked(block: suspend Out.() -> T): T {
        val out = Out()
        val result = mutex.withLock { out.block().also { planBots(); hosts = live.values.any { it.row.hosting || it.stands } } }
        out.events.forEach { (ev, id, tracked) -> scope.launch { guard("publish") { net.publish(ev, id, tracked) } } }
        out.after.forEach { guard("after") { it() } }
        return result
    }

    /** The owner's phone speaks as the server itself, a backup as its certified self. */
    private fun hostKeys(l: Live): LocalKeys {
        val secrets = l.secrets ?: error("Not a host")
        val root = secrets.sign ?: return keysOf(l)
        return ServerCrypto.localKeys(ServerCrypto.identityOf(l.id, secrets.current), root, secrets.current)
    }

    private suspend fun save(l: Live, change: ServerEntity.() -> ServerEntity = { this }) {
        l.row = l.row.change()
        dao.upsert(l.row)
    }

    private suspend fun saveKeys(l: Live, k: KeysW) {
        l.keys[k.epoch] = k
        val now = clock.now()
        dao.putKeys(listOf(ServerKeyEntity(l.id, k.epoch, "", k.serverKey, now)) + k.roomKeys.map { (r, b) -> ServerKeyEntity(l.id, k.epoch, r, b, now) })
        val oldest = l.row.epoch.coerceAtLeast(k.epoch) - 1
        l.keys.keys.filter { it < oldest }.forEach { l.keys.remove(it) }
        dao.dropKeysBefore(l.id, oldest)
    }

    /** One at a time, or an older picture could overwrite a newer one. */
    private suspend fun updateSubscriptions() = subscriptionLock.withLock {
        data class Sub(val topics: Map<String, Pair<String, Long>>, val since: Long, val inboxes: Map<String, String>, val inboxSince: Long, val own: Map<String, String>, val ownSince: Long)
        val now = clock.now()
        val sub = mutex.withLock {
            val active = live.values.filter { it.row.status == ACTIVE }
            val serving = active.filter { it.serving && it.secrets != null }
            val own = live.values.filter { it.row.ownKeys && it.row.status in setOf(ACTIVE, PENDING) }
            Sub(
                active.flatMap { l -> l.keys.values.map { ServerCrypto.topic(it.serverKey) to (l.id to it.epoch) } }.toMap(),
                (active.minOfOrNull { it.row.syncedAt.takeIf { t -> t > 0 } ?: it.row.joinedAt } ?: now) / 1000 - 3600,
                serving.flatMap { l -> (listOf(l.secrets!!.current) + l.secrets!!.previous).map { ServerCrypto.identityOf(l.id, it).inbox to l.id } }.toMap(),
                // The outbox re-publishes for up to 14 days, so two days back is plenty after a short absence.
                (serving.minOfOrNull { it.row.syncedAt.takeIf { t -> t > 0 } ?: it.row.joinedAt } ?: now) / 1000 - 2 * 86_400,
                own.associate { keysOf(it).identity.inbox to it.id },
                (own.minOfOrNull { it.row.syncedAt.takeIf { t -> t > 0 } ?: it.row.joinedAt } ?: now) / 1000 - 2 * 86_400,
            )
        }
        val topicsChanged = sub.topics.keys != topics.keys
        val inboxesChanged = sub.inboxes.keys != inboxes.keys
        val ownChanged = sub.own.keys != ownInboxes.keys
        topics = sub.topics
        inboxes = sub.inboxes
        ownInboxes = sub.own
        if (topicsChanged) {
            if (sub.topics.isEmpty()) net.unsubscribe(SUB_TOPICS)
            else net.subscribe(SUB_TOPICS, listOf(Filter(kinds = listOf(NostrEvent.KIND_WRAP, KIND_EPHEMERAL), pTags = sub.topics.keys.toList(), since = sub.since)))
        }
        if (inboxesChanged) {
            if (sub.inboxes.isEmpty()) net.unsubscribe(SUB_INBOX)
            else net.subscribe(SUB_INBOX, listOf(Filter(kinds = listOf(NostrEvent.KIND_WRAP), pTags = sub.inboxes.keys.toList(), since = sub.inboxSince)))
        }
        if (ownChanged) {
            if (sub.own.isEmpty()) net.unsubscribe(SUB_OWN)
            else net.subscribe(SUB_OWN, listOf(Filter(kinds = listOf(NostrEvent.KIND_WRAP, KIND_EPHEMERAL), pTags = sub.own.keys.toList(), since = sub.ownSince)))
        }
    }

    // ───────────────────────── input ─────────────────────────

    private suspend fun onEvent(ev: NostrEvent) {
        val p = ev.tag("p") ?: return
        val topic = topics[p]
        val inbox = inboxes[p]
        val own = ownInboxes[p]
        if (topic == null && inbox == null && own == null) return
        if (ev.kind != KIND_EPHEMERAL && seen.markProcessed(ProcessedEventEntity(ev.id, clock.now())) == -1L) return
        if (topic != null) onCastEvent(topic.first, topic.second, ev) else if (inbox != null) onInboxEvent(inbox, ev) else onOwnEvent(own!!, ev)
    }

    /** Post for whoever we are on one server. */
    private suspend fun onOwnEvent(serverId: String, ev: NostrEvent) {
        val keys = mutex.withLock { live[serverId]?.takeIf { it.row.ownKeys }?.let(::keysOf) } ?: return
        val opened = runCatching { Envelope.open(keys, ev.content) }.getOrNull() ?: return
        when (val f = opened.frame) {
            is Frame.ServerChunk -> if (f.server == serverId) onFrame(opened.from, f)
            is Frame.Call, is Frame.Peer -> hooks.direct(opened.from, f)
            else -> Unit
        }
    }

    private suspend fun onCastEvent(serverId: String, epoch: Long, ev: NostrEvent) {
        val key = mutex.withLock { live[serverId]?.keys?.get(epoch)?.serverKey } ?: return
        val chunk = ServerCrypto.openCastChunk(serverId, key, ev.content) ?: return
        val whole = reassembler.add("c$serverId", chunk) ?: return
        val (frame, cast) = ServerCrypto.openCast(serverId, whole) ?: return
        locked { onCast(server(serverId), epoch, frame, cast) }
    }

    private suspend fun Out.onCast(l: Live, epoch: Long, f: CastFrame, cast: ServerCast) {
        val s = l.state ?: return
        if (l.row.status != ACTIVE) return
        when (cast) {
            is ServerCast.Typing, is ServerCast.Here, is ServerCast.Voice, ServerCast.Probe -> return onMemberCast(l, s, f, cast)
            is ServerCast.Stand, is ServerCast.Loose, is ServerCast.SealedLoose, is ServerCast.Took -> return onStandCast(l, s, epoch, f, cast)
            else -> Unit
        }
        if (!ServerCrypto.isHost(s, f.from)) return
        if (f.term < l.row.term) return
        if (l.row.hosting && f.term == l.row.term) return // our own echo
        if (l.row.paused && owns(l) && f.from == l.id) return // from before we turned it off
        val beat = cast as? ServerCast.Beat
        if (beat?.off == true) { if (f.at >= l.row.lastBeat) { l.offAt = f.at; save(l) { copy(term = f.term, lastBeat = 0, turnedOff = true) } }; return }
        noteHost(l, f.term, beat?.host, f.at)
        when (cast) {
            is ServerCast.Log -> receive(l, cast.room, cast.entries)
            is ServerCast.SealedLog -> {
                val key = l.keys[epoch]?.roomKeys?.get(cast.room) ?: return
                val plain = ServerCrypto.openForRoom(key, cast.room, cast.data) ?: return
                receive(l, cast.room, WireJson.decodeFromString(ListSerializer(LogEntryW.serializer()), plain.decodeToString()))
            }
            is ServerCast.State -> adoptState(l, cast.state, f.from)
            is ServerCast.Beat -> {
                cast.heads.forEach { (room, head) -> if (head > dao.head(l.id, room)) checkGaps(l, room, head) }
                if (cast.stateVersion > s.version) after += { requestSync(l.id) }
            }
            else -> Unit
        }
    }

    private suspend fun Out.onMemberCast(l: Live, s: ServerStateW, f: CastFrame, cast: ServerCast) {
        if (f.from == l.me) return
        val m = s.member(f.from) ?: return
        val now = clock.now()
        if (now - f.at > 5 * 60_000) return
        when (cast) {
            is ServerCast.Typing -> if (ServerRules.canView(s, l.me, cast.room)) hooks.typing(roomConversation(l.id, cast.room), m.name, cast.active)
            is ServerCast.Here -> _online.update { all ->
                val server = all[l.id].orEmpty()
                all + (l.id to if (cast.online) server + (m.id to now + MessagingEngine.PRESENCE_TTL) else server - m.id)
            }
            is ServerCast.Voice -> if (ServerRules.canView(s, m.id, cast.room)) {
                val identity = m.identity
                heard(l, cast.room, m.id, cast.inside)
                after += { hooks.voice(roomConversation(l.id, cast.room), identity, cast.tag, cast.inside) }
            }
            ServerCast.Probe -> {
                if (l.serving && now - l.lastBeatSent > 2_000) beat(l)
                if (l.stands && now - l.lastBeatSent > 2_000) sayStanding(l)
                after += { hooks.voiceProbe(l.id) }
                if (foreground) after += { scope.launch { delay(500L + Rand.int(2_500)); announceTo(l.id) } }
            }
            else -> Unit
        }
    }

    private suspend fun announceTo(id: String) = guard("announce") { locked { live[id]?.let { memberCast(it, ServerCast.Here(true)) } } }

    /** Keeps track of who hosts. A higher term means somebody took over: a host that hears it steps down. */
    private suspend fun Out.noteHost(l: Live, term: Long, host: String?, at: Long) {
        val changed = term > l.row.term
        if (changed && l.row.hosting) {
            trace { "stepping down from ${l.id.take(6)}: term $term > ${l.row.term}" }
            l.serving = false
            after += { updateSubscriptions() }
        }
        if (changed) {
            l.reconcile = dao.loggedRooms(l.id).associateWith { dao.head(l.id, it) }
            after += { requestSync(l.id) }
        }
        save(l) {
            copy(
                term = term, lastBeat = if (at <= l.offAt && !changed) lastBeat else maxOf(lastBeat, minOf(at, clock.now())), hosting = hosting && !changed,
                turnedOff = paused && (owns(l) || at <= l.offAt && !changed),
                activeHost = host ?: activeHost.takeIf { !changed },
            )
        }
        stepAside(l)
    }

    /** A frame from the host to us, handed over by the messaging engine from our own inbox. */
    suspend fun onFrame(from: IdentityW, f: Frame.ServerChunk) {
        val whole = reassembler.add("d${from.sign}", Chunk(f.transfer, f.index, f.total, f.data)) ?: return
        val d = runCatching { WireJson.decodeFromString(ServerDown.serializer(), whole.decodeToString()) }.getOrNull() ?: return
        trace { "server down ${d::class.simpleName} ${f.server.take(6)}" }
        mutex.withLock { load() }
        locked {
            val l = live[f.server] ?: return@locked
            val trusted = from.sign == l.id || l.state?.let { ServerCrypto.isHost(it, from.sign) } == true ||
                (d is ServerDown.Welcome && d.state.id == l.id && ServerCrypto.isHost(d.state, from.sign)) ||
                (d is ServerDown.JoinDenied && ServerCrypto.certified(l.id, from.sign, d.cert))
            if (trusted) onDown(l, from, d)
            else if (l.row.status == ACTIVE) l.state?.member(from.sign)?.let { onPeer(l, it, d) }
        }
    }

    private suspend fun Out.onDown(l: Live, from: IdentityW, d: ServerDown) {
        when (d) {
            is ServerDown.Welcome -> {
                if (l.row.status == ACTIVE || d.state.id != l.id || d.state.member(l.me) == null) return
                net.ack(listOf(joinOp(l.id)), l.id)
                save(l) { copy(status = ACTIVE, joinedAt = d.state.member(l.me)?.joinedAt ?: clock.now(), note = null, inviteCode = null, term = d.term, activeHost = d.host, lastBeat = clock.now(), epoch = d.keys.epoch) }
                saveKeys(l, d.keys)
                adoptState(l, d.state, from.sign)
                hooks.news(l.row, "You're in. Downloading the server…")
                after += { updateSubscriptions(); publishPictures(l.id); requestSync(l.id); announceTo(l.id) }
            }
            is ServerDown.JoinDenied -> if (l.row.status == PENDING) {
                net.ack(listOf(joinOp(l.id)), l.id)
                save(l) { copy(status = DENIED, note = d.reason) }
                hooks.news(l.row, d.reason)
            }
            is ServerDown.Keys -> {
                if (l.row.status != ACTIVE || d.keys.epoch < l.row.epoch || d.term < l.row.term) return
                val fresh = d.keys.epoch > l.row.epoch
                noteHost(l, d.term, d.host, clock.now())
                save(l) { copy(epoch = d.keys.epoch) }
                saveKeys(l, d.keys)
                adoptState(l, d.state, from.sign)
                if (fresh) after += { updateSubscriptions() }
                after += { requestSync(l.id) }
            }
            is ServerDown.Log -> receive(l, d.room, d.entries)
            is ServerDown.SyncDone -> {
                if (l.row.hosting) return
                val at = clock.now()
                save(l) { copy(lastBeat = maxOf(lastBeat, at), turnedOff = paused && owns(l)) }
                stepAside(l)
                scope.launch { delay(timing.settle); guard("verify") { verify(l.id, d, at) } }
            }
            is ServerDown.BucketHashes -> compareBuckets(l, d)
            is ServerDown.Rejected -> rejected(l, d.op, d.reason)
            is ServerDown.Removed -> {
                if (l.row.status != ACTIVE) return
                save(l) { copy(status = REMOVED, note = d.reason, hosting = false, secretsJson = null, privateJson = null, stateJson = null) }
                l.state = null; l.secrets = null; l.serving = false; l.private = HostPrivateW(); l.keys.clear()
                dao.dropKeys(l.id); dao.dropAllWaiting(l.id)
                conversations.closeServer(l.id)
                if (d.reason.isNotEmpty()) hooks.news(l.row, d.reason)
                after += { updateSubscriptions() }
            }
            is ServerDown.Admin -> if (!l.row.hosting) {
                // The backup host gets the full picture in its kit; this shortened one must never replace it.
                if (l.state?.backup == l.me) return
                val before = l.private.requests.map { it.id }.toSet()
                val data = d.data.copy(handled = l.private.handled)
                l.private = data
                save(l) { copy(privateJson = WireJson.encodeToString(HostPrivateW.serializer(), data)) }
                d.data.requests.filter { it.id !in before }.forEach { hooks.joinRequest(l.row, it.name) }
            }
            is ServerDown.Kit -> onKit(l, d)
            is ServerDown.Want, is ServerDown.Loose -> Unit // between members
        }
    }

    private suspend fun Out.onKit(l: Live, d: ServerDown.Kit) {
        if (d.term < l.row.term || l.row.status != ACTIVE) return
        val root = l.secrets?.sign
        if (!d.handover && (root != null || l.row.hosting)) return
        if (d.handover && root == null) return
        if (d.at < l.lastKitAt) return
        l.lastKitAt = d.at
        val secrets = d.secrets.copy(sign = root)
        l.secrets = secrets
        val asked = l.private.requests.map { it.id }.toSet()
        l.private = d.private
        if (!d.handover && ServerRules.can(d.state, l.me, Perm.APPROVE)) d.private.requests.filter { it.id !in asked }.forEach { hooks.joinRequest(l.row, it.name) }
        save(l) {
            copy(
                secretsJson = WireJson.encodeToString(ServerSecretsW.serializer(), secrets),
                privateJson = WireJson.encodeToString(HostPrivateW.serializer(), d.private),
                epoch = maxOf(epoch, d.keys.epoch), term = d.term,
            )
        }
        saveKeys(l, d.keys)
        adoptState(l, ServerRules.stateFor(d.state, d.keys.roomKeys), l.id, force = d.handover)
        if (d.handover) {
            d.tail.forEach { (room, entries) -> receive(l, room, entries) }
            l.reconcile = null
            // Turned off while it was on its way back. The backup goes on.
            if (!l.row.paused) beginServing(l)
        }
    }

    // ───────────────────────── member: state and log ─────────────────────────

    private suspend fun Out.adoptState(l: Live, wire: ServerStateW, from: String, force: Boolean = false) {
        val old = l.state
        if (wire.id != l.id) return
        // The same version again still matters: it may have come with keys to more rooms.
        if (old != null && !force && wire.version < old.version) return
        // A backup may run the server but never hand it to somebody else.
        if (old != null && from != l.id && (wire.owner != old.owner || wire.backup !in setOf(null, old.backup))) return
        val s = ServerRules.openState(wire, l.epochKeys?.roomKeys.orEmpty())
        if (s.member(l.me) == null) return
        l.state = s
        save(l) {
            copy(
                name = s.name, dhKey = s.identity.dh, inboxKey = s.identity.inbox, stateJson = WireJson.encodeToString(ServerStateW.serializer(), s),
                // No longer the backup: forget what only a host may hold.
                secretsJson = secretsJson.takeIf { s.owner == l.me || s.backup == l.me },
            )
        }
        if (l.row.secretsJson == null) { l.secrets = null; if (l.row.hosting) { l.serving = false; save(l) { copy(hosting = false) } } }
        syncRooms(l, s)
        if (s.backupInvited == l.me && old?.backupInvited != l.me) hooks.news(l.row, "${s.member(s.owner)?.name ?: "The owner"} asks your device to be the backup host")
    }

    /** One conversation per room we can see. Rooms we lost disappear with their history. */
    private suspend fun syncRooms(l: Live, s: ServerStateW) {
        val visible = s.rooms.filter { ServerRules.canView(s, l.me, it.id) }
        val existing = conversations.ofServer(l.id).associateBy { it.id }
        val now = clock.now()
        visible.forEach { r ->
            val id = roomConversation(l.id, r.id)
            val c = existing[id]
            if (c == null) {
                conversations.upsert(ConversationEntity(id = id, type = ConversationType.ROOM.name, title = r.name, avatar = null, peerId = null, lastMessageAt = now, serverId = l.id))
            } else if (c.title != r.name || c.left) {
                conversations.upsert(c.copy(title = r.name, left = false))
            }
        }
        val keep = visible.map { roomConversation(l.id, it.id) }.toSet()
        existing.keys.filter { it !in keep }.forEach { id ->
            messages.clear(id)
            conversations.delete(id)
            dao.dropRoomLog(l.id, id.substringAfterLast(':')); dao.dropRoomWaiting(l.id, id.substringAfterLast(':'))
        }
    }

    private suspend fun Out.receive(l: Live, room: String, entries: List<LogEntryW>) {
        val s = l.state ?: return
        if (!ServerRules.canView(s, l.me, room)) return
        db.withTransaction { entries.sortedBy { it.seq }.forEach { store(l, room, it) } }
        l.lastLogAt = clock.now()
        val head = entries.maxOfOrNull { it.seq } ?: return
        checkGaps(l, room, head)
    }

    /** Schedules a look for holes a moment later: relays deliver out of order all the time. */
    private suspend fun Out.checkGaps(l: Live, room: String, head: Long) {
        if (l.row.hosting || dao.countUpTo(l.id, room, head) >= head) return
        if (l.gapJobs[room]?.isActive == true) return
        l.gapJobs[room] = scope.launch {
            delay(timing.gap)
            quiet(l)
            guard("gap") { locked { fetchMissing(server(l.id), room, head) } }
        }
    }

    /** Waits until no history has arrived for a while: what is still on its way isn't missing. */
    private suspend fun quiet(l: Live) {
        val end = clock.now() + timing.settle * 100
        while (clock.now() < end) {
            val rest = l.lastLogAt + timing.settle - clock.now()
            if (rest <= 0) return
            delay(rest)
        }
    }

    private suspend fun Out.fetchMissing(l: Live, room: String, head: Long): Boolean {
        val missing = LogHash.missing(dao.seqs(l.id, room), maxOf(head, dao.head(l.id, room)))
        missing.take(8).forEach { r ->
            trace { "missing ${l.id.take(6)}/${room.take(6)} $r" }
            up(l, UpW(newId(), ServerOp.Fetch(room, r.first, r.last)), track = false)
        }
        return missing.isNotEmpty()
    }

    suspend fun requestSync(id: String, probe: Boolean = false) = locked {
        val l = live[id] ?: return@locked
        val s = l.state ?: return@locked
        if (l.row.status != ACTIVE || l.row.hosting) return@locked
        if (l.row.paused && owns(l) && s.backup == null) { if (probe) memberCast(l, ServerCast.Probe); return@locked } // no host to answer, a stand-in at most
        if (!probe && l.syncOpen && clock.now() - l.lastSyncAsked < timing.settle * 10) {
            l.syncQueued = true
            return@locked
        }
        l.syncOpen = true
        l.syncQueued = false
        l.lastSyncAsked = clock.now()
        if (probe) memberCast(l, ServerCast.Probe)
        val rooms = s.rooms.map { it.id }.filter { ServerRules.canView(s, l.me, it) } + ServerRules.ASSETS
        up(l, UpW(newId(), ServerOp.Sync(rooms.associateWith { dao.head(l.id, it) }, s.version, l.row.epoch)), track = false)
    }

    /**
     * The download is over; now prove it. Holes are fetched by range. If nothing is missing but the
     * root hash differs, bucket hashes tell which 256 entries to download again.
     */
    private suspend fun verify(id: String, d: ServerDown.SyncDone, answeredAt: Long) {
        var again = false
        live[id]?.let { quiet(it) }
        locked {
            val l = live[id] ?: return@locked
            if (l.row.status != ACTIVE || l.row.hosting) return@locked
            val s = l.state ?: return@locked
            l.syncOpen = false
            // Asked for while this one ran, for instance because the server changed meanwhile.
            if (l.syncQueued) again = true
            d.heads.forEach { (room, h) ->
                l.reconcile?.get(room)?.let { was -> for (seq in h.seq + 1..was) dao.logAt(l.id, room, seq)?.let { displaced(l, room, it) } }
                if (fetchMissing(l, room, h.seq)) again = true
                else if (h.root != null && h.root != LogHash.root(dao.hashes(l.id, room, h.seq))) {
                    trace { "hash mismatch in ${room.take(6)}" }
                    up(l, UpW(newId(), ServerOp.Buckets(room)), track = false)
                    again = true
                }
            }
            l.reconcile = null
            if (d.stateVersion > s.version) again = true
            // Rounds are only counted while nothing new comes in.
            val count = d.heads.entries.sumOf { (room, h) -> dao.countUpTo(l.id, room, h.seq).toLong() }
            if (count > l.lastCount) l.syncRound = 0
            l.lastCount = count
            if (!again) {
                l.syncRound = 0
                save(l) { copy(syncedAt = answeredAt) }
                forgetRefused(l)
                trace { "in sync ${id.take(6)}" }
                // The owner's phone holds everything again: ask for the wheel.
                if (owns(l) && !l.row.paused) up(l, UpW(newId(), ServerOp.TakeBack(d.heads.mapValues { it.value.seq })), track = false)
            } else if (l.syncRound++ >= MAX_ROUNDS) {
                l.syncRound = 0
                again = false
            }
        }
        if (again) { delay(timing.settle * 2); requestSync(id) }
    }

    private suspend fun Out.compareBuckets(l: Live, d: ServerDown.BucketHashes) {
        if (l.row.hosting) return
        val mine = LogHash.buckets(dao.hashes(l.id, d.room, d.head))
        d.hashes.forEachIndexed { i, h ->
            if (mine.getOrNull(i) != h) {
                val r = LogHash.range(i)
                up(l, UpW(newId(), ServerOp.Fetch(d.room, r.first, minOf(r.last, d.head))), track = false)
            }
        }
    }

    /** An entry the previous host accepted but the current one never saw. Ours is sent again, others' goes. */
    private suspend fun Out.displaced(l: Live, room: String, e: ServerLogEntity) {
        dao.dropLogAt(l.id, room, e.seq)
        if (dao.logByOp(l.id, e.opId) != null) return // it has its right place already
        val sig = e.signature
        if (e.author == l.me && sig != null && e.body.isNotEmpty()) {
            messages.setState(e.opId, DeliveryState.SENDING.name)
            up(l, UpW(e.opId, ServerOp.Post(room, e.body, sig)))
        } else if (e.target == null) {
            messages.deleteAll(listOf(e.opId))
        }
    }

    private suspend fun rejected(l: Live, opId: String, reason: String) {
        net.forget(listOf(opId))
        dao.dropWaiting(l.id, opId)
        messages.setState(opId, DeliveryState.FAILED.name)
        trace { "rejected by ${l.id.take(6)}: $reason" }
        hooks.error(reason)
    }

    // ───────────────────────── the log ─────────────────────────

    private fun LogEntryW.entity(l: Live, room: String) =
        ServerLogEntity(l.id, room, seq, opId, author, authorName, at, target, kills, body, signature, LogHash.entry(this))

    private fun ServerLogEntity.wire() = LogEntryW(seq, opId, author, authorName, at, target, kills, body, signature)

    /** Files an entry and brings messages up to date. The same code runs on the host and on members. */
    private suspend fun Out.store(l: Live, room: String, incoming: LogEntryW) {
        if (incoming.seq < 1 || !ServerCrypto.verifyEntry(l.id, room, incoming)) return
        val existing = dao.logAt(l.id, room, incoming.seq)
        if (existing != null && existing.opId == incoming.opId && (existing.hash == LogHash.entry(incoming) || existing.body.isEmpty())) return
        val subject = incoming.target ?: incoming.opId
        val related = dao.logTargeting(l.id, room, subject)
        // Deleted before it even got here: file it blank, like everybody else has it.
        val e = if (related.any { it.kills && it.seq > incoming.seq }) incoming.erase() else incoming
        if (existing != null && existing.opId != e.opId) displaced(l, room, existing)
        dao.putLog(e.entity(l, room))
        if (e.kills) {
            val doomed = related.filter { it.seq < e.seq } + listOfNotNull(e.target?.let { dao.logByOp(l.id, it) }?.takeIf { it.roomId == room && it.seq < e.seq })
            doomed.filter { it.body.isNotEmpty() }.forEach { dao.putLog(it.wire().erase().entity(l, room)) }
        }
        materialize(l, room, e)
    }

    private fun decode(body: String): Body? = body.takeIf { it.isNotEmpty() }?.let { runCatching { WireJson.decodeFromString(Body.serializer(), it) }.getOrNull() }

    private suspend fun Out.materialize(l: Live, room: String, e: LogEntryW) {
        val body = decode(e.body)
        if (e.author == l.me) net.ack(listOf(e.opId), l.id)
        dao.dropWaiting(l.id, e.opId)
        if (room == ServerRules.ASSETS) {
            val a = body as? Body.Asset ?: return
            val data = a.data
            if (data == null || data.isEmpty()) dao.dropAsset(l.id, a.key) else dao.putAsset(ServerAssetEntity(l.id, a.key, data, e.seq))
            return
        }
        val target = e.target
        if (target == null) {
            insert(l, room, e, body)
            dao.logTargeting(l.id, room, e.opId).forEach { apply(it.wire()) }
            dao.waitingAbout(l.id, room, e.opId).forEach { showWaiting(l, it) }
        } else if (body != null && messages.get(target) != null) {
            val later = dao.logTargeting(l.id, room, target)
            // Something newer about this message is already in: replay in order so the last word wins.
            if (later.any { it.seq > e.seq }) later.forEach { apply(it.wire()) } else apply(e)
        }
    }

    private suspend fun apply(e: LogEntryW) {
        val target = e.target ?: return
        when (val b = decode(e.body)) {
            is Body.Edit -> messages.edit(target, e.author, b.text.take(ServerRules.MAX_TEXT), e.at)
            is Body.Delete -> { messages.erase(target); reactions.deleteFor(listOf(target)); dao.clearVotes(target) }
            is Body.React -> if (b.remove) reactions.delete(target, e.author, b.emoji) else reactions.upsert(ReactionEntity(target, e.author, b.emoji, e.at))
            is Body.Vote -> { dao.clearVote(target, e.author); if (b.options.isNotEmpty()) dao.putVotes(b.options.map { PollVoteEntity(target, e.author, it) }) }
            is Body.Pin -> messages.setPinned(target, if (b.pinned) e.at else null)
            else -> Unit
        }
    }

    private suspend fun Out.insert(l: Live, room: String, e: LogEntryW, body: Body?) {
        val convId = roomConversation(l.id, room)
        val mine = e.author == l.me
        if (messages.get(e.opId) != null) {
            // Ours, on the host's clock from now on, even if a bot or moderator removed it before we heard back.
            if (e.seq > 0) { if (mine) messages.placed(e.opId, e.seq, e.at) else messages.filed(e.opId, e.seq, e.at) }
            if (body == null) messages.erase(e.opId)
            conversations.touch(convId, e.at)
            return
        }
        // Whatever was said before we came isn't news.
        val old = e.at < l.row.joinedAt
        val s = l.state
        val m = entity(e.opId, convId, e.author, e.authorName, mine, body, e.at, if (mine) DeliveryState.DELIVERED else DeliveryState.RECEIVED).copy(seq = e.seq, readAt = if (old || mine || body is Body.Notice) e.at else null)
        if (messages.insert(m) == -1L) return
        if (body is Body.Notice || body == null) return
        // From an older version, and meant to be gone by then.
        m.expiresAt?.let { until ->
            if (until <= clock.now()) { if (l.secrets == null) messages.end(m.id); return }
            l.nextEnd = minOf(l.nextEnd ?: Long.MAX_VALUE, until)
        }
        conversations.touch(convId, e.at)
        if (mine || old) return
        hooks.typing(convId, e.authorName, false)
        if (hooks.openConversation == convId) after += { hooks.markRead(convId) }
        else if (clock.now() - e.at < 86_400_000L) {
            val conv = conversations.get(convId) ?: return
            val wanted = when (l.row.notify) {
                "NONE" -> false
                "MENTIONS" -> mentionsMe(l, room, e, m.body)
                else -> true
            }
            if (wanted && !conv.muted && !packs.heard(body)) after += { hooks.message(l.row, convId, conv.title, e.authorName, previewOf(m.kind, m.body, m.fx, pack = body.packed).orEmpty(), m.threadRootId) }
        }
    }

    private val packs = PackNews()

    private fun mentionsMe(l: Live, room: String, e: LogEntryW, text: String): Boolean {
        val s = l.state ?: return false
        if (text.contains("@" + (s.member(l.me)?.name ?: l.myName), ignoreCase = true)) return true
        val r = s.room(room) ?: return false
        // A bot's right to do this was checked when its rule was saved.
        return text.contains("@everyone") && (s.bot(e.author) != null || ServerRules.canIn(s, e.author, r, Perm.MENTION_ALL))
    }

    private fun entity(id: String, convId: String, author: String, name: String, mine: Boolean, body: Body?, at: Long, state: DeliveryState): MessageEntity {
        val base = MessageEntity(
            id = id, conversationId = convId, senderId = author, mine = mine, kind = MessageKind.TEXT.name, body = "",
            createdAt = at, receivedAt = clock.now(), state = state.name, senderName = name,
        )
        val extra = body?.let { WireJson.encodeToString(Body.serializer(), it) }
        val m = when (body) {
            is Body.Text -> base.copy(body = body.text.take(ServerRules.MAX_TEXT), replyToId = body.replyTo, threadRootId = body.threadRoot, extraJson = extra.takeIf { body.title != null })
            is Body.Media -> base.copy(
                kind = kindOf(body).name,
                body = body.caption, replyToId = body.replyTo, threadRootId = body.threadRoot,
                attachmentJson = AttachmentJ(
                    mime = body.mime, size = body.size, durationMs = body.durationMs, width = body.width, height = body.height, remoteUrl = body.url,
                    sha256 = body.sha256, key = body.key?.b64(), waveform = body.waveform, caption = body.caption, pack = body.pack?.take(MAX_PACK),
                    localPath = body.inline?.let { hooks.saveMedia(id, body.mime, it) },
                ).encode(),
            )
            is Body.Poll -> base.copy(kind = MessageKind.POLL.name, body = body.question, extraJson = extra)
            is Body.Sticker -> base.copy(kind = MessageKind.STICKER.name, body = "", threadRootId = body.threadRoot, extraJson = extra)
            is Body.Notice -> base.copy(kind = MessageKind.SYSTEM.name, body = body.text, system = SystemEvent.entries.firstOrNull { it.name == body.event }?.name)
            else -> base.copy(deleted = true)
        }
        return m.effects(body)
    }

    // ───────────────────────── posting ─────────────────────────

    /** Shows our message at once and sends it to the host. Used for what the chat composer can't produce. */
    suspend fun post(conversationId: String, body: Body): String {
        val conv = conversations.get(conversationId)?.takeIf { !it.left } ?: throw FetchException("That room is gone")
        val id = newId()
        if (ServerRules.targetOf(body) == null) {
            val (who, name) = locked { parseRoom(conversationId)?.let { server(it.first) }?.let { it.me to it.myName } } ?: throw FetchException("That room is gone")
            messages.insert(entity(id, conversationId, who, name, true, body, clock.now(), DeliveryState.SENDING))
            conversations.touch(conv.id, clock.now())
        }
        submit(conversationId, id, body)
        return id
    }

    suspend fun submit(conversationId: String, opId: String, body: Body) {
        val (serverId, room) = parseRoom(conversationId) ?: return
        submitTo(serverId, room, opId, body)
    }

    private suspend fun submitTo(serverId: String, room: String, opId: String, body: Body) = locked {
        val l = server(serverId)
        if (l.row.status != ACTIVE) return@locked rejected(l, opId, "You're no longer on this server")
        val text = WireJson.encodeToString(Body.serializer(), body)
        val sig = ServerCrypto.signEntry(keysOf(l).signPrivate, l.id, room, opId, text)
        if (l.serving) {
            try { hostPost(l, l.me, opId, room, text, sig, clock.now()) } catch (e: Denied) { rejected(l, opId, e.message ?: "Not allowed") }
        } else {
            up(l, UpW(opId, ServerOp.Post(room, text, sig)))
            if (room == ServerRules.ASSETS) return@locked
            dao.putWaiting(waiting(l, room, opId, l.me, l.myName, clock.now(), body, text, sig))
            if (standing(l) != null) sayWaiting(l)
        }
    }

    suspend fun typing(conversationId: String, active: Boolean) {
        val (serverId, room) = parseRoom(conversationId) ?: return
        locked { live[serverId]?.takeIf { it.row.status == ACTIVE }?.let { memberCast(it, ServerCast.Typing(room, active)) } }
    }

    /** Tells a server that we sit in one of its voice rooms, or left it. */
    suspend fun voice(conversationId: String, tag: String, inside: Boolean) {
        val (serverId, room) = parseRoom(conversationId) ?: return
        locked { live[serverId]?.takeIf { it.row.status == ACTIVE }?.let { heard(it, room, it.me, inside); memberCast(it, ServerCast.Voice(room, tag, inside)) } }
    }

    /** Asks who is around: the host answers with a beat, members with their presence and voice rooms. */
    suspend fun probe(id: String) = locked {
        val l = live[id]?.takeIf { it.row.status == ACTIVE } ?: return@locked
        if (clock.now() - l.lastProbe < 20_000) return@locked
        l.lastProbe = clock.now()
        memberCast(l, ServerCast.Probe)
    }

    suspend fun state(serverId: String): ServerStateW? = mutex.withLock { live[serverId]?.takeIf { it.row.status == ACTIVE }?.state }

    suspend fun putAsset(serverId: String, key: String, data: ByteArray?) = submitTo(serverId, ServerRules.ASSETS, newId(), Body.Asset(key, data))

    /** Our picture, moving picture and look, as far as the server has something else. */
    private suspend fun publishPictures(serverId: String) {
        val there = dao.observeAssets(serverId).first().associate { it.assetKey to it.data }
        val l = mutex.withLock { server(serverId) }
        val me = l.me
        // Somebody hiding behind another name mustn't be given away by their picture.
        val hidden = l.row.ownKeys || l.row.myName != null
        val avatar = if (hidden) l.row.myAvatar else self.avatar
        mapOf("avatar:$me" to avatar, "look:$me" to self.look.takeUnless { hidden }, "motion:$me" to self.motion.takeUnless { hidden }).forEach { (key, data) ->
            val old = there[key]
            if (if (data == null) old != null else old == null || !old.contentEquals(data)) putAsset(serverId, key, data)
        }
    }

    suspend fun profileChanged() {
        val ids = mutex.withLock { load(); live.values.filter { it.row.status == ACTIVE }.map { it.id } }
        ids.forEach { id ->
            guard("profile") {
                val name = mutex.withLock { live[id]?.let { l -> l.myName.takeIf { n -> l.state?.member(l.me)?.name != n } } }
                if (name != null) admin(id, ServerOp.Rename(name))
                publishPictures(id)
            }
        }
    }

    /** Goes by another name and picture on one server from now on, or by our own again. The keys stay what they were. */
    suspend fun setMask(serverId: String, mask: Mask?) {
        locked { save(server(serverId)) { copy(myName = mask?.name ?: myName.takeIf { ownKeys }, myAvatar = mask?.avatar) } }
        val name = mutex.withLock { server(serverId).myName }
        admin(serverId, ServerOp.Rename(name))
        publishPictures(serverId)
    }

    /** Our keys on the server a room belongs to. */
    suspend fun keysIn(conversationId: String): LocalKeys? = mutex.withLock {
        parseRoom(conversationId)?.let { live[it.first] }?.let(::keysOf)
    }

    // ───────────────────────── administration ─────────────────────────

    suspend fun create(name: String, accent: Long, mask: Mask? = null): String {
        val id = locked {
            load()
            val secrets = ServerCrypto.newServer()
            val serverId = Ed25519.publicFrom(secrets.sign!!).toHex()
            val now = clock.now()
            val own = if (mask?.ownKeys == true) ServerCrypto.ownKeys(self.keys.signPrivate, serverId) else null
            val identity = (own ?: self.keys).identity
            val myName = mask?.name ?: self.name
            val state = try {
                ServerRules.create(ServerCrypto.identityOf(serverId, secrets.current), name, accent, MemberW(identity, myName, joinedAt = now), ::newId)
            } catch (e: Denied) { throw FetchException(e.message ?: "It needs a name") }
            val row = ServerEntity(
                id = serverId, name = state.name, dhKey = state.identity.dh, inboxKey = state.identity.inbox, status = ACTIVE,
                stateJson = WireJson.encodeToString(ServerStateW.serializer(), state), epoch = 1, term = 1, activeHost = identity.sign, hosting = true,
                ownKeys = own != null, myId = own?.identity?.sign, myName = mask?.name, myAvatar = mask?.avatar,
                secretsJson = WireJson.encodeToString(ServerSecretsW.serializer(), secrets), lastBeat = now, syncedAt = now, joinedAt = now,
            )
            dao.upsert(row)
            val l = Live(row).also { live[serverId] = it }
            saveKeys(l, KeysW(1, ServerCrypto.newKey()))
            syncRooms(l, state)
            l.serving = true
            l.servingSince = now
            notice(l, "$myName created ${state.name}", "GROUP_CREATED")
            after += { updateSubscriptions() }
            serverId
        }
        publishPictures(id)
        return id
    }

    /** Asks to join. The host sees a request and decides. */
    suspend fun join(code: String, mask: Mask? = null): String {
        val d = InviteCode.decode(code)
        return locked {
            load()
            val existing = dao.get(d.server.sign)
            if (existing?.status == ACTIVE) throw FetchException("You're already on ${existing.name}")
            if (existing?.hosting == true) throw FetchException("That's your own server")
            if (existing != null) purge(existing.id)
            val own = if (mask?.ownKeys == true) ServerCrypto.ownKeys(self.keys.signPrivate, d.server.sign) else null
            val row = ServerEntity(
                id = d.server.sign, name = "server ${d.server.sign.take(4)}", dhKey = d.server.dh, inboxKey = d.server.inbox,
                status = PENDING, joinedAt = clock.now(), inviteCode = code.trim(),
                ownKeys = own != null, myId = own?.identity?.sign, myName = mask?.name, myAvatar = mask?.avatar,
            )
            dao.upsert(row)
            val l = Live(row).also { live[row.id] = it }
            net.forget(listOf(joinOp(row.id)))
            up(l, UpW(joinOp(row.id), ServerOp.Join(l.myName, d.token)))
            // The answer comes to an address nobody listened to until now.
            if (own != null) after += { updateSubscriptions() }
            row.id
        }
    }

    /** Creates an invite and returns its code. Only the code's hash goes to the host. */
    suspend fun invite(serverId: String, maxUses: Int, validMs: Long): String {
        val token = InviteCode.newToken()
        val now = clock.now()
        val me = mutex.withLock { server(serverId).me }
        val invite = InviteW(newId(), InviteCode.hash(token), me, now, if (validMs > 0) now + validMs else 0, maxUses)
        admin(serverId, ServerOp.PutInvite(invite))
        val identity = mutex.withLock { server(serverId).state?.identity } ?: throw FetchException("Server not found")
        val code = InviteCode.encode(identity, token)
        dao.putCode(InviteCodeEntity(invite.id, serverId, code))
        return code
    }

    /** Runs an admin operation: here if we host, otherwise by asking the host. */
    suspend fun admin(serverId: String, op: ServerOp) = locked {
        val l = server(serverId)
        val s = l.state?.takeIf { l.row.status == ACTIVE } ?: throw FetchException("You're not on this server")
        // Nobody else could tell the members that it is gone.
        if (op is ServerOp.Close && l.row.paused && owns(l) && clock.now() - l.row.lastBeat >= timing.takeover) beginServing(l)
        try {
            if (op is ServerOp.TryRule) {
                if (l.serving) tryBot(l, s.member(l.me)!!, op) else up(l, UpW(newId(), op), track = false)
            } else if (l.serving) hostAdmin(l, keysOf(l).identity, op) else {
                // Say no right away where our copy of the rules already knows.
                if (op !is ServerOp.Decide && op !is ServerOp.RevokeInvite && op !is ServerOp.Unban) ServerRules.reduce(s, HostPrivateW(), keysOf(l).identity, op, clock.now())
                up(l, UpW(newId(), op))
            }
        } catch (e: Denied) { throw FetchException(e.message ?: "Not allowed") }
        if (op is ServerOp.Leave || op is ServerOp.Close) { purge(l.id); after += { updateSubscriptions() } }
    }

    suspend fun setNotify(serverId: String, level: String) = locked { save(server(serverId)) { copy(notify = level) } }

    /** Takes a server we're no longer on, or a request nobody answered, off this phone. */
    private suspend fun forget(serverId: String) { locked { load(); purge(serverId) }; updateSubscriptions() }

    /** Takes any server but our own off the list. A host that is off hears that we left once it is back. */
    suspend fun drop(serverId: String) {
        val inside = mutex.withLock { live[serverId]?.let { it.state != null && it.row.status == ACTIVE } ?: false }
        if (inside) admin(serverId, ServerOp.Leave) else forget(serverId)
    }

    private suspend fun purge(id: String) {
        conversations.ofServer(id).forEach { messages.clear(it.id); conversations.delete(it.id) }
        dao.dropLog(id); dao.dropAllWaiting(id); dao.dropAssets(id); dao.dropKeys(id); dao.dropCodes(id); dao.delete(id)
        live.remove(id)
    }

    // ───────────────────────── while no host is there ─────────────────────────

    private fun hostAlive(l: Live) = l.row.hosting || clock.now() - l.row.lastBeat < timing.alive

    /** Who keeps the server going right now, if no host does. */
    private fun standing(l: Live): String? =
        l.row.standIn?.takeIf { !hostAlive(l) && (it == l.me || clock.now() - (l.row.standBeat ?: 0L) < timing.alive) }

    /** Keeps somebody else's server going while no host is there, or stops doing so. */
    suspend fun stand(id: String, on: Boolean) = locked {
        val l = server(id)
        if (l.row.status != ACTIVE || l.state == null) throw FetchException("You're not on this server")
        if (!on) { if (l.stands) stopStanding(l); return@locked }
        if (owns(l)) throw FetchException("This server is yours, turn it on instead")
        if (hostAlive(l)) throw FetchException("${l.row.name} is running already")
        if (!net.connected.value) throw FetchException("You're offline")
        if (standing(l) != null) return@locked
        l.calledAt = clock.now()
        save(l) { copy(standIn = l.me) }
        trace { "standing in for ${l.id.take(6)}" }
        sayStanding(l, fresh = true)
        // If a host is around after all, it answers this and we step aside.
        memberCast(l, ServerCast.Probe)
        dao.waiting(l.id).filter { it.author != l.me }.map { it.opId }.chunked(200).forEach { memberCast(l, ServerCast.Took(it), stored = true) }
        sayWaiting(l)
    }

    private suspend fun Out.sayStanding(l: Live, fresh: Boolean = false) {
        val s = l.state ?: return
        l.lastBeatSent = clock.now()
        save(l) { copy(standBeat = l.lastBeatSent) }
        // Whoever comes a little later still hears that somebody started.
        memberCast(l, ServerCast.Stand(true, s.rooms.filter { ServerRules.isPublic(s, it) }.associate { it.id to dao.head(l.id, it.id) }, fresh), stored = fresh)
    }

    private suspend fun Out.stopStanding(l: Live) {
        trace { "no longer standing in for ${l.id.take(6)}" }
        memberCast(l, ServerCast.Stand(false))
        save(l) { copy(standIn = null, standBeat = null) }
    }

    /** A host is there: nobody has to stand in any more. */
    private suspend fun Out.stepAside(l: Live) {
        if (l.row.standIn == null || !hostAlive(l)) return
        if (l.stands) stopStanding(l) else save(l) { copy(standIn = null, standBeat = null) }
    }

    private suspend fun Out.keepStanding(l: Live, now: Long) {
        if (!l.stands) return
        if (hostAlive(l)) return stepAside(l)
        if (now - (l.row.standBeat ?: 0L) > timing.nap) return stopStanding(l)
        if (now - l.lastBeatSent >= timing.beat) { sayStanding(l); if (connectedSince > 0) sayWaiting(l) }
    }

    private suspend fun Out.onStandCast(l: Live, s: ServerStateW, epoch: Long, f: CastFrame, cast: ServerCast) {
        if (f.from == l.me) return
        val m = s.member(f.from) ?: return
        when (cast) {
            is ServerCast.Stand -> onStand(l, m, f.at, cast)
            is ServerCast.Loose -> hear(l, cast.room, cast.entries)
            is ServerCast.SealedLoose -> {
                val plain = l.keys[epoch]?.roomKeys?.get(cast.room)?.let { ServerCrypto.openForRoom(it, cast.room, cast.data) } ?: return
                hear(l, cast.room, WireJson.decodeFromString(ListSerializer(LogEntryW.serializer()), plain.decodeToString()))
            }
            is ServerCast.Took -> messages.advanceState(cast.ops.take(500), DeliveryState.DELIVERED.name, listOf(DeliveryState.SENDING.name, DeliveryState.SENT.name))
            else -> Unit
        }
    }

    private suspend fun Out.onStand(l: Live, m: MemberW, at: Long, cast: ServerCast.Stand) {
        val now = clock.now()
        if (now - at > timing.alive) return
        if (!cast.on) { if (l.row.standIn == m.id && at >= (l.row.standBeat ?: 0L)) save(l) { copy(standIn = null, standBeat = null) }; return }
        if (hostAlive(l)) { if (l.serving && now - l.lastBeatSent > 2_000) beat(l); return }
        val was = standing(l)
        // Two started at once. Either would do, so everybody settles on the same one.
        if (was != null && was != m.id && was < m.id) return
        if (l.stands) stopStanding(l)
        save(l) { copy(standIn = m.id, standBeat = maxOf(standBeat?.takeIf { standIn == m.id } ?: 0L, minOf(at, now))) }
        if (was != m.id) l.reach.clear()
        if (was != m.id || !l.asked) { l.askRound = 0; askStandIn(l) }
        sayWaiting(l)
        if (cast.fresh && was != m.id && now - l.calledAt > timing.resync) {
            l.calledAt = now
            if (l.row.notify != "NONE") hooks.news(l.row, "${m.name} is hosting now")
        }
    }

    /** Asks whoever stands in for the part of the history we lack. */
    private suspend fun Out.askStandIn(l: Live) {
        val s = l.state ?: return
        val m = standing(l)?.takeIf { it != l.me }?.let(s::member) ?: return
        l.asked = true
        val rooms = s.rooms.map { it.id }.filter { ServerRules.canView(s, l.me, it) } + ServerRules.ASSETS
        val heads = rooms.associateWith { r ->
            val head = dao.head(l.id, r)
            if (dao.countUpTo(l.id, r, head) >= head) head else LogHash.missing(dao.seqs(l.id, r), head).minOf { it.first } - 1
        }
        down(l, m.identity, ServerDown.Want(heads), keys = keysOf(l))
    }

    /** Something from another member's device, which may be right or not. Everything in it is checked by itself. */
    private suspend fun Out.onPeer(l: Live, m: MemberW, d: ServerDown) {
        val s = l.state ?: return
        when (d) {
            is ServerDown.Want -> {
                val now = clock.now()
                if (!l.stands || now - (l.served[m.id] ?: 0L) < timing.settle) return
                l.served[m.id] = now
                val rooms = s.rooms.map { it.id }.filter { ServerRules.canView(s, m.id, it) && ServerRules.canView(s, l.me, it) }
                (rooms + ServerRules.ASSETS).forEach { r -> sendLog(l, m, r, (d.heads[r] ?: 0).coerceAtLeast(0) + 1, dao.head(l.id, r), keysOf(l)) }
                dao.waiting(l.id).filter { it.roomId in rooms && it.author != m.id }.takeLast(1_000).groupBy { it.roomId }.forEach { (r, posts) ->
                    posts.batches().forEach { b -> down(l, m.identity, ServerDown.Loose(r, b.map { it.wire() }), inBulk = true, keys = keysOf(l)) }
                }
            }
            is ServerDown.Loose -> hear(l, d.room, d.entries)
            is ServerDown.Log -> if (standing(l) == m.id) borrow(l, d.room, d.entries)
            else -> Unit
        }
    }

    /**
     * History from the stand-in's copy. It only fills gaps, in order, and never replaces what we have. If a place in it is
     * wrong, the hashes tell once a host is back, and the right one is downloaded.
     */
    private suspend fun Out.borrow(l: Live, room: String, entries: List<LogEntryW>) {
        val s = l.state ?: return
        if (room != ServerRules.ASSETS && !ServerRules.canView(s, l.me, room)) return
        var reach = maxOf(dao.head(l.id, room), l.reach[room] ?: 0)
        var early = false
        db.withTransaction {
            for (e in entries.sortedBy { it.seq }) {
                if (e.seq > reach + 1) { early = true; break }
                reach = maxOf(reach, e.seq)
                if (e.seq < 1 || dao.logAt(l.id, room, e.seq) != null || dao.logByOp(l.id, e.opId) != null) continue
                vouched(l, room, e)?.let { store(l, room, it) }
            }
        }
        l.reach[room] = reach
        l.lastLogAt = clock.now()
        if (early && l.askRound++ < ASK_ROUNDS) scope.launch { delay(timing.settle * 2); guard("ask") { locked { askStandIn(server(l.id)) } } }
    }

    /** What another member says is in the log, as far as we can tell ourselves that it may be. */
    private suspend fun vouched(l: Live, room: String, e: LogEntryW): LogEntryW? {
        val s = l.state ?: return null
        val name = if (e.author == l.id) s.name else s.member(e.author)?.name ?: s.bot(e.author)?.name ?: return null
        if (e.erased) return e.copy(authorName = name).takeIf { messages.get(e.opId) == null }
        if (!ServerCrypto.verifyEntry(l.id, room, e)) return null
        val body = decode(e.body) ?: return null
        val known = e.copy(authorName = name, target = ServerRules.targetOf(body), kills = ServerRules.kills(body))
        // The server and its bots sign with keys no member has.
        if (s.member(e.author) == null) return known
        return known.takeIf { allowed(l, room, e.author, body, e.at, null) }
    }

    /** The host's rules by our copy of them. */
    private suspend fun allowed(l: Live, room: String, author: String, body: Body, at: Long, lastPostAt: Long?): Boolean {
        val target = aboutOf(body)?.let { id ->
            val (who, post) = dao.logByOp(l.id, id)?.takeIf { it.roomId == room && it.target == null }?.let { it.author to it.body }
                ?: dao.waitingByOp(l.id, id)?.takeIf { it.roomId == room && it.target == null }?.let { it.author to it.body } ?: return@let null
            ServerRules.Target(who, post.isEmpty() || messages.get(id)?.deleted == true, decode(post) as? Body.Poll)
        }
        return try { ServerRules.checkPost(l.state ?: return false, author, room, body, target, lastPostAt, at); true } catch (_: Denied) { false }
    }

    private fun aboutOf(body: Body): String? = if (body is Body.Asset) null else ServerRules.targetOf(body) ?: threadOf(body)

    private fun waiting(l: Live, room: String, opId: String, author: String, name: String, at: Long, body: Body, text: String, sig: ByteArray) =
        ServerWaitingEntity(l.id, opId, room, author, name, at, ServerRules.targetOf(body), aboutOf(body), text, sig)

    private fun ServerWaitingEntity.wire() = LogEntryW(0, opId, author, authorName, at, target, decode(body)?.let(ServerRules::kills) == true, body, signature)

    private fun List<ServerWaitingEntity>.batches(): List<List<ServerWaitingEntity>> {
        val out = mutableListOf<MutableList<ServerWaitingEntity>>()
        var size = 0
        forEach { w ->
            if (out.isEmpty() || size + w.body.length > BATCH_CHARS) { out += mutableListOf<ServerWaitingEntity>(); size = 0 }
            out.last() += w
            size += w.body.length + 350
        }
        return out
    }

    /** Shows everybody what we wrote since the host was last there. */
    private suspend fun Out.sayWaiting(l: Live) {
        if (!net.connected.value) return
        val s = l.state ?: return
        val posts = dao.waiting(l.id).filter { it.author == l.me && !it.said && s.room(it.roomId) != null }
            // Taken back before anybody saw it.
            .filter { w -> (w.target != null || messages.get(w.opId) != null).also { if (!it) dao.dropWaiting(l.id, w.opId) } }
        posts.groupBy { it.roomId }.forEach { (room, all) ->
            val open = ServerRules.isPublic(s, s.room(room)!!)
            val key = if (open) null else l.epochKeys?.roomKeys?.get(room) ?: return@forEach
            all.batches().forEach { b ->
                val entries = b.map { it.wire() }
                memberCast(
                    l, if (key == null) ServerCast.Loose(room, entries)
                    else ServerCast.SealedLoose(room, ServerCrypto.sealForRoom(key, room, WireJson.encodeToString(ListSerializer(LogEntryW.serializer()), entries).toByteArray())),
                    stored = true,
                )
            }
            val ops = all.map { it.opId }
            ops.chunked(500).forEach { dao.said(l.id, it) }
            if (l.stands) ops.chunked(500).forEach { messages.advanceState(it, DeliveryState.DELIVERED.name, listOf(DeliveryState.SENDING.name, DeliveryState.SENT.name)) }
        }
    }

    /** Posts no host has seen yet. Their authors signed them, so it doesn't matter who brings them. */
    private suspend fun Out.hear(l: Live, room: String, entries: List<LogEntryW>) {
        val s = l.state ?: return
        if (s.room(room) == null || !ServerRules.canView(s, l.me, room)) return
        val new = mutableListOf<String>()
        for (e in entries.sortedBy { it.at }) {
            if (e.author == l.me || dao.logByOp(l.id, e.opId) != null || dao.waitingByOp(l.id, e.opId) != null) continue
            val name = s.member(e.author)?.name ?: continue
            val body = decode(e.body) ?: continue
            if (body is Body.Asset || e.erased || !ServerCrypto.verifyEntry(l.id, room, e) || flooding(l, "~" + e.author, e.at)) continue
            val w = waiting(l, room, e.opId, e.author, name, minOf(e.at, clock.now()), body, e.body, e.signature ?: continue)
            dao.putWaiting(w)
            // A host files it, and shows it then.
            if (l.serving || showWaiting(l, w)) new += e.opId
        }
        if (new.isEmpty()) return
        if (l.stands) memberCast(l, ServerCast.Took(new), stored = true)
        if (l.serving && l.filing?.isActive != true) l.filing = scope.launch { delay(timing.backlogSettle); guard("file") { locked { fileWaiting(server(l.id)) } } }
    }

    /** False if it isn't allowed. What it is about may still be on its way: then it is shown together with that. */
    private suspend fun Out.showWaiting(l: Live, w: ServerWaitingEntity): Boolean {
        if (w.author == l.me) return true
        val about = w.about
        if (about != null && dao.logByOp(l.id, about) == null && dao.waitingByOp(l.id, about) == null) return true
        val body = decode(w.body)
        val last = listOfNotNull(dao.lastPostAt(l.id, w.roomId, w.author), dao.lastWaitingAt(l.id, w.roomId, w.author, w.at)).filter { it < w.at }.maxOrNull()
        if (body == null || !allowed(l, w.roomId, w.author, body, w.at, last)) { dao.dropWaiting(l.id, w.opId); return false }
        if (w.target != null) { apply(w.wire()); return true }
        insert(l, w.roomId, w.wire(), body)
        dao.waitingAbout(l.id, w.roomId, w.opId).forEach { showWaiting(l, it) }
        return true
    }

    /** The host is back: what was written meanwhile gets its place in the log, in the order it was written. */
    private suspend fun Out.fileWaiting(l: Live) {
        if (!l.serving) return
        dao.waiting(l.id).forEach { w ->
            try { hostPost(l, w.author, w.opId, w.roomId, w.body, w.signature, w.at) } catch (e: Denied) {
                if (w.author == l.me) rejected(l, w.opId, e.message ?: "Not allowed") else if (w.target == null) messages.deleteAll(listOf(w.opId))
            }
            dao.dropWaiting(l.id, w.opId)
        }
    }

    /** We have all the host has. What others wrote long ago and isn't among it was turned down. */
    private suspend fun forgetRefused(l: Live) = dao.waiting(l.id).filter { it.author != l.me && clock.now() - it.at > REFUSED }.forEach { w ->
        if (w.target == null) messages.deleteAll(listOf(w.opId))
        dao.dropWaiting(l.id, w.opId)
    }

    // ───────────────────────── host ─────────────────────────

    private suspend fun Out.beat(l: Live) {
        if (l.state == null) return
        val now = clock.now()
        l.lastBeatSent = now
        save(l) { copy(lastBeat = now, syncedAt = now) }
        cast(l, beatOf(l), stored = false)
    }

    private suspend fun beatOf(l: Live, off: Boolean = false): ServerCast.Beat {
        val s = l.state!!
        return ServerCast.Beat(l.me, (s.rooms.filter { ServerRules.isPublic(s, it) }.map { it.id } + ServerRules.ASSETS).associateWith { dao.head(l.id, it) }, s.version, off)
    }

    private suspend fun onInboxEvent(serverId: String, ev: NostrEvent) {
        val (secrets, p) = mutex.withLock { live[serverId]?.secrets } to ev.tag("p")
        secrets ?: return
        val k = (listOf(secrets.current) + secrets.previous).firstOrNull { ServerCrypto.identityOf(serverId, it).inbox == p } ?: return
        val opened = runCatching { Envelope.open(ServerCrypto.localKeys(ServerCrypto.identityOf(serverId, k), self.keys.signPrivate, k), ev.content) }.getOrNull() ?: return
        val f = opened.frame as? Frame.ServerChunk ?: return
        if (f.server != serverId) return
        val whole = reassembler.add("u${opened.from.sign}", Chunk(f.transfer, f.index, f.total, f.data)) ?: return
        val up = runCatching { WireJson.decodeFromString(UpW.serializer(), whole.decodeToString()) }.getOrNull() ?: return
        locked {
            val l = live[serverId]?.takeIf { it.serving } ?: return@locked
            // Right after coming online everything that waited arrives at once, in any order. Sort it by when it was sent.
            if (clock.now() - l.servingSince < timing.backlogWindow) {
                l.backlog += opened to up
                l.backlogJob?.cancel()
                l.backlogJob = scope.launch {
                    delay(timing.backlogSettle)
                    guard("backlog") {
                        locked {
                            val now = server(serverId)
                            val batch = now.backlog.sortedBy { it.first.timestamp }
                            now.backlog = mutableListOf()
                            if (now.serving) batch.forEach { (o, u) -> onUp(now, o, u) }
                        }
                    }
                }
            } else {
                onUp(l, opened, up)
            }
        }
    }

    private suspend fun Out.onUp(l: Live, o: OpenedFrame, up: UpW) {
        val s = l.state ?: return
        val member = s.member(o.from.sign)
        val reply = member?.identity ?: o.from
        trace { "server op ${up.op::class.simpleName} from ${o.from.sign.take(6)}" }
        val op0 = up.op
        if (op0 !is ServerOp.Post && op0 !is ServerOp.Sync && op0 !is ServerOp.Fetch && op0 !is ServerOp.Buckets) {
            val mark = "${o.from.sign.take(8)}${o.timestamp}"
            if (mark in l.private.handled) return
            l.private = l.private.copy(handled = (l.private.handled + mark).takeLast(HANDLED))
        }
        try {
            when (val op = up.op) {
                is ServerOp.Join -> hostAdmin(l, o.from, op)
                else -> {
                    if (member == null) return down(l, o.from, ServerDown.Removed("You're no longer on ${s.name}"))
                    if (flooding(l, member.id, o.timestamp)) throw Denied("Slow down a little")
                    when (op) {
                        is ServerOp.Post -> hostPost(l, member.id, up.id, op.room, op.body, op.signature, o.timestamp)
                        is ServerOp.Sync -> hostSync(l, member, op)
                        is ServerOp.Fetch -> hostFetch(l, member, op.room, op.from, op.to)
                        is ServerOp.Buckets -> if (ServerRules.canView(s, member.id, op.room)) {
                            val head = dao.head(l.id, op.room)
                            down(l, member.identity, ServerDown.BucketHashes(op.room, LogHash.buckets(dao.hashes(l.id, op.room, head)), head), inBulk = true)
                        }
                        is ServerOp.TakeBack -> hostHandOver(l, member, op)
                        is ServerOp.TryRule -> tryBot(l, member, op)
                        else -> hostAdmin(l, member.identity, op)
                    }
                }
            }
        } catch (e: Denied) {
            if (up.op is ServerOp.Join) down(l, reply, ServerDown.JoinDenied(e.message ?: "Not allowed", s.backupCert))
            else down(l, reply, ServerDown.Rejected(up.id, e.message ?: "Not allowed"))
        }
    }

    /** More than 30 requests signed within ten seconds. */
    private fun flooding(l: Live, member: String, at: Long): Boolean {
        val times = l.opTimes.getOrPut(member) { ArrayDeque() }
        times.addLast(at)
        while (times.size > 200) times.removeFirst()
        return times.count { kotlin.math.abs(it - at) < 10_000 } > 30
    }

    private suspend fun Out.hostPost(l: Live, author: String, opId: String, room: String, text: String, sig: ByteArray, sentAt: Long) {
        val s = l.state ?: return
        if (dao.logByOp(l.id, opId) != null) return // already in; the author missed the echo and will sync
        val body = decode(text) ?: throw Denied("Unreadable message")
        val name = s.member(author)?.name ?: throw Denied("You're not on this server")
        val headAt = dao.logAt(l.id, room, dao.head(l.id, room))?.at ?: 0
        val e = LogEntryW(0, opId, author, name, maxOf(headAt + 1, minOf(sentAt, clock.now())), ServerRules.targetOf(body), ServerRules.kills(body), text, sig)
        if (!ServerCrypto.verifyEntry(l.id, room, e)) throw Denied("Bad signature")
        val subject = e.target ?: (body as? Body.Text)?.threadRoot ?: (body as? Body.Media)?.threadRoot ?: (body as? Body.Sticker)?.threadRoot
        val target = subject?.let { dao.logByOp(l.id, it) }?.takeIf { it.roomId == room && it.target == null }
            ?.let { ServerRules.Target(it.author, it.body.isEmpty(), decode(it.body) as? Body.Poll) }
        ServerRules.checkPost(s, author, room, body, target, dao.lastPostAt(l.id, room, author), e.at)
        append(l, room, e)
        if (e.target == null) score(l, author, Levels.MESSAGE, clock.now())
        if (l.private.bots.isEmpty() || room == ServerRules.ASSETS) return
        val who = s.member(author) ?: return
        val message = e.target ?: opId
        val thread = threadOf(if (e.target == null) body else e.target?.let { dao.logByOp(l.id, it) }?.let { decode(it.body) })
        if (body is Body.React) onBotEvent(l, Bots.Event.Reacted(who, room, message, thread, body.emoji, back = body.remove))
        else Bots.textOf(body)?.let { onBotEvent(l, Bots.Event.Wrote(who, room, message, thread, it, edited = body is Body.Edit)) }
    }

    private fun threadOf(body: Body?): String? = when (body) {
        is Body.Text -> body.threadRoot
        is Body.Media -> body.threadRoot
        is Body.Sticker -> body.threadRoot
        else -> null
    }

    // ───────────────────────── ends and levels ─────────────────────────

    /** Takes messages that have run out from the rooms. The host strikes them from the log, so nobody can still download them. */
    private suspend fun Out.blowUp(l: Live, now: Long) {
        if ((l.nextEnd ?: return) > now) return
        messages.endedIn(l.id, now).forEach { m ->
            val room = parseRoom(m.conversationId)?.second ?: return@forEach
            if (l.serving) {
                if (dao.logByOp(l.id, m.id)?.body?.isNotEmpty() == true) speak(l, room, Body.Delete(m.id))
                messages.end(m.id)
            } else if (l.secrets == null) messages.end(m.id)
            // A phone that may have to host later keeps it on the list until the host has struck it.
        }
        l.nextEnd = messages.nextEndIn(l.id)?.let { if (it <= now) now + timing.tick else it }
    }

    /** An entry by the host itself. Members were asked about it by nobody, so it must never carry anybody's words. */
    private suspend fun Out.speak(l: Live, room: String, body: Body) {
        val keys = hostKeys(l)
        val id = newId()
        val text = WireJson.encodeToString(Body.serializer(), body)
        val at = maxOf(clock.now(), (dao.logAt(l.id, room, dao.head(l.id, room))?.at ?: 0) + 1)
        append(l, room, LogEntryW(0, id, keys.identity.sign, l.state?.name.orEmpty(), at, ServerRules.targetOf(body), ServerRules.kills(body), text, ServerCrypto.signEntry(keys.signPrivate, l.id, room, id, text)))
    }

    private suspend fun scoresOf(l: Live): MutableMap<String, Long> = l.scores ?: (
        dao.asset(l.id, ServerRules.SCORES)?.data?.let { json(ScoresW.serializer(), it.decodeToString()) }?.points.orEmpty().toMutableMap()
        ).also { l.scores = it }

    private suspend fun Out.score(l: Live, member: String, points: Long, now: Long, limited: Boolean = true) {
        val s = l.state ?: return
        if (s.levels.off || s.member(member) == null) return
        if (limited) {
            if (now - (l.scored[member] ?: 0) < Levels.PAUSE) return
            l.scored[member] = now
        }
        val scores = scoresOf(l)
        val before = scores[member] ?: 0
        val after = before + points
        scores[member] = after
        l.scoresDirty = true
        val level = Levels.of(after)
        if (level == Levels.of(before)) return
        s.levels.rewards[level]?.let { role -> ServerRules.withRole(s, member, role, true)?.let { commit(l, s, ServerRules.Outcome(it, l.private)) } }
        s.member(member)?.let { notice(l, "${it.name} reached level $level", "LEVEL_UP") }
        publishScores(l, now, soon = true)
    }

    /** Everybody's points go out together and seldom: they are a nicety, not news. */
    private suspend fun Out.publishScores(l: Live, now: Long, soon: Boolean = false) {
        if (!l.scoresDirty || now - l.scoresAt < if (soon) SCORES_SOON else SCORES_EVERY) return
        val s = l.state ?: return
        l.scoresDirty = false
        l.scoresAt = now
        val points = scoresOf(l).filterKeys { s.member(it) != null }
        speak(l, ServerRules.ASSETS, Body.Asset(ServerRules.SCORES, WireJson.encodeToString(ScoresW.serializer(), ScoresW(points)).toByteArray()))
    }

    private fun heard(l: Live, room: String, member: String, inside: Boolean) {
        if (!l.serving) return
        val there = l.voices.getOrPut(room) { mutableMapOf() }
        if (inside) there[member] = clock.now() else there -= member
    }

    /** Talking to somebody counts, sitting alone in a room doesn't. */
    private suspend fun Out.countVoices(l: Live, now: Long) {
        if (now - l.voicesAt < 60_000) return
        l.voicesAt = now
        l.voices.values.toList().forEach { room ->
            room.entries.removeAll { now - it.value > VOICE_ALIVE }
            if (room.size >= 2) room.keys.toList().forEach { score(l, it, Levels.VOICE_MINUTE, now, limited = false) }
        }
    }

    // ───────────────────────── bots ─────────────────────────

    /** A member did something: runs every rule that listens for it. What bots do sets off nothing, so they can't talk in circles. */
    private suspend fun Out.onBotEvent(l: Live, e: Bots.Event) {
        val now = clock.now()
        l.private.bots.forEach { kit ->
            kit.rules.forEach { rule ->
                val s = l.state ?: return
                if (Bots.matches(s, rule, e)) {
                    val quiet = now - (l.botSpoke[rule.id] ?: 0) < maxOf(rule.cooldown * 1000L, BOT_PAUSE)
                    val steps = Bots.steps(s, rule, e, now, java.time.ZoneId.systemDefault()) { Rand.int(it) }
                    if (!quiet && steps.any { it is Bots.Step.Post && it.speaks }) l.botSpoke[rule.id] = now
                    runBot(l, kit, steps.filter { !quiet || !(it is Bots.Step.Post && it.speaks) }) { newId() }
                }
            }
        }
    }

    /** Sends what is due. The message's id comes from the rule and the time, so a second phone taking over doesn't repeat it. */
    private suspend fun Out.runTimedBots(l: Live, now: Long) {
        l.private.bots.forEach { kit ->
            kit.rules.filter { it.enabled && it.on.timed }.forEach { rule ->
                val slot = BotClock.last(rule.on, rule.since, now) ?: return@forEach
                if (l.botSlots.put(rule.id, slot) == slot) return@forEach
                if (now - slot > if (rule.late) BotClock.LATE else BotClock.GRACE) return@forEach
                val s = l.state ?: return
                val zone = (rule.on as? Trigger.Daily)?.let { BotClock.zone(it.zone) } ?: java.time.ZoneId.systemDefault()
                runBot(l, kit, Bots.steps(s, rule, null, slot, zone) { Rand.int(it) }) { BotClock.op(rule.id, slot, it) }
            }
        }
    }

    private suspend fun Out.tryBot(l: Live, who: MemberW, op: ServerOp.TryRule) {
        val s = l.state ?: return
        if (!ServerRules.can(s, who.id, Perm.MANAGE_BOTS)) throw Denied("You can't manage bots")
        val kit = l.private.bots.firstOrNull { it.id == op.bot } ?: throw Denied("That bot is gone")
        val rule = kit.rules.firstOrNull { it.id == op.rule } ?: throw Denied("Save the rule first")
        Bots.check(s, who.id, rule)
        val steps = Bots.steps(s, rule, null, clock.now(), java.time.ZoneId.systemDefault(), who.name) { Rand.int(it) }
        if (steps.isEmpty()) throw Denied("This rule answers where something happens, so there's nothing to try")
        runBot(l, kit, steps) { newId() }
    }

    private suspend fun Out.runBot(l: Live, kit: BotKitW, steps: List<Bots.Step>, ids: (Int) -> String) {
        val key = kit.key ?: return
        steps.forEachIndexed { i, step ->
            val s = l.state ?: return
            val now = clock.now()
            when (step) {
                is Bots.Step.Role -> {
                    val times = l.botRoles.getOrPut(step.member) { ArrayDeque() }
                    while (times.isNotEmpty() && now - times.first() > 60_000) times.removeFirst()
                    val after = ServerRules.withRole(s, step.member, step.role, step.give) ?: return@forEachIndexed
                    if (times.size >= BOT_ROLES) return@forEachIndexed
                    times.addLast(now)
                    commit(l, s, ServerRules.Outcome(after, l.private))
                }
                is Bots.Step.Post -> {
                    val bot = s.bot(kit.id) ?: return
                    if (step.speaks) {
                        while (l.botPosts.isNotEmpty() && now - l.botPosts.first() > 60_000) l.botPosts.removeFirst()
                        if (l.botPosts.size >= BOT_POSTS) return@forEachIndexed
                    }
                    val target = ServerRules.targetOf(step.body)
                    val id = ids(i)
                    if (s.room(step.room) == null || dao.logByOp(l.id, id) != null) return@forEachIndexed
                    if (target != null && dao.logByOp(l.id, target)?.takeIf { it.roomId == step.room && it.body.isNotEmpty() } == null) return@forEachIndexed
                    if (step.speaks) l.botPosts.addLast(now)
                    val text = WireJson.encodeToString(Body.serializer(), step.body)
                    val at = maxOf(now, (dao.logAt(l.id, step.room, dao.head(l.id, step.room))?.at ?: 0) + 1)
                    append(l, step.room, LogEntryW(0, id, bot.id, bot.name, at, target, ServerRules.kills(step.body), text, ServerCrypto.signEntry(key, l.id, step.room, id, text)))
                }
            }
        }
    }

    private suspend fun Out.append(l: Live, room: String, draft: LogEntryW) {
        val s = l.state ?: return
        val e = draft.copy(seq = dao.head(l.id, room) + 1)
        db.withTransaction { store(l, room, e) }
        val r = s.room(room)
        if (r == null || ServerRules.isPublic(s, r)) {
            cast(l, ServerCast.Log(room, listOf(e)))
        } else {
            val key = l.epochKeys?.roomKeys?.get(room) ?: return
            cast(l, ServerCast.SealedLog(room, ServerCrypto.sealForRoom(key, room, WireJson.encodeToString(ListSerializer(LogEntryW.serializer()), listOf(e)).toByteArray())))
        }
    }

    /** A line from the server itself, in the first room everyone can read. */
    private suspend fun Out.notice(l: Live, text: String, event: String) {
        val s = l.state ?: return
        val room = s.rooms.firstOrNull { it.kind == RoomKind.TEXT && ServerRules.isPublic(s, it) } ?: return
        val keys = hostKeys(l)
        val id = newId()
        val body = WireJson.encodeToString(Body.serializer(), Body.Notice(text, event))
        val at = maxOf(clock.now(), (dao.logAt(l.id, room.id, dao.head(l.id, room.id))?.at ?: 0) + 1)
        append(l, room.id, LogEntryW(0, id, keys.identity.sign, s.name, at, body = body, signature = ServerCrypto.signEntry(keys.signPrivate, l.id, room.id, id, body)))
    }

    private suspend fun Out.hostAdmin(l: Live, actor: IdentityW, op: ServerOp) {
        val before = l.state ?: return
        val o = ServerRules.reduce(before, l.private, actor, op, clock.now())
        commit(l, before, o)
        o.admitted?.let { onBotEvent(l, Bots.Event.Joined(it)) }
    }

    private suspend fun Out.commit(l: Live, before: ServerStateW, o: ServerRules.Outcome) {
        var secrets = l.secrets ?: return
        var after = o.state
        if (after.backup != before.backup) {
            val root = secrets.sign ?: throw Denied("Wait until the owner's device hosts again")
            if (before.backup != null) {
                secrets = ServerCrypto.rotateInbox(secrets)
                after = after.copy(identity = ServerCrypto.identityOf(l.id, secrets.current))
            }
            after.backup?.let { b -> after = after.copy(backupCert = ServerCrypto.certify(root, l.id, b)) }
        }
        if (o.closed) {
            o.removed.forEach { (m, why) -> down(l, m.identity, ServerDown.Removed(why), id = "srv-out:${l.id}:${m.id}") }
            return
        }
        // Keys: a new epoch when somebody lost access, otherwise just keys for rooms that became private.
        val current = l.epochKeys ?: return
        val hidden = ServerRules.privateRooms(after).map { it.id }.toSet()
        val rotate = ServerRules.needsRotation(before, after)
        val keys = if (rotate) KeysW(current.epoch + 1, ServerCrypto.newKey(), hidden.associateWith { ServerCrypto.newKey() })
        else current.copy(roomKeys = hidden.associateWith { current.roomKeys[it] ?: ServerCrypto.newKey() })

        val secretsChanged = secrets != l.secrets
        val privateChanged = o.private.copy(handled = emptyList()) != l.private.copy(handled = emptyList())
        l.state = after
        l.private = o.private
        l.secrets = secrets
        save(l) {
            copy(
                name = after.name, epoch = keys.epoch, dhKey = after.identity.dh, inboxKey = after.identity.inbox,
                stateJson = WireJson.encodeToString(ServerStateW.serializer(), after),
                privateJson = WireJson.encodeToString(HostPrivateW.serializer(), o.private),
                secretsJson = WireJson.encodeToString(ServerSecretsW.serializer(), secrets),
            )
        }
        saveKeys(l, keys)
        syncRooms(l, after)
        if (rotate || secretsChanged) this.after += { updateSubscriptions() }

        val wire = ServerRules.stateFor(after, keys.roomKeys)
        val others = after.members.filter { it.id != l.me && it.id != o.admitted?.id }
        if (rotate) {
            others.forEach { sendKeys(l, it, keys, after, wire) }
        } else if (after.version != before.version) {
            cast(l, ServerCast.State(wire))
            others.filter { (ServerRules.privateAccess(after, it.id) - ServerRules.privateAccess(before, it.id)).isNotEmpty() }.forEach { sendKeys(l, it, keys, after, wire) }
        }
        o.admitted?.let { m -> down(l, m.identity, ServerDown.Welcome(wire, keysFor(keys, after, m.id), l.row.term, l.me), id = "srv-in:${l.id}") }
        o.refused.forEach { down(l, it.identity, ServerDown.JoinDenied("${after.name} isn't letting anybody in right now", after.backupCert), id = "srv-no:${l.id}:${it.id}") }
        o.denied?.let { down(l, it.identity, ServerDown.JoinDenied("${after.name} turned your request down", after.backupCert), id = "srv-no:${l.id}") }
        o.removed.forEach { (m, why) -> if (why.isNotEmpty()) down(l, m.identity, ServerDown.Removed(why), id = "srv-out:${l.id}:${m.id}") }
        o.newRequest?.let { if (ServerRules.can(after, l.me, Perm.APPROVE)) hooks.joinRequest(l.row, it.name) }

        if (privateChanged) after.members.filter { it.id != l.me && it.id != after.backup }.forEach { m -> adminDataFor(l, m.id)?.let { down(l, m.identity, it) } }
        if (after.backup != null && after.backup != l.me && (after.version != before.version || privateChanged || secretsChanged)) {
            after.member(after.backup!!)?.let { sendKit(l, it, handover = false) }
        }
        o.notices.forEach { (text, event) -> notice(l, text, event) }
    }

    private fun keysFor(k: KeysW, s: ServerStateW, member: String): KeysW {
        val access = ServerRules.privateAccess(s, member)
        return k.copy(roomKeys = k.roomKeys.filterKeys { it in access })
    }

    private suspend fun Out.sendKeys(l: Live, m: MemberW, keys: KeysW, s: ServerStateW, wire: ServerStateW) =
        down(l, m.identity, ServerDown.Keys(keysFor(keys, s, m.id), wire, l.row.term, l.me), id = keysOp(l.id, keys.epoch))

    private fun adminDataFor(l: Live, member: String): ServerDown.Admin? {
        val s = l.state ?: return null
        val approve = ServerRules.can(s, member, Perm.APPROVE)
        val invite = ServerRules.can(s, member, Perm.INVITE)
        val ban = ServerRules.can(s, member, Perm.BAN)
        val bots = ServerRules.can(s, member, Perm.MANAGE_BOTS)
        if (!approve && !invite && !ban && !bots) return null
        return ServerDown.Admin(
            HostPrivateW(
                bans = if (ban) l.private.bans else emptyList(),
                invites = if (approve) l.private.invites else l.private.invites.filter { it.createdBy == member },
                requests = if (approve) l.private.requests else emptyList(),
                // Whoever can host needs the bots' keys as well: the owner may have to step in without a hand-over.
                bots = if (bots) l.private.bots.map { if (member == s.owner) it else it.copy(key = null) } else emptyList(),
            ),
        )
    }

    private suspend fun Out.sendKit(l: Live, m: MemberW, handover: Boolean, term: Long = l.row.term, tail: Map<String, List<LogEntryW>> = emptyMap()) {
        val s = l.state ?: return
        val keys = l.epochKeys ?: return
        val id = "srv-kit:${l.id}"
        net.forget(listOf(id))
        l.lastKitAt = maxOf(l.lastKitAt + 1, clock.now())
        down(l, m.identity, ServerDown.Kit(l.secrets!!.copy(sign = null), l.private, keys, s, term, handover, tail, l.lastKitAt), id = id)
    }

    private suspend fun Out.hostSync(l: Live, m: MemberW, op: ServerOp.Sync) {
        val s = l.state ?: return
        val keys = l.epochKeys ?: return
        net.ack(listOf("srv-in:${l.id}") + (0..op.epoch.coerceAtMost(keys.epoch)).toList().takeLast(3).map { keysOp(l.id, it) }, m.id)
        val wire = ServerRules.stateFor(s, keys.roomKeys)
        if (op.epoch < keys.epoch || op.stateVersion < s.version) sendKeys(l, m, keys, s, wire)
        if (s.backup == m.id) sendKit(l, m, handover = false)
        else adminDataFor(l, m.id)?.let { down(l, m.identity, it) }
        val rooms = s.rooms.map { it.id }.filter { ServerRules.canView(s, m.id, it) } + ServerRules.ASSETS
        val heads = rooms.associateWith { dao.head(l.id, it) }
        heads.forEach { (room, head) -> val from = op.heads[room] ?: 0; if (head > from) sendLog(l, m, room, from + 1, head) }
        down(l, m.identity, ServerDown.SyncDone(heads.mapValues { (room, h) -> HeadW(h, LogHash.root(dao.hashes(l.id, room, h))) }, s.version), inBulk = true)
    }

    private suspend fun Out.hostFetch(l: Live, m: MemberW, room: String, from: Long, to: Long) {
        val s = l.state ?: return
        if (ServerRules.canView(s, m.id, room)) sendLog(l, m, room, from.coerceAtLeast(1), minOf(to, dao.head(l.id, room)))
    }

    /** Packs history into compressed batches. Text shrinks well, so one event carries a few hundred messages. */
    private suspend fun Out.sendLog(l: Live, m: MemberW, room: String, from: Long, to: Long, keys: LocalKeys = hostKeys(l)) {
        var next = from
        while (next <= to) {
            val page = dao.logRange(l.id, room, next, to, PAGE)
            if (page.isEmpty()) return
            val batch = mutableListOf<LogEntryW>()
            var size = 0
            for (e in page) {
                if (batch.isNotEmpty() && size + e.body.length > BATCH_CHARS) break
                batch += e.wire()
                size += e.body.length + 350
            }
            down(l, m.identity, ServerDown.Log(room, batch), inBulk = true, keys = keys)
            next = batch.last().seq + 1
        }
    }

    /** The owner's phone is back and complete: give it the last entries and step down. */
    private suspend fun Out.hostHandOver(l: Live, m: MemberW, op: ServerOp.TakeBack) {
        val s = l.state ?: return
        if (m.id != s.owner || m.id == l.me) throw Denied("Only the owner can take the server back")
        val rooms = s.rooms.map { it.id } + ServerRules.ASSETS
        val tail = rooms.mapNotNull { r ->
            val from = op.heads[r] ?: 0
            dao.logRange(l.id, r, from + 1, Long.MAX_VALUE, 5_000).map { it.wire() }.takeIf { it.isNotEmpty() }?.let { r to it }
        }.toMap()
        val term = l.row.term + 1
        sendKit(l, m, handover = true, term = term, tail = tail)
        l.serving = false
        save(l) { copy(hosting = false, term = term, activeHost = m.id, lastBeat = clock.now()) }
        trace { "handed ${l.id.take(6)} back to its owner" }
        after += { updateSubscriptions() }
    }

    companion object {
        const val PENDING = "PENDING"
        const val ACTIVE = "ACTIVE"
        const val DENIED = "DENIED"
        const val REMOVED = "REMOVED"

        /** A rule set off again within this time doesn't speak again. */
        private const val BOT_PAUSE = 2_000L
        /** Messages a minute all bots of a server may write. */
        private const val BOT_POSTS = 20
        /** Role changes a minute bots may make for one member. */
        private const val BOT_ROLES = 6

        /** NIP-59's ephemeral wrap: relays pass it on but don't store it. */
        const val KIND_EPHEMERAL = 21059
        private const val SUB_TOPICS = "fetch-topics"
        private const val SUB_INBOX = "fetch-host"
        private const val SUB_OWN = "fetch-own"
        private const val SCORES_EVERY = 10 * 60_000L
        private const val SCORES_SOON = 60_000L
        private const val VOICE_ALIVE = 90_000L
        private const val MAX_ROUNDS = 6
        private const val PAGE = 400
        private const val BATCH_CHARS = 90_000
        private const val HANDLED = 300
        /** Posts a host that is back hasn't filed after this long were refused. */
        private const val REFUSED = 2 * 86_400_000L
        private const val ASK_ROUNDS = 5

        fun roomConversation(serverId: String, roomId: String) = "srv:$serverId:$roomId"
        fun parseRoom(conversationId: String): Pair<String, String>? =
            conversationId.split(':').takeIf { it.size == 3 && it[0] == "srv" }?.let { it[1] to it[2] }

        private fun joinOp(serverId: String) = "join:$serverId"
        private fun keysOp(serverId: String, epoch: Long) = "srv-keys:$serverId:$epoch"
        private fun newId() = MessagingEngine.newId()
        private fun <T> json(s: kotlinx.serialization.KSerializer<T>, text: String): T? = runCatching { WireJson.decodeFromString(s, text) }.getOrNull()
    }
}
