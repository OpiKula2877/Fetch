package com.fetch.core.data.engine

import com.fetch.core.data.needs
import com.fetch.core.database.StreakEntity
import com.fetch.core.database.StoryNoteEntity
import com.fetch.core.protocol.Streaks
import com.fetch.core.protocol.StreakW
import com.fetch.core.protocol.NoteW
import kotlinx.serialization.builtins.ListSerializer
import com.fetch.core.protocol.TagW
import com.fetch.core.protocol.MomentW
import com.fetch.core.protocol.Level
import com.fetch.core.protocol.plain
import com.fetch.core.protocol.Retired
import com.fetch.core.common.Clock
import com.fetch.core.common.SystemClock
import com.fetch.core.common.formatDuration
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.X25519
import com.fetch.core.crypto.b64
import com.fetch.core.crypto.hexToBytes
import com.fetch.core.crypto.toHex
import com.fetch.core.crypto.unb64
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.Notifier
import com.fetch.core.data.Phone
import com.fetch.core.data.PhoneLine
import com.fetch.core.database.ContactDao
import com.fetch.core.database.ContactEntity
import com.fetch.core.database.ConversationDao
import com.fetch.core.database.ConversationEntity
import com.fetch.core.database.EventDao
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.GroupDao
import com.fetch.core.database.GroupMemberEntity
import com.fetch.core.database.MessageDao
import com.fetch.core.database.MessageEntity
import com.fetch.core.database.OutboxDao
import com.fetch.core.database.PendingFrameEntity
import com.fetch.core.database.ProcessedEventEntity
import com.fetch.core.database.ReactionDao
import com.fetch.core.database.ReactionEntity
import com.fetch.core.database.SenderChainEntity
import com.fetch.core.database.SequenceDao
import com.fetch.core.database.SequenceEntity
import com.fetch.core.database.SessionDao
import com.fetch.core.database.SessionEntity
import com.fetch.core.database.KeptPhotoEntity
import com.fetch.core.database.StoryDao
import com.fetch.core.database.StoryEntity
import com.fetch.core.database.StoryViewEntity
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.ContactState
import com.fetch.core.model.ConversationType
import com.fetch.core.model.DeliveryState
import com.fetch.core.model.MessageKind
import com.fetch.core.model.PresenceStatus
import com.fetch.core.model.RelayStatus
import com.fetch.core.model.SystemEvent
import com.fetch.core.nostr.Filter
import com.fetch.core.nostr.NostrEvent
import com.fetch.core.nostr.Pace
import com.fetch.core.nostr.RelayPool
import com.fetch.core.protocol.Act
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.ChatLook
import com.fetch.core.protocol.ContactCode
import com.fetch.core.protocol.ContactProof
import com.fetch.core.protocol.Content
import com.fetch.core.protocol.DoubleRatchet
import com.fetch.core.protocol.Envelope
import com.fetch.core.protocol.Frame
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.GapTracker
import com.fetch.core.protocol.GroupMemberW
import com.fetch.core.protocol.GroupSigning
import com.fetch.core.protocol.GroupW
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.LinkMsg
import com.fetch.core.protocol.LocalKeys
import com.fetch.core.protocol.PeerSignal
import com.fetch.core.protocol.ProfileW
import com.fetch.core.protocol.ProtocolException
import com.fetch.core.protocol.RatchetMessage
import com.fetch.core.protocol.CallSignal
import com.fetch.core.protocol.ProfileLookW
import com.fetch.core.protocol.RatchetState
import com.fetch.core.protocol.SafetyCode
import com.fetch.core.protocol.SenderChain
import com.fetch.core.protocol.SenderKeys
import com.fetch.core.protocol.SessionSetup
import com.fetch.core.protocol.WireJson
import com.fetch.core.protocol.fx
import com.fetch.core.protocol.wire
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

class FetchException(message: String) : Exception(message)

/** Takes the call signals that arrive among messages. Implemented by the call module. */
interface CallLink {
    suspend fun onSignal(from: IdentityW, signal: CallSignal)
}

/** Server rooms share conversations, bubbles and the composer with chats, but travel through [ServerEngine]. */
internal interface RoomLink {
    fun onStart()
    fun onStop()
    suspend fun onFrame(from: IdentityW, frame: Frame.ServerChunk)
    suspend fun submit(conversationId: String, opId: String, body: Body)
    suspend fun typing(conversationId: String, active: Boolean)
    suspend fun onProfileChanged()
    suspend fun onPresence(online: Boolean)
    /** Who we are there: on some servers we go by another id. */
    suspend fun myId(conversationId: String): String?
}

/** Hears phones that look for a file, or have one. */
interface PeerLink {
    suspend fun onPeer(from: IdentityW, signal: PeerSignal)
}

/** Between a phone and the computers linked to it. Pieces come from anybody; it is up to the other side whom it listens to. */
interface ComputerLink {
    fun onPiece(from: IdentityW, data: ByteArray)
}

/** Keeps the files of stories, which the engine knows only by name. */
interface StoryLink {
    /** The files of this story can be fetched, perhaps for the second time. */
    fun arrived(id: String)
    /** Uploads the files of our own story anew. Null if they aren't here any more. */
    suspend fun again(story: Body.Story): Body.Story?
    /** Some stories are gone; their files may go too. */
    fun tidy()
    /** Asks a server for the time, see [MessagingEngine.time]. False without a connection. */
    suspend fun askTime(): Boolean
}

/**
 * The heart of Fetch. Every state-changing protocol step runs under one mutex so ratchet
 * and chain states are never read and written concurrently; network publishing happens
 * after the lock is released so a slow relay never blocks incoming messages.
 */
@Singleton
class MessagingEngine @Inject constructor(
    private val db: FetchDatabase,
    private val contacts: ContactDao,
    private val sessions: SessionDao,
    private val conversations: ConversationDao,
    private val messages: MessageDao,
    private val reactions: ReactionDao,
    private val outbox: OutboxDao,
    private val sequences: SequenceDao,
    private val groups: GroupDao,
    private val events: EventDao,
    private val stories: StoryDao,
    private val identity: IdentityRepository,
    private val settings: SettingsStore,
    private val notifier: Notifier,
    private val line: PhoneLine,
) {
    private val clock: Clock = SystemClock
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val pool = RelayPool(scope)
    /** There may be something to send again soon. */
    private val hurry = Channel<Unit>(Channel.CONFLATED)
    internal val transport = Transport(pool, outbox, messages, clock) { hurry.trySend(Unit) }
    @Volatile internal var rooms: RoomLink? = null
    @Volatile var calls: CallLink? = null
    @Volatile var peers: PeerLink? = null
    @Volatile var computers: ComputerLink? = null
    @Volatile var storyFiles: StoryLink? = null
    /** Set when the account lives on a phone and this computer only shows it. */
    private val phone: Phone? get() = line.phone
    private val mutex = Mutex()
    private var jobs = emptyList<Job>()
    @Volatile private var started = false

    val relayStatus: StateFlow<List<RelayStatus>> = pool.status

    private val _typing = MutableStateFlow<Map<String, Map<String, Long>>>(emptyMap())
    /** conversationId -> names currently typing. */
    val typing = _typing.map { m -> m.mapValues { (_, v) -> v.keys.toList() } }.distinctUntilChanged()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Volatile var activeConversation: String? = null

    private val pendingReceipts = mutableMapOf<String, MutableMap<String, MutableSet<String>>>()
    private val me: String get() = identity.me.sign
    private suspend fun meIn(conv: ConversationEntity): String = (if (conv.type == ConversationType.ROOM.name) rooms?.myId(conv.id) else null) ?: me

    // ───────────────────────── lifecycle ─────────────────────────

    fun start() {
        if (started || !identity.hasIdentity) return
        started = true
        if (identity.linked) return startLinked()
        scope.launch { runCatching { modernise() }; runCatching { openUp() }; runCatching { tellLevel() } }
        scope.launch {
            val s = settings.current()
            pool.start(s.relays)
            val lastSync = settings.lastSync.first()
            val subscribedAt = clock.now() / 1000
            val since = if (lastSync == 0L) subscribedAt - 3 * 86_400 else lastSync - 2 * 86_400 - Transport.JITTER_SECONDS
            pool.subscribe(INBOX_SUB, listOf(Filter(kinds = listOf(NostrEvent.KIND_WRAP, Transport.KIND_FLEETING), pTags = listOf(identity.keys().identity.inbox), since = since)))
            jobs = listOf(
                scope.launch { pool.events.collect { runCatching { handleEvent(it.event) } } },
                scope.launch { pool.eose.collect { (_, sub) -> if (sub == INBOX_SUB) settings.setLastSync(subscribedAt) } },
                scope.launch { combine(settings.settings.map { it.relays }, extraRelays) { own, extra -> (own + extra).distinct() }.distinctUntilChanged().collect { pool.setRelays(it) } },
                scope.launch {
                    pool.status.map { st -> st.any { it.state == com.fetch.core.model.RelayState.CONNECTED } }
                        .distinctUntilChanged().collect { up ->
                            _connected.value = up
                            if (up) launch { transport.flushDue() }
                        }
                },
                scope.launch { keepSending() },
                scope.launch { for (due in receiptsDue) { delay(1_500); runCatching { flushReceipts() } } },
                scope.launch { typingEnds() },
                scope.launch { messagesEnd() },
                scope.launch { storiesEnd() },
                scope.launch { loop({ if (idle) CALM else 60_000 }) { contacts.expirePresence(clock.now() - PRESENCE_TTL) } },
                scope.launch { keepPace() },
                scope.launch { loop(PRESENCE_HEARTBEAT) { if (inForeground || elsewhere) broadcastPresence(inForeground) } },
                scope.launch { loop(6 * 3_600_000L) { events.prune(clock.now() - 30L * 86_400_000) } },
            )
            // Some may have been waiting when the last session ended.
            receiptsDue.trySend(Unit)
            rooms?.onStart()
            if (identity.takeRestored()) renewAll()
        }
    }

    private val extraRelays = MutableStateFlow<List<String>>(emptyList())

    /** Relays used besides the ones in the settings, to stay in touch with a computer that doesn't know those yet. */
    fun alsoThrough(relays: List<String>) { extraRelays.value = relays }

    /** The phone does the work; here are only the things that happen by themselves as time goes by. */
    /** What came as a kind that is no more stays as plain words. */
    private suspend fun modernise() = locked {
        val old = messages.ofKinds(Retired.kinds)
        if (old.isNotEmpty()) messages.update(old.map { it.modern(clock.now()) })
    }

    private fun startLinked() {
        jobs = listOf(
            scope.launch { pool.status.map { st -> st.any { it.state == com.fetch.core.model.RelayState.CONNECTED } }.distinctUntilChanged().collect { _connected.value = it } },
            scope.launch { typingEnds() },
            scope.launch { messagesEnd() },
            scope.launch { storiesEnd() },
            scope.launch { loop(60_000) { contacts.expirePresence(clock.now() - PRESENCE_TTL) } },
        )
    }

    fun stop() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        rooms?.onStop()
        pool.stop()
        started = false
    }

    private suspend fun loop(intervalMs: Long, block: suspend () -> Unit) = loop({ intervalMs }, block)

    private suspend fun loop(interval: () -> Long, block: suspend () -> Unit) {
        while (scope.isActive) {
            runCatching { block() }
            delay(interval())
        }
    }

    // ───────────────────────── a phone in a pocket ─────────────────────────

    /** Set on a phone: while nobody looks, it does as little as it can. A computer has no battery to spare. */
    @Volatile var saves = false
    private val front = MutableStateFlow(false)
    /** A call is going on, or ringing. */
    val talking = MutableStateFlow(false)
    /** Members of a server depend on this phone. */
    val hosting = MutableStateFlow(false)
    /** Fetch is open on a computer linked to this phone. */
    private val elsewhereNow = MutableStateFlow(false)
    private val idle: Boolean get() = saves && !front.value && !talking.value && !elsewhereNow.value

    /** How many relays the situation needs. Most looks at a phone are followed by another one soon, so going quiet takes a moment. */
    private suspend fun keepPace() = combine(front, talking, hosting, elsewhereNow) { front, talking, hosting, elsewhere ->
        when { !saves || front || talking -> Pace.ALL; hosting || elsewhere -> Pace.BUSY; else -> Pace.QUIET }
    }.distinctUntilChanged().collectLatest { p ->
        if (p != Pace.ALL) delay(CALM_AFTER) else { hurry.trySend(Unit); runCatching { contacts.expirePresence(clock.now() - PRESENCE_TTL) } }
        pool.setPace(p)
    }

    /** The network the phone is in, or null. */
    fun network(name: String?) = pool.setNetwork(name)

    /** An alarm woke the phone: see whether the connections still stand, and visit the relays that rest if it is time, or if [now]. */
    suspend fun tend(now: Boolean = false) { if (started) { if (now) pool.round() else pool.tend(); runCatching { transport.flushDue() } } }

    private suspend fun keepSending() {
        while (true) {
            val soon = runCatching {
                transport.flushDue(); requestMissing()
                !idle || outbox.unsent(clock.now() - Transport.MAX_AGE).isNotEmpty() || sequences.withGaps().isNotEmpty()
            }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; true }
            if (soon) delay(Transport.RETRY_INTERVAL) else withTimeoutOrNull(CALM) { hurry.receive() }
        }
    }

    private suspend fun typingEnds() = _typing.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { some -> while (some) { delay(2_000); expireTyping() } }

    private suspend fun messagesEnd() = messages.observeNextExpiry().distinctUntilChanged().collectLatest { at ->
        if (at == null) return@collectLatest
        // By the clock on the wall, in short steps: a phone that slept is late, not wrong.
        while (true) { val left = at - clock.now(); if (left <= 0) break; delay(left.coerceAtMost(30_000)) }
        while (withContext(NonCancellable) { runCatching { sweepExpired() } }.isFailure) delay(30_000)
    }

    // ───────────────────────── calls ─────────────────────────

    /**
     * Sends a call signal straight to one person. It needs no ratchet session: the envelope is signed and
     * sealed, and everything secret about a call is agreed on by the two phones themselves (DTLS-SRTP).
     */
    suspend fun sendCall(to: IdentityW, signal: CallSignal, stored: Boolean, keys: LocalKeys = identity.keys()): Boolean {
        val event = transport.wrap(keys, to.target(), Frame.Call(signal), null, track = false, fleeting = !stored)
        return transport.publish(event, null, tracked = false)
    }

    /** Asks for a file, or answers. Relays pass it on and forget it: who isn't there now can't help now. */
    suspend fun sendPeer(to: IdentityW, signal: PeerSignal, keys: LocalKeys = identity.keys()): Boolean {
        val event = transport.wrap(keys, to.target(), Frame.Peer(signal), null, track = false, fleeting = true)
        return transport.publish(event, null, tracked = false)
    }

    /** A piece of something for a computer linked to this phone. Relays pass it on and forget it, unless it is [stored]. */
    suspend fun sendPiece(to: IdentityW, data: ByteArray, stored: Boolean = false, keys: LocalKeys = identity.keys()): Boolean {
        val event = transport.wrap(keys, to.target(), Frame.Link(data), null, track = false, fleeting = !stored)
        return transport.publish(event, null, tracked = false)
    }

    /** Leaves a line about a finished call in the chat it belongs to. */
    suspend fun noteCall(conversationId: String, text: String, missed: Boolean) {
        if (conversations.get(conversationId) == null) return
        systemMessage(conversationId, if (missed) SystemEvent.CALL_MISSED else SystemEvent.CALL, text)
    }

    // ───────────────────────── batching ─────────────────────────

    private inner class Batch {
        val out = mutableListOf<Triple<NostrEvent, String?, Boolean>>()
        val afterCommit = mutableListOf<suspend () -> Unit>()
        /** False for what nobody waits for. It doesn't wake the relays that rest. */
        var wide = true

        suspend fun send(target: Transport.Target, frame: Frame, messageId: String?, track: Boolean = true) {
            out += Triple(transport.wrap(identity.keys(), target, frame, messageId, track), messageId, track)
        }
    }

    private suspend fun <T> locked(block: suspend Batch.() -> T): T {
        val batch = Batch()
        val result = mutex.withLock { batch.block() }
        batch.out.forEach { (ev, id, track) -> scope.launch { transport.publish(ev, id, track, batch.wide) } }
        batch.afterCommit.forEach { scope.launch { runCatching { it() } } }
        return result
    }

    // ───────────────────────── contacts ─────────────────────────

    suspend fun sendContactRequest(codeText: String, password: String) {
        val them = ContactCode.decode(codeText)
        val pw = password.ifBlank { ContactCode.passwordFrom(codeText) ?: "" }
        if (pw.isBlank()) throw FetchException("Enter their password")
        if (them.sign == me) throw FetchException("That's your own code")
        phone?.let { it.ask(Act.AddContact(codeText, pw)); return }
        val keys = identity.keys()
        locked {
            val existing = contacts.get(them.sign)
            if (existing != null && existing.state == ContactState.ACCEPTED.name && sessions.get(them.sign) != null) {
                throw FetchException("${existing.displayName} is already a contact")
            }
            val ek = X25519.generate()
            val ts = clock.now()
            val proof = ContactProof.create(pw, them, keys.identity, ek.public.toHex(), ts)
            contacts.upsert(
                ContactEntity(
                    id = them.sign, dhKey = them.dh, inboxKey = them.inbox,
                    displayName = existing?.displayName ?: ("fetch:" + them.sign.take(8)),
                    about = "", avatar = existing?.avatar, state = ContactState.OUTGOING_REQUEST.name, verified = false,
                    safetyCode = SafetyCode.compute(keys.identity, them), presence = PresenceStatus.OFFLINE.name,
                    lastSeen = null, addedAt = ts, introducedBy = null, pendingEphemeral = ek.private.toHex(),
                    theirEphemeral = null, requestedAt = ts, nickname = existing?.nickname,
                ),
            )
            send(them.target(), Frame.ContactRequest(identity.profileW(), ek.public.toHex(), proof, ts), null)
        }
    }

    suspend fun acceptContact(contactId: String): Unit = phone?.let { it.ask(Act.Accept(contactId)); Unit } ?: locked {
        val c = contacts.get(contactId) ?: throw FetchException("Request not found")
        val theirEk = c.theirEphemeral ?: throw FetchException("Request is incomplete")
        establishAsAccepter(c, theirEk, groupId = null)
    }

    suspend fun declineContact(contactId: String): Unit = phone?.let { it.ask(Act.Decline(contactId)); Unit } ?: locked {
        contacts.delete(contactId)
    }

    suspend fun blockContact(contactId: String): Unit = phone?.let { it.ask(Act.Block(contactId)); Unit } ?: locked {
        contacts.setState(contactId, ContactState.BLOCKED.name)
        sessions.delete(contactId)
        stories.deleteOf(contactId)
        stories.deleteNotesOf(contactId)
        stories.deleteStreak(contactId)
        storyFiles?.tidy()
    }

    suspend fun setVerified(contactId: String, verified: Boolean) {
        contacts.setVerified(contactId, verified)
        phone?.let { return it.tell(Act.Verified(contactId, verified)) }
        if (verified) locked { systemMessage(dmId(contactId), SystemEvent.VERIFIED, "Safety code verified") }
    }

    private suspend fun Batch.establishAsAccepter(c: ContactEntity, theirEkHex: String, groupId: String?, seen: Map<String, Long> = emptyMap()) {
        val keys = identity.keys()
        val ek = X25519.generate()
        val theirs = c.identityW()
        val root = SessionSetup.rootForAccepter(keys.dhPrivate, ek.private, theirs.dh.hexToBytes(), theirEkHex.hexToBytes())
        val ad = SessionSetup.associatedData(requester = theirs, accepter = keys.identity)
        val state = DoubleRatchet.initReceiver(root, ek.private, ek.public, ad)
        saveSession(c.id, state)
        contacts.upsert(c.copy(state = ContactState.ACCEPTED.name, theirEphemeral = null, pendingEphemeral = null))
        send(c.target(), Frame.ContactAccept(identity.profileW(), ek.public.toHex(), theirEkHex, seen), null)
        onSessionEstablished(c.copy(state = ContactState.ACCEPTED.name), groupId)
    }

    @Suppress("UNUSED_PARAMETER")
    private suspend fun Batch.onSessionEstablished(c: ContactEntity, groupId: String?) {
        // People met through a group get a DM conversation once somebody actually writes.
        if (c.introducedBy == null) ensureDirectConversation(c)
        drainParked("session:${c.id}")
        // A brand-new contact has never heard our presence. Whoever accepted can't say it yet: that happens in flushPending.
        sendToContact(c, content(dmId(c.id), 0, presenceBody(inForeground || elsewhere)), null)
    }

    /** Opens (creating if needed) the direct conversation with a contact. */
    suspend fun openDirect(contactId: String): String = phone?.let { p -> dmId(contactId).also { if (conversations.get(it) == null) p.ask(Act.OpenDirect(contactId)) } } ?: locked {
        val c = contacts.get(contactId) ?: throw FetchException("Contact not found")
        ensureDirectConversation(c)
        dmId(contactId)
    }

    private suspend fun ensureDirectConversation(c: ContactEntity) {
        if (conversations.get(dmId(c.id)) == null) {
            conversations.upsert(
                ConversationEntity(
                    id = dmId(c.id), type = ConversationType.DIRECT.name, title = c.displayName, avatar = null,
                    peerId = c.id, lastMessageAt = clock.now(),
                    disappearingSeconds = settings.current().defaultDisappearingSeconds,
                ),
            )
            insertSystem(dmId(c.id), null, "End-to-end encrypted. Compare safety codes to verify.")
        }
    }

    // ───────────────────────── incoming ─────────────────────────

    private suspend fun handleEvent(ev: NostrEvent) {
        if (ev.tag("p") != identity.keys().identity.inbox) return
        if (events.markProcessed(ProcessedEventEntity(ev.id, clock.now())) == -1L) return
        val opened = try {
            Envelope.open(identity.keys(), ev.content)
        } catch (e: ProtocolException) {
            trace { "drop ${ev.id.take(8)}: ${e.message}" }
            return
        }
        // Not under the lock: a large copy must not hold up messages.
        (opened.frame as? Frame.Link)?.let { computers?.onPiece(opened.from, it.data); return }
        trace { "recv ${ev.id.take(8)} ${opened.frame::class.simpleName} from ${opened.from.sign.take(8)}" }
        try {
            locked { handleFrame(opened.from, opened.frame, ev.id, opened.timestamp) }
        } catch (e: Exception) {
            trace { "handle ${ev.id.take(8)} failed: $e" }
            throw e
        }
    }

    private suspend fun Batch.handleFrame(from: IdentityW, frame: Frame, eventId: String, sentAt: Long) {
        val existing = contacts.get(from.sign)
        if (existing?.state == ContactState.BLOCKED.name) return
        when (frame) {
            is Frame.ContactRequest -> onContactRequest(from, frame, existing)
            is Frame.ContactAccept -> onContactAccept(from, frame, existing)
            is Frame.GroupSessionInit -> onGroupSessionInit(from, frame, existing, eventId)
            is Frame.Ratchet -> onRatchet(from, frame, existing, eventId, sentAt)
            is Frame.Renew -> onRenew(from, frame, existing)
            is Frame.GroupMessage -> onGroupMessage(from, frame, eventId)
            is Frame.GroupState -> applyGroupState(frame.group, from)
            is Frame.GroupLeave -> onGroupLeave(from, frame.groupId)
            is Frame.ServerChunk -> afterCommit += { rooms?.onFrame(from, frame) }
            is Frame.Call -> afterCommit += { calls?.onSignal(from, frame.signal) }
            is Frame.Peer -> afterCommit += { peers?.onPeer(from, frame.signal) }
            is Frame.Link -> Unit
        }
    }

    private suspend fun Batch.onContactRequest(from: IdentityW, f: Frame.ContactRequest, existing: ContactEntity?) {
        if (!ContactProof.verify(identity.passwordKey(), from, f.ephemeral, f.timestamp, f.proof)) {
            trace { "contact request from ${from.sign.take(8)}: wrong password" }
            return
        }
        // Both sides added each other at once: the lower key accepts, the other waits.
        if (existing?.state == ContactState.OUTGOING_REQUEST.name && from.sign > me) return
        val c = ContactEntity(
            id = from.sign, dhKey = from.dh, inboxKey = from.inbox,
            displayName = f.profile.name.take(64), about = f.profile.about.take(280), avatar = f.profile.avatar, lookJson = f.profile.look?.json(),
            state = ContactState.INCOMING_REQUEST.name, verified = existing?.verified ?: false,
            safetyCode = SafetyCode.compute(identity.keys().identity, from), presence = PresenceStatus.OFFLINE.name,
            lastSeen = null, addedAt = existing?.addedAt ?: clock.now(), introducedBy = null,
            pendingEphemeral = null, theirEphemeral = f.ephemeral, requestedAt = f.timestamp, nickname = existing?.nickname,
        )
        if (existing?.state == ContactState.OUTGOING_REQUEST.name) {
            contacts.upsert(c)
            establishAsAccepter(c, f.ephemeral, null)
            return
        }
        contacts.upsert(c)
        afterCommit += { notifier.contactRequest(c.id, c.displayName); line.tell(LinkMsg.News.Kind.CONTACT, c.id, c.displayName) }
    }

    private suspend fun Batch.onContactAccept(from: IdentityW, f: Frame.ContactAccept, existing: ContactEntity?) {
        val c = existing ?: return
        val myEkPriv = c.pendingEphemeral?.hexToBytes() ?: return
        if (X25519.publicFrom(myEkPriv).toHex() != f.requestEphemeral) return
        val keys = identity.keys()
        val root = SessionSetup.rootForRequester(keys.dhPrivate, myEkPriv, from.dh.hexToBytes(), f.ephemeral.hexToBytes())
        val ad = SessionSetup.associatedData(requester = keys.identity, accepter = from)
        var state = DoubleRatchet.initSender(root, f.ephemeral.hexToBytes(), ad)
        val renewed = c.state == ContactState.ACCEPTED.name
        val updated = c.copy(
            requestedAt = if (renewed) clock.now() else c.requestedAt,
            displayName = if (c.introducedBy == null) f.profile.name.take(64) else c.displayName,
            about = f.profile.about.take(280), avatar = f.profile.avatar ?: c.avatar, lookJson = f.profile.look?.json() ?: c.lookJson,
            state = ContactState.ACCEPTED.name, pendingEphemeral = null,
        )
        contacts.upsert(updated)
        // First message lets the accepter's ratchet start sending.
        val hello = content(dmId(c.id), 0, Body.Hello(Level.NOW, updated.speaks ?: 0))
        val (s2, msg) = DoubleRatchet.encrypt(state, encode(hello))
        state = s2
        saveSession(c.id, state)
        send(updated.target(), msg.toFrame(), hello.messageId, track = true)
        onSessionEstablished(updated, null)
        if (renewed) owed[c.id] = f.seen
        flushPending(updated)
    }

    private suspend fun Batch.onGroupSessionInit(from: IdentityW, f: Frame.GroupSessionInit, existing: ContactEntity?, eventId: String) {
        val g = conversations.get(f.groupId)?.groupJson?.let(::decodeGroup)
        if (g == null) {
            park("group:${f.groupId}", eventId, from, f)
            return
        }
        if (g.members.none { it.identity.sign == from.sign }) return
        if (sessions.get(from.sign) != null) return
        val c = existing ?: newIntroducedContact(from, f.profile.name, g)
        establishAsAccepter(c.copy(theirEphemeral = f.ephemeral), f.ephemeral, f.groupId)
    }

    private suspend fun Batch.onRatchet(from: IdentityW, f: Frame.Ratchet, contact: ContactEntity?, eventId: String, sentAt: Long) {
        val session = sessions.get(from.sign)
        if (contact == null || session == null) {
            park("session:${from.sign}", eventId, from, f)
            return
        }
        val before = decodeState(session.stateJson)
        val (after, plaintext) = try {
            DoubleRatchet.decrypt(before, RatchetMessage(f.header, f.ciphertext))
        } catch (e: Exception) {
            trace { "can't open a message from ${from.sign.take(8)}: ${e.message}" }
            // One from before the last handshake is only late, and will be asked for by its number.
            if (sentAt > (contact.requestedAt ?: 0)) askToRenew(contact)
            return
        }
        saveSession(contact.id, after)
        val content = decodeContent(plaintext) ?: return
        if (!before.canSend && after.canSend) flushPending(contact)
        applyContent(contact, content, groupId = null)
    }

    private suspend fun Batch.onGroupMessage(from: IdentityW, f: Frame.GroupMessage, eventId: String) {
        val conv = conversations.get(f.groupId) ?: return park("group:${f.groupId}", eventId, from, f)
        if (conv.left) return
        val group = conv.groupJson?.let(::decodeGroup) ?: return
        if (group.members.none { it.identity.sign == from.sign }) return
        val chainRow = groups.chain(f.groupId, from.sign)
        val chain = chainRow?.let { decodeChain(it.chainJson) }
        if (chain == null || chain.chainId != f.chainId) {
            park("chain:${f.groupId}:${from.sign}", eventId, from, f)
            requestSenderKey(f.groupId, from.sign)
            return
        }
        // The message, the key it was written with and the key we asked for all travel on their own.
        if (f.iteration < chain.start) return park("chain:${f.groupId}:${from.sign}", eventId, from, f)
        val (next, plaintext) = try {
            SenderKeys.decrypt(chain, f)
        } catch (e: Exception) {
            return
        }
        groups.upsertChain(SenderChainEntity(f.groupId, from.sign, encodeChain(next)))
        val contact = contacts.get(from.sign) ?: return
        val content = decodeContent(plaintext) ?: return
        if (content.conversationId != f.groupId) return
        applyContent(contact, content, groupId = f.groupId)
    }

    private suspend fun Batch.applyContent(sender: ContactEntity, c: Content, groupId: String?) {
        val convId = groupId ?: dmId(sender.id)
        if (c.seq > 0) {
            val row = sequences.get(convId, sender.id)
            val (state, fresh) = GapTracker.record(GapTracker.decode(row?.gapState), c.seq)
            sequences.upsert(
                SequenceEntity(convId, sender.id, GapTracker.encode(state), if (state.ahead.isEmpty()) null else (row?.lastGapSeenAt ?: clock.now()), row?.nextSendSeq ?: 1),
            )
            if (state.ahead.isNotEmpty()) hurry.trySend(Unit)
            // Acknowledge every sequenced content (also duplicates) so the sender stops re-publishing it.
            queueReceipt(sender.id, convId, c.messageId)
            if (!fresh) return
        }
        when (val b = c.body) {
            is Body.Text -> receiveMessage(sender, convId, c, MessageKind.TEXT, b.text, b.replyTo, b.threadRoot, null)
            is Body.Backdrop -> {
                queueReceipt(sender.id, convId, c.messageId)
                val named = groupIdOf(c.conversationId)
                val group = named?.takeIf { groupId == null && groups.members(it).any { m -> m.memberId == sender.id } }
                applyShared(group ?: convId, b, sender.id, sender.shownName)
            }
            is Body.Burned -> {
                queueReceipt(sender.id, convId, c.messageId)
            }
            is Body.Media -> {
                val att = AttachmentJ(
                    mime = b.mime, size = b.size, durationMs = b.durationMs, width = b.width, height = b.height,
                    remoteUrl = b.url, sha256 = b.sha256, key = b.key?.b64(), waveform = b.waveform, caption = b.caption, pack = b.pack?.take(MAX_PACK),
                    localPath = b.inline?.let { mediaSink?.invoke(c.messageId, b.mime, it) },
                )
                receiveMessage(sender, convId, c, kindOf(b), b.caption, b.replyTo, b.threadRoot, att.encode())
            }
            is Body.Story -> {
                queueReceipt(sender.id, convId, c.messageId)
                onStory(sender, b)
            }
            is Body.StoryGone -> {
                queueReceipt(sender.id, convId, c.messageId)
                b.ids.take(Body.Story.MOST).forEach { onStoryGone(sender, it) }
            }
            is Body.StorySeen -> {
                queueReceipt(sender.id, convId, c.messageId)
                b.ids.take(Body.Story.MOST).forEach { id -> if (shownTo(id, sender.id) != null || late(id, sender.id)) stories.view(StoryViewEntity(id, sender.id, clock.now())) }
            }
            is Body.StoryNote -> {
                queueReceipt(sender.id, convId, c.messageId)
                onNote(sender, b)
            }
            is Body.StoryNotes -> {
                queueReceipt(sender.id, convId, c.messageId)
                onNotes(sender, b)
            }
            is Body.StoryLike -> {
                queueReceipt(sender.id, convId, c.messageId)
                onLike(sender, b)
            }
            is Body.Streak -> {
                queueReceipt(sender.id, convId, c.messageId)
                if (isFriend(sender)) learn(sender.id, b.run)
            }
            is Body.StoryAsk -> b.ids.take(Body.Story.MOST).forEach { id -> if (shownTo(id, sender.id) != null) afterCommit += { storyAgain(id, sender.id) } }
            is Body.Edit -> messages.edit(b.target, sender.id, b.text.take(MAX_TEXT), clock.now())
            is Body.Delete -> if (messages.markDeleted(b.target, sender.id) > 0) reactions.deleteFor(listOf(b.target))
            is Body.React -> if (b.remove) reactions.delete(b.target, sender.id, b.emoji)
                else reactions.upsert(ReactionEntity(b.target, sender.id, b.emoji.take(16), clock.now()))
            is Body.Receipt -> {
                outbox.ack(b.ids, sender.id)
                val state = if (b.read) DeliveryState.READ else DeliveryState.DELIVERED
                val from = if (b.read) listOf("SENDING", "SENT", "DELIVERED", "FAILED") else listOf("SENDING", "SENT", "FAILED")
                messages.advanceState(b.ids, state.name, from)
            }
            is Body.Typing -> _typing.update { all ->
                val conv = (all[convId] ?: emptyMap()).toMutableMap()
                if (b.active) conv[sender.shownName] = clock.now() + 6_000 else conv.remove(sender.shownName)
                all + (convId to conv)
            }
            is Body.Presence -> {
                val status = runCatching { PresenceStatus.valueOf(b.status) }.getOrDefault(PresenceStatus.OFFLINE)
                // While someone is around, lastSeen tracks their latest heartbeat so a silent app can expire.
                val seen = if (status == PresenceStatus.OFFLINE) b.lastSeen ?: sender.lastSeen else clock.now()
                trace { "presence ${status.name} from ${sender.id.take(6)}" }
                contacts.setPresence(sender.id, status.name, seen)
            }
            is Body.ResendRequest -> if (b.sender == me) {
                // Requests ride the pairwise channel but may be about a group: trust the named conversation
                // only if it's a group we both belong to.
                // DM ids are local ("dm:" + the other side's key), so only a group id is taken from the request.
                val named = groupIdOf(c.conversationId)
                val target = if (groupId == null && named != null) {
                    conversations.get(named)?.groupJson?.let(::decodeGroup)
                        ?.takeIf { g -> g.members.any { it.identity.sign == sender.id } }?.id
                } else convId
                trace { "resend ${b.from}..${b.to} in ${target?.take(6)} to ${sender.id.take(6)}" }
                if (target != null) resend(sender, target, b.from, b.to)
            }
            is Body.DisappearingTimer -> {
                conversations.setDisappearing(convId, b.seconds)
                systemMessage(convId, SystemEvent.DISAPPEARING_CHANGED, "${sender.shownName} set disappearing messages to ${formatDuration(b.seconds)}")
            }
            is Body.Screenshot -> systemMessage(convId, SystemEvent.SCREENSHOT, "${sender.shownName} took a screenshot of this conversation")
            is Body.ProfileUpdate -> {
                contacts.upsert(sender.copy(displayName = b.profile.name.take(64), about = b.profile.about.take(280), avatar = b.profile.avatar, lookJson = b.profile.look?.json()))
                conversations.get(dmId(sender.id))?.let { conversations.upsert(it.copy(title = b.profile.name.take(64))) }
            }
            is Body.ProfilePart -> if ((b.data?.size ?: 0) <= Body.ProfilePart.MAX) when (b.kind) {
                Body.ProfilePart.BANNER -> contacts.setBanner(sender.id, b.data)
                Body.ProfilePart.MOTION -> contacts.setMotion(sender.id, b.data)
            }
            is Body.Hello -> {
                queueReceipt(sender.id, convId, c.messageId)
                onLevel(sender, b)
            }
            is Body.SenderKeyDistribution -> {
                val g = conversations.get(b.groupId)?.groupJson?.let(::decodeGroup)
                // Relays don't keep order: the key can beat the group state here. Keep it; membership is
                // checked again for every group message, so a key alone never lets anyone into a group.
                if (g != null && g.members.none { it.identity.sign == sender.id }) return
                trace { "sender key ${b.groupId.take(6)}/${sender.id.take(6)}${if (g == null) " (before group state)" else ""}" }
                groups.upsertChain(SenderChainEntity(b.groupId, sender.id, encodeChain(SenderKeys.take(groups.chain(b.groupId, sender.id)?.let { decodeChain(it.chainJson) }, b))))
                drainParked("chain:${b.groupId}:${sender.id}")
            }
            is Body.SenderKeyRequest -> {
                val g = conversations.get(b.groupId)?.takeIf { !it.left }?.groupJson?.let(::decodeGroup) ?: return
                if (g.members.none { it.identity.sign == sender.id }) return
                val chain = myChain(b.groupId) ?: return
                trace { "re-sending sender key ${b.groupId.take(6)} to ${sender.id.take(6)}" }
                distributeChain(b.groupId, chain, listOf(sender.id))
            }
            is Body.GroupState -> applyGroupState(b.group, sender.identityW())
            is Body.GroupLeave -> onGroupLeave(sender.identityW(), b.groupId)
            // Rooms only; they never arrive over a contact's session.
            is Body.Poll, is Body.Vote, is Body.Pin, is Body.Sticker, is Body.Asset, is Body.Notice -> Unit
        }
    }

    private val packs = PackNews()

    private suspend fun Batch.receiveMessage(
        sender: ContactEntity, convId: String, c: Content, kind: MessageKind, body: String,
        replyTo: String?, threadRoot: String?, attachment: String?,
    ) {
        val now = clock.now()
        if (conversations.get(convId) == null && groupIdOf(convId) == null) ensureDirectConversation(sender)
        val conv = conversations.get(convId) ?: return
        val m = MessageEntity(
                id = c.messageId, conversationId = convId, senderId = sender.id, mine = false, kind = kind.name,
                body = body.take(MAX_TEXT), createdAt = c.sentAt.coerceAtMost(now), receivedAt = now,
                state = DeliveryState.RECEIVED.name, replyToId = replyTo, threadRootId = threadRoot,
                expiresIn = c.expiresIn, attachmentJson = attachment, seq = c.seq,
            ).effects(c.body)
        if (messages.insert(m) == -1L) return
        conversations.touch(convId, c.sentAt.coerceAtMost(now))
        _typing.update { all -> all[convId]?.let { all + (convId to (it - sender.shownName)) } ?: all }
        if (activeConversation == convId) {
            afterCommit += { markRead(convId) }
        } else if (!conv.muted) {
            val s = settings.current()
            val title = if (conv.type == ConversationType.GROUP.name) conv.title else sender.shownName
            if (packs.heard(c.body)) return
            val said = previewOf(kind.name, body, m.fx, pack = c.body.packed).orEmpty()
            val text = if (conv.type == ConversationType.GROUP.name) "${sender.shownName}: $said" else said
            afterCommit += {
                line.tell(LinkMsg.News.Kind.MESSAGE, convId, title, text, thread = threadRoot)
                if (s.notificationsEnabled) notifier.message(convId, title, if (s.notificationPreview) text else "New message", sender.avatar, threadRoot)
            }
        }
    }

    // ───────────────────────── outgoing ─────────────────────────

    suspend fun sendText(
        conversationId: String, text: String, replyTo: String? = null, threadRoot: String? = null, fx: Fx? = null, forwarded: Boolean = false,
    ): String {
        val clean = (if (fx == null) text else Fx.fallback(fx, text)).trim().take(MAX_TEXT)
        if (clean.isEmpty()) throw FetchException("Message is empty")
        return sendMessage(conversationId, MessageKind.TEXT, clean, replyTo, threadRoot, null, Body.Text(clean, replyTo, threadRoot, fxw = fx?.wire(), forwarded = forwarded))
    }

    // ───────────────────────── shared background ─────────────────────────

    /**
     * Sets the background everybody in the chat may use. [value] is a preset, or empty with a [picture]; both empty removes it.
     * Without a [look] the colours and the dimming stay as they are.
     */
    suspend fun setShared(conversationId: String, value: String, picture: Body.Media? = null, localPath: String? = null, look: ChatLook? = null): Unit = phone?.let { it.ask(Act.Share(conversationId, value, picture, look)); Unit } ?: locked {
        val conv = conversations.get(conversationId) ?: return@locked
        if (conv.left) throw FetchException("You're no longer in this group")
        val b = Body.Backdrop(value, maxOf(clock.now(), conv.sharedAt + 1), picture, look?.clean() ?: ChatLook.read(conv.sharedLook))
        applyShared(conversationId, b, me, "You", localPath)
        val c = content(conversationId, 0, b)
        deliver(conv, c, c.messageId)
    }

    private suspend fun applyShared(convId: String, b: Body.Backdrop, by: String, name: String, localPath: String? = null) {
        if (b.at > clock.now() + 10 * 60_000) return
        val conv = conversations.get(convId) ?: return
        val look = b.look?.clean()?.write() ?: if (b.look == null) conv.sharedLook else null
        val stored = when {
            // Only the look around it is new.
            b.picture?.let { samePicture(conv, it) } == true -> conv.sharedBackground
            localPath != null -> "image:$localPath"
            b.picture != null -> REMOTE + WireJson.encodeToString(Body.serializer(), b.picture!!)
            else -> b.value.take(64).takeIf { it.isNotEmpty() && !it.startsWith("image:") }
        }
        // Small ones travel inside the message and are read from their file again. Kept here they would go to a linked computer with every message.
        val source = b.picture?.takeIf { it.url != null }?.let { WireJson.encodeToString(Body.serializer(), it) }
        if (conversations.setShared(convId, stored, look, source, b.at, by) == 0) return
        // Known only to be passed on to people who join later.
        shared[convId] = b
        if (conv.sharedBackground != stored) {
            systemMessage(convId, SystemEvent.BACKGROUND, if (stored == null) "$name removed the shared background" else "$name set a shared background")
        } else if (conv.sharedLook != look) systemMessage(convId, SystemEvent.BACKGROUND, "$name changed how this chat looks")
    }

    private fun samePicture(conv: ConversationEntity, p: Body.Media): Boolean {
        val held = conv.sharedBackground?.takeIf { it.startsWith("image:") }?.let { File(it.removePrefix("image:").substringBefore('?')) } ?: return false
        val small = p.inline
        return if (small != null) held.length() == small.size.toLong() && held.readBytes().contentEquals(small)
        else p.sha256 != null && held.exists() && pictureOf(conv.sharedPicture)?.sha256 == p.sha256
    }

    private fun pictureOf(text: String?): Body.Media? = text?.let { runCatching { WireJson.decodeFromString(Body.serializer(), it) }.getOrNull() } as? Body.Media

    private val shared = java.util.concurrent.ConcurrentHashMap<String, Body.Backdrop>()

    // ───────────────────────── stories ─────────────────────────

    /** Accepted by us and no mere member of a group we are in, unless we wrote to them ourselves. */
    private suspend fun isFriend(c: ContactEntity) = c.state == ContactState.ACCEPTED.name && (c.introducedBy == null || messages.wroteTo(dmId(c.id)))

    /** Those a story of ours can be shown to. */
    suspend fun friends(): List<String> = contacts.accepted().filter { isFriend(it) }.map { it.id }

    /** Shows [b] to all friends except [hidden], who are remembered for the next one. */
    suspend fun postStory(b: Body.Story, hidden: List<String> = emptyList()) {
        // Which day it counts for is decided once, so the clock is looked at right before.
        if (b.moment != null && phone == null) storyFiles?.askTime()
        postNow(b, hidden)
    }

    private suspend fun postNow(b: Body.Story, hidden: List<String>): Unit = locked {
        val now = clock.now()
        var clean = b.clean(now) ?: throw FetchException("This story can't be shared")
        if (stories.get(b.id) != null) return@locked
        if (stories.count(me, now) >= Body.Story.MOST) throw FetchException("${Body.Story.MOST} stories at a time are the most. Delete one first")
        var before = emptyList<String>()
        var replaced = emptyList<String>()
        if (clean.moment != null) {
            phone?.needs(MOMENTS_SINCE)
            val run = Streaks.posted(streak(me), today().number)
            // One a day: a second one takes the place of the first.
            before = stories.of(me, now).filter { story(it)?.moment?.day == run.last }.map { it.id }
            // Until midnight. The minute is for clocks that differ: over before it began it would be no story at all.
            clean = clean.copy(moment = MomentW(run.last, run), until = minOf(clean.until, maxOf(Streaks.end(run.last), now + 60_000)))
            // It takes the place of the first one in the archive as well.
            // Nobody needs to be reminded of it any more.
            afterCommit += { notifier.cancelStory(MOMENTS, hearts = false) }
            if (phone == null) { keep(me, run); replaced = stories.keptOf(run.last); stories.dropKeptOf(run.last) }
        }
        clean = clean.copy(notes = true)
        forget((before + replaced).distinct())
        stories.put(StoryEntity(b.id, me, mine = true, at = clean.at, until = clean.until, seen = true, hidden = hidden.joinToString("\n"), body = json(clean)))
        // With a clock of ours that is ahead it would seem to be from after its day.
        if (phone == null) archive(clean.moment?.takeIf { Streaks.day(clean.at) > it.day }?.let { clean.copy(at = minOf(time(), Streaks.end(it.day) - 1)) } ?: clean)
        contacts.setNoStories(hidden)
        // Made on a linked computer, its files aren't here yet.
        afterCommit += { storyFiles?.arrived(b.id) }
        // The phone may hear of it only after midnight, and then it counts for that day. When it ends is for the phone to say.
        phone?.let { it.tell(Act.PostStory(clean.copy(until = b.until), hidden)); return@locked }
        friends(hidden).forEach { c -> sendStory(c, clean); if (before.isNotEmpty() && c.modern) tellTracked(c, Body.StoryGone(before)) }
    }

    /** Our photo of the day stays with us. On a linked computer the phone says what is in the archive, since it decides which day counts. */
    private suspend fun archive(b: Body.Story) { b.moment?.let { stories.keep(KeptPhotoEntity(b.id, it.day, b.at, json(b))) } }

    /**
     * No photo belongs to a day that was over when it was taken. One that says so was filed by a wrong clock, or by a
     * version that had other days: it moves to its own day, and that day counts for the run.
     */
    private suspend fun refile(): Unit = locked {
        val today = today().number
        val all = stories.allKept()
        val taken = all.mapTo(HashSet()) { it.day }
        var run = streak(me)
        val before = run
        // The latest first, so that it makes room for the one before.
        all.forEach { k ->
            val day = Streaks.day(k.at)
            if (day <= k.day || day > today || day in taken) return@forEach
            val b = runCatching { WireJson.decodeFromString(Body.serializer(), k.body) }.getOrNull() as? Body.Story ?: return@forEach
            val m = b.moment ?: return@forEach
            taken -= k.day; taken += day
            stories.refile(k.id, day, json(b.copy(moment = m.copy(day = day))))
            // The same photo may still be up.
            stories.get(k.id)?.let { s -> story(s)?.let { up -> stories.put(s.copy(body = json(up.copy(moment = up.moment?.copy(day = day))))) } }
        }
        // Only what carries on where the run ends: a day that was missed stays missed.
        taken.filter { it <= today }.sorted().forEach { day -> run?.takeIf { it.log.isNotEmpty() && !it.lost && it.last == day - 1 }?.let { run = Streaks.posted(it, day) } }
        val now = run ?: return@locked
        if (now == before) return@locked
        keep(me, now)
        friends(emptyList()).forEach { c -> if (c.modern && c.noStories != true) tellTracked(c, Body.Streak(now)) }
    }

    /** Takes a photo out of the archive. Today's is still up, so it goes everywhere it is shown. */
    suspend fun dropKept(id: String) {
        if (story(stories.get(id))?.moment?.let { it.day >= today().number } == true) return dropStory(id)
        phone?.let { it.needs(ARCHIVE_SINCE); it.ask(Act.DropKept(id)) }
        locked { stories.dropKept(id); forget(listOf(id)) }
    }

    private suspend fun friends(hidden: List<String>) = contacts.accepted().filter { it.id !in hidden && isFriend(it) }

    /** They know comments and photos of the day. */
    private val ContactEntity.modern: Boolean get() = (speaks ?: 0) >= Level.MOMENTS

    private suspend fun Batch.sendStory(c: ContactEntity, b: Body.Story) {
        // An older version would take it for an ordinary story.
        if (b.moment == null || c.modern) sendToContact(c, Content(b.id, dmId(c.id), 0, clock.now(), b), b.id)
    }

    private suspend fun Batch.tellTracked(c: ContactEntity, b: Body) = content(dmId(c.id), 0, b).let { sendToContact(c, it, it.messageId) }

    /** Everything of ours that is up, for somebody new, or somebody whose version can show it only now. */
    private suspend fun Batch.showAll(c: ContactEntity) {
        if (!isFriend(c) || c.noStories == true) return
        stories.mine(clock.now()).forEach { s ->
            if (c.id in s.hidden.lines()) return@forEach
            sendStory(c, story(s) ?: return@forEach)
            if (c.modern) stories.notes(s.id).filter { !it.gone && it.byId != c.id }.chunked(20).forEach { tellTracked(c, Body.StoryNotes(s.id, it.map(::noteW))) }
        }
    }

    /** Ours goes everywhere it is shown. Somebody else's can only be looked at. */
    suspend fun dropStory(id: String): Unit = locked {
        val s = stories.get(id)?.takeIf { it.mine } ?: return@locked
        val moment = story(s)?.moment
        stories.dropKept(id)
        forget(listOf(id))
        phone?.let { it.tell(Act.DropStory(id)); return@locked }
        val run = if (moment == null) null else streak(me)?.let { Streaks.withdrawn(it, moment.day, today().number) }?.also { keep(me, it) }
        // Everybody who may have it. Whoever was left out doesn't learn that there was one.
        friends(s.hidden.lines()).forEach { c ->
            if (moment != null && !c.modern) return@forEach
            tellTracked(c, Body.StoryGone(listOf(id)))
            if (run != null) tellTracked(c, Body.Streak(run))
        }
    }

    suspend fun seenStory(id: String): Unit = locked {
        val s = stories.get(id) ?: return@locked
        if (s.mine || stories.saw(id) == 0) return@locked
        phone?.let { it.tell(Act.SeenStory(id)); return@locked }
        if (story(s)?.moment != null) (streak(me) ?: StreakW()).let { keep(me, it.copy(seen = it.seen + 1)) }
        if (!settings.current().sendReadReceipts) return@locked
        contacts.get(s.authorId)?.let { c -> content(dmId(c.id), 0, Body.StorySeen(listOf(id))).let { sendToContact(c, it, it.messageId) } }
    }

    /** The media server has lost its files: asks the author, not too often. */
    suspend fun askStory(id: String): Unit = locked {
        val s = stories.get(id)?.takeIf { !it.mine && phone == null } ?: return@locked
        if (!onceIn(STORY_ASK, "ask:$id")) return@locked
        contacts.get(s.authorId)?.let { c -> sendToContact(c, content(dmId(c.id), 0, Body.StoryAsk(listOf(id))), null) }
    }

    private suspend fun Batch.onStory(from: ContactEntity, b: Body.Story) {
        val now = clock.now()
        if (!isFriend(from)) return
        val clean = b.clean(now)?.let { it.copy(notes = it.notes || from.modern) }
        if (clean == null) {
            // Their photo is over, but the day still counts.
            b.moment?.let { learn(from.id, it.run) }
            return
        }
        clean.moment?.let { m ->
            // One a day, whatever their version says. The later one stays.
            val others = stories.of(from.id, now).filter { it.id != b.id && story(it)?.moment?.day == m.day }
            if (others.any { it.at > clean.at }) return
            others.forEach { stories.put(it.copy(gone = true, body = "")) }
            stories.deleteNotes(others.map { it.id })
            learn(from.id, m.run)
        }
        val had = stories.get(b.id)
        if (had != null) {
            if (had.gone || had.authorId != from.id || had.body == json(clean)) return
            stories.put(had.copy(body = json(clean)))
        } else {
            if (stories.count(from.id, now) >= Body.Story.MOST) return
            stories.put(StoryEntity(b.id, from.id, mine = false, at = clean.at, until = clean.until, body = json(clean)))
        }
        afterCommit += { storyFiles?.arrived(b.id) }
    }

    private suspend fun onStoryGone(from: ContactEntity, id: String) {
        if (id.length != 32) return
        val had = stories.get(id)
        if (had != null && had.authorId != from.id) return
        // The story itself may still be on its way.
        if (had == null && stories.count(from.id, clock.now()) >= 2 * Body.Story.MOST) return
        stories.put(StoryEntity(id, from.id, mine = false, at = clock.now(), until = clock.now() + Body.Story.LONGEST, gone = true, body = ""))
        stories.deleteNotes(listOf(id))
        storyFiles?.tidy()
    }

    /** Our story [id], if [who] may see it. */
    private suspend fun shownTo(id: String, who: String): StoryEntity? = stories.get(id)?.takeIf { it.mine && !it.gone && it.until > clock.now() && who !in it.hidden.lines() }

    /**
     * Whether [who] may still have something to say about our photo of the day [id], which is only in the archive by now:
     * they wrote it in time, and one of the two phones was off. Nobody else hears of it any more.
     */
    private suspend fun late(id: String, who: String): Boolean {
        val k = stories.kept(id) ?: return false
        return time() < Streaks.end(k.day) + 2 * Streaks.DAY && stories.get(id)?.let { who in it.hidden.lines() } != true
    }

    private suspend fun storyAgain(id: String, who: String) {
        if (!onceIn(STORY_ASK, "again:$id:$who")) return
        val b = story(stories.get(id)) ?: return
        // For the next one who asks it is enough to be told where the files are now.
        val fresh = if (onceIn(STORY_ASK, "upload:$id")) storyFiles?.again(b) ?: return else b
        locked {
            val now = shownTo(id, who) ?: return@locked
            if (fresh != b) stories.put(now.copy(body = json(fresh)))
            contacts.get(who)?.let { sendStory(it, fresh) }
        }
    }

    /** What was said about a photo and who liked it stays for as long as the photo is in the archive. */
    private suspend fun forget(ids: List<String>) {
        if (ids.isEmpty()) return
        // A linked computer may not have heard yet that one of ours is in the archive. The phone says what goes.
        val stay = stories.keptIds().toSet() + if (phone != null) stories.ours().map { it.id } else emptyList()
        val over = ids.filter { it !in stay }
        stories.delete(ids)
        stories.deleteViews(over)
        stories.deleteNotes(over)
        if (phone == null) stories.deleteStrayNotes(clock.now() - 2 * 86_400_000L)
        outbox.deleteForMessages(ids)
        storyFiles?.tidy()
    }

    // ───────────────────────── what a friend's version knows ─────────────────────────

    /** After an update friends hear once what this version understands. Those who updated earlier then send again what they had to leave out. */
    private suspend fun tellLevel() = locked {
        val link = db.link()
        if (link.state(TOLD) == Level.NOW.toString()) return@locked
        friends(emptyList()).forEach { hello(it) }
        link.setState(TOLD, Level.NOW.toString())
    }

    /** Stories from before 1.3.3 don't say that they take comments and hearts, but they do as soon as their author has a version that passes them on. */
    private suspend fun openUp() = locked { stories.live(clock.now()).forEach { s -> if (s.mine || contacts.get(s.authorId)?.modern == true) openUp(s) } }

    private suspend fun Batch.openUp(s: StoryEntity) {
        val b = story(s)?.takeIf { !it.notes }?.copy(notes = true) ?: return
        stories.put(s.copy(body = json(b)))
        // Friends with 1.3.3 only go by what the story itself says.
        if (s.mine) friends(s.hidden.lines()).forEach { c -> if (c.modern) sendStory(c, b) }
    }

    private suspend fun Batch.hello(c: ContactEntity) = tellTracked(c, Body.Hello(Level.NOW, c.speaks ?: 0))

    private suspend fun Batch.onLevel(from: ContactEntity, b: Body.Hello) {
        if (b.v <= 0) return
        val had = from.speaks ?: 0
        val now = from.copy(speaks = b.v)
        if (b.v != had) contacts.setSpeaks(from.id, b.v)
        // They don't know ours yet.
        if (b.known < Level.NOW && isFriend(now)) hello(now)
        if (b.v > had) { stories.live(clock.now()).forEach { if (it.authorId == from.id) openUp(it) }; showAll(now) }
    }

    // ───────────────────────── comments ─────────────────────────

    /** Writes under a story. Its author passes it on to everybody else who sees it. */
    suspend fun comment(storyId: String, text: String, tags: List<TagW> = emptyList(), id: String = newId()): Unit = locked {
        if (stories.note(id) != null) return@locked
        val now = clock.now()
        val s = stories.get(storyId)?.takeIf { !it.gone && it.until > now } ?: throw FetchException("It isn't there any more")
        phone?.needs(MOMENTS_SINCE)
        if (story(s)?.notes != true) throw FetchException("Comments work once they have updated Fetch")
        val clean = text.trim().take(NoteW.MAX)
        if (clean.isEmpty()) return@locked
        val lead = text.length - text.trimStart().length
        val named = TagW.clean(clean, tags.map { it.copy(from = it.from - lead, to = it.to - lead) })
        val there = stories.notes(storyId)
        if (there.count { it.byId == me } >= NoteW.EACH || there.size >= NoteW.MOST) throw FetchException("There is no room for more comments")
        val n = StoryNoteEntity(id, storyId, s.authorId, me, identity.identity.value?.profile?.displayName.orEmpty(), now, clean, tags = tagsJson(named))
        stories.put(n)
        phone?.let { it.tell(Act.Comment(storyId, id, clean, named)); return@locked }
        if (s.mine) pass(s, listOf(n))
        else contacts.get(s.authorId)?.let { tellTracked(it, Body.StoryNote(storyId, id, now, clean, named)) }
    }

    /** Ours, or any under a story of ours. */
    suspend fun dropComment(id: String): Unit = locked {
        val n = stories.note(id)?.takeIf { !it.gone } ?: return@locked
        val own = n.authorId == me
        if (!own && n.byId != me) return@locked
        stories.put(n.copy(gone = true, text = ""))
        phone?.let { it.tell(Act.DropComment(id)); return@locked }
        if (own) stories.get(n.storyId)?.let { pass(it, gone = listOf(id)) }
        else contacts.get(n.authorId)?.let { tellTracked(it, Body.StoryNote(n.storyId, id, clock.now())) }
    }

    suspend fun likeStory(id: String, on: Boolean): Unit = locked {
        val s = stories.get(id)?.takeIf { !it.mine && !it.gone } ?: return@locked
        phone?.needs(MOMENTS_SINCE)
        if (story(s)?.notes != true || stories.like(id, on) == 0) return@locked
        phone?.let { it.tell(Act.LikeStory(id, on)); return@locked }
        contacts.get(s.authorId)?.let { tellTracked(it, Body.StoryLike(id, on)) }
    }

    /** To everybody who sees our story [s], apart from whoever wrote it. */
    private suspend fun Batch.pass(s: StoryEntity, notes: List<StoryNoteEntity> = emptyList(), gone: List<String> = emptyList(), except: String? = null) =
        friends(s.hidden.lines()).forEach { c -> if (c.modern && c.id != except) tellTracked(c, Body.StoryNotes(s.id, notes.map(::noteW), gone)) }

    private fun noteW(n: StoryNoteEntity) = NoteW(n.id, n.byId?.let { NoteW.tag(n.storyId, it) }.orEmpty(), n.name, n.at, n.text, tagsOf(n))

    private fun tagsJson(tags: List<TagW>) = tags.takeIf { it.isNotEmpty() }?.let { WireJson.encodeToString(ListSerializer(TagW.serializer()), it) }
    private fun tagsOf(n: StoryNoteEntity): List<TagW> = n.tags?.let { runCatching { WireJson.decodeFromString(ListSerializer(TagW.serializer()), it) }.getOrNull() }.orEmpty()
    private fun namesMe(story: String, tags: List<TagW>) = NoteW.tag(story, me).let { m -> tags.any { it.who == m } }

    private suspend fun Batch.onNote(from: ContactEntity, b: Body.StoryNote) {
        val s = shownTo(b.story, from.id)
        if (s == null && !late(b.story, from.id)) return
        val had = stories.note(b.id)
        if (b.text.isBlank()) {
            if (had != null && (had.byId != from.id || had.gone)) return
            // Taken back before it got here.
            stories.put((had ?: StoryNoteEntity(b.id.take(64), b.story, me, from.id, "", clock.now(), "")).copy(gone = true, text = ""))
            if (s != null) pass(s, gone = listOf(b.id), except = from.id)
            return
        }
        val there = stories.notes(b.story)
        if (had != null || b.id.length > 64 || there.count { it.byId == from.id } >= NoteW.EACH || there.size >= NoteW.MOST) return
        val n = StoryNoteEntity(b.id, b.story, me, from.id, from.displayName, b.at.coerceAtMost(clock.now()), b.text.trim().take(NoteW.MAX)).let { it.copy(tags = tagsJson(TagW.clean(it.text, b.tags))) }
        stories.put(n)
        if (s == null) return
        pass(s, listOf(n), except = from.id)
        tellAbout(s, if (namesMe(s.id, tagsOf(n))) "${from.shownName} mentioned you" else "${from.shownName} commented", n.text)
    }

    private suspend fun Batch.onNotes(from: ContactEntity, b: Body.StoryNotes) {
        if (!isFriend(from) || b.story.length != 32) return
        // The story may still be on its way. Under one of somebody else's they have no say.
        val s = stories.get(b.story)
        if (s != null && (s.authorId != from.id || s.gone)) return
        val there = stories.notes(b.story).associateBy { it.id }
        // Who hides behind the marks: only people we know ourselves.
        val people = if (b.notes.isEmpty()) emptyMap() else (contacts.all().map { it.id } + me).associateBy { NoteW.tag(b.story, it) }
        b.notes.take(NoteW.MOST - there.size).forEach { n ->
            if (n.id in there || n.id.length > 64 || n.text.isBlank() || stories.note(n.id) != null) return@forEach
            val by = people[n.by]
            val text = n.text.take(NoteW.MAX)
            val tags = TagW.clean(text, n.tags)
            val at = n.at.coerceAtMost(clock.now())
            stories.put(StoryNoteEntity(n.id, b.story, from.id, by, n.name.take(64), at, text, byTag = n.by.takeIf { by == null && it.length == 24 }, tags = tagsJson(tags)))
            // Whoever just became a friend gets old ones as well, and those are no news.
            if (s != null && by != me && namesMe(b.story, tags) && at > clock.now() - Streaks.DAY) tellAbout(s, "${by?.let { contacts.get(it)?.shownName } ?: n.name.take(64).ifBlank { "Somebody" }} mentioned you", text)
        }
        b.gone.take(NoteW.MOST).forEach { id ->
            val had = stories.note(id)
            if (had != null && (had.storyId != b.story || had.authorId != from.id) || had == null && (id.length > 64 || there.size > 2 * NoteW.MOST)) return@forEach
            stories.put((had ?: StoryNoteEntity(id, b.story, from.id, null, "", clock.now(), "")).copy(gone = true, text = ""))
        }
    }

    private suspend fun Batch.onLike(from: ContactEntity, b: Body.StoryLike) {
        val s = shownTo(b.story, from.id)
        if (s == null && !late(b.story, from.id)) return
        stories.view(StoryViewEntity(b.story, from.id, clock.now()))
        if (stories.liked(b.story, from.id, b.on) > 0 && b.on && s != null) tellAbout(s, "${from.shownName} gave you a heart", if (story(s)?.moment != null) "For your photo of the day" else "For your story", heart = true)
    }

    /** What somebody is reading right now: the comments under a story, or with true who gave it a heart. */
    @Volatile var reading: Pair<String, Boolean>? = null

    /** What was said about a story has been read: its comments, or with [hearts] who gave it one. No device needs to tell of it any more. */
    suspend fun readAbout(id: String, hearts: Boolean) {
        notifier.cancelStory(id, hearts)
        phone?.let { return it.tell(Act.SeenStory(id, news = true, hearts = hearts)) }
        line.tell(LinkMsg.News.Kind.SEEN, id, story = id, heart = hearts)
    }

    /** Somebody looks at these contact requests. */
    fun sawRequests(ids: List<String>) = ids.forEach { notifier.cancel(it); line.tell(LinkMsg.News.Kind.SEEN, it) }

    private suspend fun Batch.tellAbout(s: StoryEntity, title: String, text: String, heart: Boolean = false) {
        if (reading == s.id to heart) return
        val set = settings.current()
        val moment = story(s)?.moment != null
        afterCommit += {
            // Before 1.5.2 a computer knew only the way to all photos of the day.
            line.tell(LinkMsg.News.Kind.STORY, if (moment) MOMENTS else s.id, title, text, story = s.id, heart = heart)
            if (set.notificationsEnabled) notifier.story(s.id, title, if (set.notificationPreview) text else "Open Fetch to see it", heart)
        }
    }

    // ───────────────────────── photos of the day ─────────────────────────

    /** What the media server's clock said, and when that was on one of ours that nobody can set. */
    @Volatile private var heard: Pair<Long, Long>? = null
    fun heard(time: Long) { heard = time to android.os.SystemClock.elapsedRealtime() }

    /** Days are counted by that clock, so setting the one of the phone back doesn't bring a missed day back. */
    fun time(): Long = heard?.let { (said, at) -> said + android.os.SystemClock.elapsedRealtime() - at } ?: clock.now()

    /** The day by [Streaks.ZONE], counted from 1 January 1970, and the hour. */
    data class Today(val number: Long, val hour: Int)
    fun today(at: Long = time()): Today = java.time.Instant.ofEpochMilli(at).atZone(Streaks.ZONE).let { Today(it.toLocalDate().toEpochDay(), it.hour) }

    private suspend fun streak(who: String): StreakW? = stories.streak(who)?.let { StreakW(it.fromDay, it.log, it.best, it.seen) }
    private suspend fun keep(who: String, s: StreakW) = stories.put(StreakEntity(who, s.from, s.log, s.best, s.seen))

    /** Takes over what [who] says about their days, as far as it fits what we have seen of them. */
    private suspend fun learn(who: String, said: StreakW) {
        Streaks.believe(streak(who)?.takeIf { it.log.isNotEmpty() }, said, who, today().number)?.let { keep(who, it) }
    }

    /**
     * Bets a missed day on red or black. Friends hear of it before anybody here sees where the wheel stops, so closing
     * the app or going back to a backup doesn't give a second try.
     */
    suspend fun spin(red: Boolean): Boolean {
        phone?.let { it.needs(MOMENTS_SINCE); return it.ask(Act.Spin(red)).isNotEmpty() }
        if (storyFiles?.askTime() != true) throw FetchException("The wheel needs a connection")
        return locked {
            val day = today()
            val s = streak(me)
            if (s == null || Streaks.phase(s, day.number, day.hour) != Streaks.Phase.RESCUE) throw FetchException("There is nothing to save any more")
            val run = Streaks.spun(s, me, red)
            keep(me, run)
            friends(emptyList()).forEach { c -> if (c.modern && c.noStories != true) tellTracked(c, Body.Streak(run)) }
            !run.lost
        }
    }

    private suspend fun storiesEnd() {
        // Before 1.5.0 there was no archive. What is still here goes into it before it is swept away.
        if (phone == null) runCatching { locked { stories.ours().forEach { s -> story(s)?.let { archive(it) } } } }
        if (phone == null) runCatching { refile() }
        sweep()
    }

    private suspend fun sweep() = stories.observeNextEnd().distinctUntilChanged().collectLatest { at ->
        if (at == null) return@collectLatest
        // They are out of sight in time by themselves. Rows and files may follow a little later, without keeping a phone busy.
        while (true) { val left = at - clock.now(); if (left <= 0) break; delay(left.coerceAtMost(CALM)) }
        withContext(NonCancellable) { runCatching { forget(stories.over(clock.now())) } }
    }

    private val lately = HashMap<String, Long>()
    private fun onceIn(ms: Long, what: String): Boolean = synchronized(lately) {
        val now = clock.now()
        lately.values.removeAll { it <= now }
        if (what in lately) false else { lately[what] = now + ms; true }
    }

    private fun json(b: Body): String = WireJson.encodeToString(Body.serializer(), b)
    private fun story(s: StoryEntity?): Body.Story? = s?.takeIf { !it.gone }?.let { runCatching { WireJson.decodeFromString(Body.serializer(), it.body) }.getOrNull() } as? Body.Story

    // ───────────────────────── things to keep ─────────────────────────

    /** The chat with ourselves. It never leaves this phone. */
    suspend fun openSaved(): String {
        if (conversations.get(SAVED) == null) {
            phone?.let { it.ask(Act.OpenSaved); return SAVED }
            conversations.upsert(ConversationEntity(id = SAVED, type = ConversationType.SELF.name, title = "Saved messages", avatar = null, peerId = null, lastMessageAt = clock.now()))
        }
        return SAVED
    }

    /** Sends a copy of a message somewhere else. */
    suspend fun forward(messageId: String, to: String): String {
        val m = messages.get(messageId) ?: throw FetchException("That message is gone")
        if (!forwardable(m)) throw FetchException("This message can't be forwarded")
        // Only the phone has every picture and file.
        phone?.let { p -> return newId().also { p.tell(Act.Forward(it, messageId, to)) } }
        if (to == SAVED) openSaved()
        val marked = to != SAVED
        return when (val b = contentFromEntity(m)?.body) {
            is Body.Text -> sendText(to, b.text, fx = b.fx, forwarded = marked)
            is Body.Media -> {
                val local = AttachmentCodec.decode(m.attachmentJson)?.localPath
                sendMedia(to, b.copy(replyTo = null, threadRoot = null, forwarded = marked, pack = b.pack?.let { onward(it, m.id, to) }), local)
            }
            else -> throw FetchException("This message can't be forwarded")
        }
    }

    private class Onward(val from: String, val to: String) { val pack = newId(); val sent = mutableSetOf<String>() }
    private var last: Onward? = null

    /** Photos that came as one go on as one. Sent to the same chat a second time they are another one. */
    @Synchronized private fun onward(pack: String, message: String, to: String): String {
        last?.let { if (it.from == pack && it.to == to && it.sent.add(message)) return it.pack }
        return Onward(pack, to).also { it.sent += message; last = it }.pack
    }

    /** Sends what was written on a linked computer, under the number it has there. A second time does nothing. */
    suspend fun sendFor(id: String, conversationId: String, body: Body) {
        if (messages.get(id) != null) return retry(id)
        if (conversationId == SAVED) openSaved()
        when (body) {
            is Body.Text -> body.plain().let { sendMessage(conversationId, MessageKind.TEXT, it.text.take(MAX_TEXT), it.replyTo, it.threadRoot, null, it, id) }
            is Body.Media -> sendMedia(conversationId, body, body.inline?.let { mediaSink?.invoke(id, body.mime, it) }, id)
            else -> throw FetchException("This can't be sent")
        }
    }

    /** Called by the media layer once the blob is inline-sized or uploaded. */
    suspend fun sendMedia(conversationId: String, body: Body.Media, localPath: String?, id: String = newId()): String {
        val att = AttachmentJ(
            mime = body.mime, size = body.size, durationMs = body.durationMs, width = body.width, height = body.height,
            localPath = localPath, remoteUrl = body.url, sha256 = body.sha256, key = body.key?.b64(),
            waveform = body.waveform, caption = body.caption, pack = body.pack,
        )
        return sendMessage(conversationId, kindOf(body), body.caption, body.replyTo, body.threadRoot, att.encode(), body, id)
    }

    private suspend fun sendMessage(
        conversationId: String, kind: MessageKind, text: String, replyTo: String?, threadRoot: String?,
        attachment: String?, body: Body, id: String = newId(),
    ): String = locked {
        val conv = conversations.get(conversationId) ?: throw FetchException("Conversation not found")
        if (conv.left) throw FetchException("You're no longer in this group")
        val now = clock.now()
        // Numbers are given out by the phone alone.
        val seq = if (phone == null) nextSeq(conversationId) else 0
        val expiresIn = conv.disappearingSeconds
        val m = MessageEntity(
                id = id, conversationId = conversationId, senderId = meIn(conv), mine = true, kind = kind.name, body = text,
                createdAt = now, receivedAt = now, state = DeliveryState.SENDING.name, replyToId = replyTo,
                threadRootId = threadRoot, expiresIn = expiresIn,
                expiresAt = if (expiresIn > 0) now + expiresIn * 1000 else null,
                attachmentJson = attachment, seq = seq,
            ).effects(body)
        messages.insert(m)
        conversations.touch(conversationId, now)
        conversations.setDraft(conversationId, null)
        phone?.tell(Act.Send(id, conversationId, body), id) ?: deliver(conv, Content(id, conversationId, seq, now, body, m.expiresIn), id)
        id
    }

    /** Sends one content to the right recipients for the conversation type. */
    private suspend fun Batch.deliver(conv: ConversationEntity, content: Content, messageId: String?, onlyTo: List<String>? = null): Boolean =
        if (conv.type == ConversationType.ROOM.name) {
            val body = content.body
            afterCommit += {
                if (body is Body.Typing) rooms?.typing(conv.id, body.active) else rooms?.submit(conv.id, content.messageId, body)
            }
            true
        } else if (conv.type == ConversationType.SELF.name) {
            if (messageId != null) messages.setState(messageId, DeliveryState.READ.name)
            true
        } else if (conv.type == ConversationType.GROUP.name) {
            sendToGroup(conv.id, content, messageId, onlyTo)
        } else {
            val c = contacts.get(conv.peerId ?: return false) ?: return false
            sendToContact(c, content, messageId)
        }

    private suspend fun Batch.deliverTracked(conv: ConversationEntity, body: Body) {
        val c = content(conv.id, nextSeq(conv.id), body)
        deliver(conv, c, c.messageId)
    }

    private suspend fun Batch.sendToContact(c: ContactEntity, content: Content, messageId: String?): Boolean {
        if (c.state != ContactState.ACCEPTED.name) return false
        val session = sessions.get(c.id) ?: return false
        val state = decodeState(session.stateJson)
        if (!state.canSend) return false
        val (next, msg) = DoubleRatchet.encrypt(state, encode(content))
        saveSession(c.id, next)
        send(c.target(), msg.toFrame(), messageId, track = messageId != null)
        return true
    }

    private suspend fun Batch.sendToGroup(groupId: String, content: Content, messageId: String?, onlyTo: List<String>? = null): Boolean {
        val chain = myChain(groupId) ?: return false
        val (next, frame) = SenderKeys.encrypt(groupId, chain, encode(content))
        groups.upsertChain(SenderChainEntity(groupId, me, encodeChain(next)))
        val targets = groups.members(groupId).filter { it.memberId != me && (onlyTo == null || it.memberId in onlyTo) }
        targets.forEach { m -> contacts.get(m.memberId)?.let { send(it.target(), frame, messageId, track = messageId != null) } }
        if (targets.isEmpty() && messageId != null) messages.setState(messageId, DeliveryState.SENT.name)
        return true
    }

    suspend fun retry(messageId: String) = locked {
        val m = messages.get(messageId) ?: return@locked
        if (!m.mine) return@locked
        messages.setState(messageId, DeliveryState.SENDING.name)
        val conv = conversations.get(m.conversationId) ?: return@locked
        val c = contentFromEntity(m) ?: return@locked
        phone?.tell(Act.Send(messageId, conv.id, c.body), messageId) ?: deliver(conv, c, m.id)
    }

    suspend fun editMessage(messageId: String, text: String) = locked {
        val m = messages.get(messageId) ?: return@locked
        if (!m.mine || m.deleted || m.fx != null && m.fx !in EDITABLE) return@locked
        val clean = text.trim().take(MAX_TEXT)
        if (clean.isEmpty() || clean == m.body) return@locked
        messages.edit(messageId, m.senderId, clean, clock.now())
        phone?.let { it.tell(Act.Edit(messageId, clean)); return@locked }
        val conv = conversations.get(m.conversationId) ?: return@locked
        deliverTracked(conv, Body.Edit(messageId, clean))
    }

    suspend fun deleteForEveryone(messageId: String) = locked {
        val m = messages.get(messageId) ?: return@locked
        val conv = conversations.get(m.conversationId) ?: return@locked
        // Moderators may delete other people's messages in rooms; the host decides.
        if (!m.mine && conv.type != ConversationType.ROOM.name) return@locked
        if (m.mine) {
            messages.markDeleted(messageId, m.senderId)
            reactions.deleteFor(listOf(messageId))
        }
        phone?.let { it.tell(Act.DeleteForAll(messageId)); return@locked }
        deliverTracked(conv, Body.Delete(messageId))
    }

    suspend fun deleteForMe(messageId: String) = locked {
        messages.deleteAll(listOf(messageId))
        reactions.deleteFor(listOf(messageId))
        phone?.tell(Act.DeleteForMe(messageId)) ?: Unit
    }

    /** [on]: sets it or takes it back whatever is there; otherwise it changes. */
    suspend fun toggleReaction(messageId: String, emoji: String, on: Boolean? = null) = locked {
        val m = messages.get(messageId)?.takeIf { !it.deleted } ?: return@locked
        val conv = conversations.get(m.conversationId) ?: return@locked
        val mine = meIn(conv)
        val existing = reactions.count(messageId, mine, emoji) > 0
        if (on == existing) return@locked
        if (existing) reactions.delete(messageId, mine, emoji) else reactions.upsert(ReactionEntity(messageId, mine, emoji, clock.now()))
        phone?.let { it.tell(Act.React(messageId, emoji, !existing)); return@locked }
        deliverTracked(conv, Body.React(messageId, emoji, remove = existing))
    }

    /** The same for photos that were sent at once: taken back where it was given, otherwise given to the first. */
    suspend fun toggleReaction(all: List<String>, emoji: String) {
        val conv = messages.get(all.firstOrNull() ?: return)?.let { conversations.get(it.conversationId) } ?: return
        val mine = meIn(conv)
        toggleReaction(all.firstOrNull { reactions.count(it, mine, emoji) > 0 } ?: all.first(), emoji)
    }

    private var lastTypingSent = 0L

    suspend fun setTyping(conversationId: String, active: Boolean) {
        if (!settings.current().sendTyping) return
        val now = clock.now()
        if (active && now - lastTypingSent < 3_000) return
        lastTypingSent = if (active) now else 0
        phone?.let { return it.say(LinkMsg.Typing(conversationId, active)) }
        locked {
            val conv = conversations.get(conversationId) ?: return@locked
            deliver(conv, content(conversationId, 0, Body.Typing(active)), null)
        }
    }

    /** [until]: only what had arrived by then. */
    suspend fun markRead(conversationId: String, until: Long = Long.MAX_VALUE) {
        val unread = messages.unread(conversationId).filter { it.receivedAt <= until }
        if (unread.isNotEmpty()) messages.markRead(unread.map { it.id }, clock.now())
        // Also when there was nothing to read: what it was about may have been deleted. What came after [until] stays.
        if (messages.unread(conversationId).isEmpty()) notifier.cancel(conversationId)
        if (unread.isEmpty()) return
        phone?.let { return it.tell(Act.Read(conversationId, unread.maxOf { m -> m.receivedAt })) }
        line.tell(LinkMsg.News.Kind.SEEN, conversationId)
        if (!settings.current().sendReadReceipts) return
        locked {
            val conv = conversations.get(conversationId) ?: return@locked
            if (conv.type == ConversationType.ROOM.name) return@locked
            unread.filter { it.kind != MessageKind.SYSTEM.name }.groupBy { it.senderId }.forEach { (sender, list) ->
                contacts.get(sender)?.let { c ->
                    sendToContact(c, content(conversationId, 0, Body.Receipt(list.map { it.id }, read = true)), null)
                }
            }
            conv.id
        }
    }

    /** An answer to an event: of [all], only one stays ours. */
    suspend fun answer(messageId: String, emoji: String, all: List<String>) {
        val m = messages.get(messageId) ?: return
        val mine = conversations.get(m.conversationId)?.let { meIn(it) } ?: return
        val had = reactions.of(messageId).filter { it.senderId == mine }.map { it.emoji }
        all.filter { it != emoji && it in had }.forEach { toggleReaction(messageId, it) }
        toggleReaction(messageId, emoji)
    }

    suspend fun setDisappearing(conversationId: String, seconds: Long): Unit = phone?.let { it.ask(Act.Disappearing(conversationId, seconds)); Unit } ?: locked {
        val conv = conversations.get(conversationId) ?: return@locked
        conversations.setDisappearing(conversationId, seconds)
        systemMessage(conversationId, SystemEvent.DISAPPEARING_CHANGED, "You set disappearing messages to ${formatDuration(seconds)}")
        deliverTracked(conv, Body.DisappearingTimer(seconds))
    }

    suspend fun screenshotTaken(conversationId: String) {
        // A computer doesn't notice them.
        if (!settings.current().screenshotNotice || phone != null) return
        locked {
            val conv = conversations.get(conversationId) ?: return@locked
            if (conv.type == ConversationType.ROOM.name) return@locked
            systemMessage(conversationId, SystemEvent.SCREENSHOT, "You took a screenshot")
            deliverTracked(conv, Body.Screenshot)
        }
    }

    /** Tells contacts and servers what we look like now. [parts]: the banner or moving picture changed too. */
    suspend fun broadcastProfile(parts: Boolean = true): Unit = if (phone != null) Unit else locked {
        val profile = identity.profileW()
        contacts.accepted().forEach { c ->
            sendToContact(c, content(dmId(c.id), 0, Body.ProfileUpdate(profile)), null)
            if (parts) sendParts(c, removed = true)
        }
        afterCommit += { rooms?.onProfileChanged() }
    }

    private suspend fun Batch.sendParts(c: ContactEntity, removed: Boolean) {
        val p = identity.identity.value?.profile ?: return
        listOf(Body.ProfilePart.BANNER to p.banner, Body.ProfilePart.MOTION to p.motion).forEach { (kind, data) ->
            if (data != null || removed) sendToContact(c, content(dmId(c.id), 0, Body.ProfilePart(kind, data)), null)
        }
    }

    private fun ProfileLookW.json() = WireJson.encodeToString(ProfileLookW.serializer(), this)

    /** Online/offline as the user allows. Invisible users always look offline. */
    suspend fun broadcastPresence(foreground: Boolean) {
        inForeground = foreground
        phone?.let { return it.active(foreground) }
        val body = presenceBody(foreground || elsewhere)
        trace { "broadcast presence ${body.status} (foreground=$foreground)" }
        locked { contacts.accepted().forEach { c -> sendToContact(c, content(dmId(c.id), 0, body), null) } }
        rooms?.onPresence(body.status != PresenceStatus.OFFLINE.name)
    }

    var inForeground: Boolean
        get() = front.value
        private set(on) { front.value = on }
    private var elsewhere: Boolean
        get() = elsewhereNow.value
        set(on) { elsewhereNow.value = on }

    suspend fun setElsewhere(on: Boolean) {
        if (elsewhere == on) return
        elsewhere = on
        broadcastPresence(inForeground)
    }

    /** After something about our being online was set differently. */
    suspend fun announce() = broadcastPresence(inForeground)

    /** Tracks whether the app is on screen even before an identity exists (onboarding), so the first session starts "online". */
    fun setForeground(foreground: Boolean) { inForeground = foreground }

    private suspend fun presenceBody(foreground: Boolean): Body.Presence {
        val s = settings.current()
        val status = identity.identity.value?.profile?.status ?: PresenceStatus.ONLINE
        val visible = s.shareOnline && status != PresenceStatus.INVISIBLE
        return when {
            foreground && visible -> Body.Presence(status.name, null)
            else -> Body.Presence(PresenceStatus.OFFLINE.name, if (s.shareLastSeen && status != PresenceStatus.INVISIBLE) clock.now() else null)
        }
    }

    // ───────────────────────── groups ─────────────────────────

    suspend fun createGroup(title: String, memberIds: List<String>, avatar: ByteArray? = null): String {
        val clean = title.trim().ifEmpty { throw FetchException("Name the group") }
        if (memberIds.isEmpty()) throw FetchException("Pick at least one person")
        if (memberIds.size > MAX_GROUP - 1) throw FetchException("Groups hold up to $MAX_GROUP people")
        phone?.let { return it.ask(Act.CreateGroup(clean, memberIds, avatar)) }
        return locked {
            val keys = identity.keys()
            val members = mutableListOf(GroupMemberW(keys.identity, identity.profileW(false).name, "owner"))
            memberIds.forEach { id ->
                val c = contacts.get(id) ?: throw FetchException("Unknown contact")
                members += GroupMemberW(c.identityW(), c.displayName, "member")
            }
            val g = GroupSigning.sign(GroupW(newId(), clean.take(64), avatar, 1, members, keys.identity.sign), keys.signPrivate)
            publishGroup(g, previous = null)
            insertSystem(g.id, SystemEvent.GROUP_CREATED, "You created ${g.title}")
            g.id
        }
    }

    suspend fun addMembers(groupId: String, contactIds: List<String>): Unit = phone?.let { it.ask(Act.AddMembers(groupId, contactIds)); Unit } ?: editGroup(groupId) { g ->
        val existing = g.members.map { it.identity.sign }.toSet()
        val added = contactIds.filter { it !in existing }.mapNotNull { contacts.get(it) }
            .map { GroupMemberW(it.identityW(), it.displayName, "member", introducedBy = me) }
        if (g.members.size + added.size > MAX_GROUP) throw FetchException("Groups hold up to $MAX_GROUP people")
        g.copy(members = g.members + added)
    }

    suspend fun removeMember(groupId: String, memberId: String): Unit = phone?.let { it.ask(Act.RemoveMember(groupId, memberId)); Unit } ?: editGroup(groupId) { g ->
        val target = g.members.firstOrNull { it.identity.sign == memberId } ?: return@editGroup g
        if (target.role == "owner") throw FetchException("The owner can't be removed")
        g.copy(members = g.members - target)
    }

    suspend fun setAdmin(groupId: String, memberId: String, admin: Boolean): Unit = phone?.let { it.ask(Act.SetAdmin(groupId, memberId, admin)); Unit } ?: editGroup(groupId) { g ->
        g.copy(members = g.members.map { if (it.identity.sign == memberId && it.role != "owner") it.copy(role = if (admin) "admin" else "member") else it })
    }

    suspend fun renameGroup(groupId: String, title: String): Unit = phone?.let { it.ask(Act.RenameGroup(groupId, title)); Unit } ?: editGroup(groupId) { g ->
        g.copy(title = title.trim().ifEmpty { g.title }.take(64))
    }

    private suspend fun editGroup(groupId: String, change: suspend (GroupW) -> GroupW) = locked {
        val conv = conversations.get(groupId) ?: throw FetchException("Group not found")
        val current = decodeGroup(conv.groupJson ?: throw FetchException("Not a group"))
        val myRole = current.members.firstOrNull { it.identity.sign == me }?.role
        if (myRole != "owner" && myRole != "admin") throw FetchException("Only admins can do that")
        val keys = identity.keys()
        val next = change(current)
        if (next == current) return@locked
        val signed = GroupSigning.sign(next.copy(epoch = current.epoch + 1, signedBy = keys.identity.sign, signature = null), keys.signPrivate)
        publishGroup(signed, current)
    }

    suspend fun leaveGroup(groupId: String): Unit = phone?.let { it.ask(Act.LeaveGroup(groupId)); Unit } ?: locked {
        val conv = conversations.get(groupId) ?: return@locked
        val g = conv.groupJson?.let(::decodeGroup) ?: return@locked
        g.members.filter { it.identity.sign != me }.forEach { m -> send(m.identity.target(), Frame.GroupLeave(groupId), null) }
        conversations.upsert(conv.copy(left = true))
        groups.deleteChains(groupId)
        insertSystem(groupId, SystemEvent.MEMBER_LEFT, "You left the group")
    }

    private suspend fun Batch.publishGroup(g: GroupW, previous: GroupW?) {
        applyGroupState(g, identity.keys().identity)
        val recipients = (g.members + (previous?.members ?: emptyList())).map { it.identity }.distinctBy { it.sign }.filter { it.sign != me }
        recipients.forEach { send(it.target(), Frame.GroupState(g), null) }
    }

    private suspend fun Batch.applyGroupState(g: GroupW, from: IdentityW) {
        if (!GroupSigning.verify(g)) return
        val conv = conversations.get(g.id)
        val current = conv?.groupJson?.let(::decodeGroup)
        if (current != null && current.epoch == g.epoch && current.signedBy == g.signedBy) return
        if (current != null && !GroupSigning.supersedes(g, current)) return
        if (!GroupSigning.signerAllowed(g, current)) return
        val keys = identity.keys()
        val mine = g.members.firstOrNull { it.identity.sign == keys.identity.sign }
        if (mine == null) {
            if (conv != null && current != null) {
                conversations.upsert(conv.copy(groupJson = WireJson.encodeToString(GroupW.serializer(), g), left = true))
                groups.deleteChains(g.id)
                systemMessage(g.id, SystemEvent.MEMBER_REMOVED, "You were removed from the group")
            }
            return
        }
        val signerName = g.members.firstOrNull { it.identity.sign == g.signedBy }?.name ?: "an admin"
        conversations.upsert(
            (conv ?: ConversationEntity(id = g.id, type = ConversationType.GROUP.name, title = g.title, avatar = g.avatar, peerId = null, lastMessageAt = clock.now()))
                .copy(title = g.title, avatar = g.avatar, groupJson = WireJson.encodeToString(GroupW.serializer(), g), myRole = mine.role, left = false),
        )
        groups.clearMembers(g.id)
        groups.insertMembers(g.members.map { GroupMemberEntity(g.id, it.identity.sign, it.name, it.role, it.introducedBy) })

        val oldIds = current?.members?.map { it.identity.sign }?.toSet() ?: emptySet()
        val newIds = g.members.map { it.identity.sign }.toSet()
        val removed = oldIds - newIds
        val added = newIds - oldIds - keys.identity.sign

        // Make sure we can talk to every member pairwise (sender keys travel over those sessions).
        for (m in g.members) {
            if (m.identity.sign == keys.identity.sign) continue
            val c = contacts.get(m.identity.sign) ?: newIntroducedContact(m.identity, m.name, g, signerName)
            val hasSession = sessions.get(c.id) != null
            if (!hasSession && c.pendingEphemeral == null && c.state != ContactState.INCOMING_REQUEST.name && keys.identity.sign < c.id) {
                val ek = X25519.generate()
                contacts.upsert(c.copy(pendingEphemeral = ek.private.toHex()))
                send(c.target(), Frame.GroupSessionInit(identity.profileW(), ek.public.toHex(), g.id), null)
            }
        }

        if (current == null) {
            if (from.sign != keys.identity.sign) insertSystem(g.id, SystemEvent.MEMBER_ADDED, "$signerName added you to ${g.title}")
            val chain = myChain(g.id) ?: newMyChain(g.id)
            distributeChain(g.id, chain, newIds.toList())
        } else {
            removed.forEach { id ->
                val name = current.members.first { it.identity.sign == id }.name
                insertSystem(g.id, SystemEvent.MEMBER_REMOVED, "$name left or was removed")
                groups.deleteChain(g.id, id)
            }
            added.forEach { id ->
                insertSystem(g.id, SystemEvent.MEMBER_ADDED, "$signerName added ${g.members.first { it.identity.sign == id }.name}")
            }
            if (removed.isNotEmpty()) {
                // Removed members must not read anything new: rotate our chain for everyone left.
                distributeChain(g.id, newMyChain(g.id), newIds.toList())
            } else if (added.isNotEmpty()) {
                val chain = myChain(g.id) ?: newMyChain(g.id)
                distributeChain(g.id, chain, added.toList())
            }
            // Whoever brought them in hands them the shared background too.
            if (added.isNotEmpty() && g.signedBy == me) {
                sharedOf(g.id)?.let { b -> added.forEach { id -> contacts.get(id)?.let { c -> pendingShared[c.id to g.id] = b } } }
                deliverShared()
            }
        }
        drainParked("group:${g.id}")
    }

    /** Waiting for a session with somebody who just joined. */
    private val pendingShared = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, Body.Backdrop>()

    private suspend fun Batch.deliverShared() = pendingShared.entries.toList().forEach { (key, b) ->
        val c = contacts.get(key.first) ?: return@forEach
        val told = content(key.second, 0, b)
        // Over the pairwise session: they may not hold our group key yet.
        if (sendToContact(c, told, told.messageId)) pendingShared.remove(key)
    }

    private suspend fun sharedOf(convId: String): Body.Backdrop? {
        shared[convId]?.let { return it }
        val c = conversations.get(convId)?.takeIf { it.sharedAt > 0 } ?: return null
        val look = ChatLook.read(c.sharedLook)
        val v = c.sharedBackground ?: return if (c.sharedLook == null) null else Body.Backdrop("", c.sharedAt, look = look)
        val picture = pictureOf(c.sharedPicture) ?: pictureOf(v.takeIf { it.startsWith(REMOTE) }?.removePrefix(REMOTE))
        // A picture that is on this phone only can't be passed on without uploading it again.
        return if (picture != null) Body.Backdrop("", c.sharedAt, picture, look) else if (v.startsWith("image:") || v.startsWith(REMOTE)) null else Body.Backdrop(v, c.sharedAt, look = look)
    }

    private suspend fun Batch.onGroupLeave(from: IdentityW, groupId: String) {
        val conv = conversations.get(groupId) ?: return
        val g = conv.groupJson?.let(::decodeGroup) ?: return
        val leaver = g.members.firstOrNull { it.identity.sign == from.sign } ?: return
        val remaining = g.members - leaver
        if (remaining.isEmpty()) return
        // Deterministic authority: the owner, else the first admin, else the first member.
        val authority = remaining.firstOrNull { it.role == "owner" } ?: remaining.firstOrNull { it.role == "admin" } ?: remaining.first()
        if (authority.identity.sign != me) return
        val keys = identity.keys()
        val promoted = if (leaver.role == "owner") remaining.map { if (it == authority) it.copy(role = "owner") else it } else remaining
        val next = GroupSigning.sign(g.copy(members = promoted, epoch = g.epoch + 1, signedBy = keys.identity.sign, signature = null), keys.signPrivate)
        publishGroup(next, g)
    }

    private suspend fun myChain(groupId: String): SenderChain? = groups.chain(groupId, me)?.let { decodeChain(it.chainJson) }

    private suspend fun newMyChain(groupId: String): SenderChain =
        SenderKeys.newChain().also { groups.upsertChain(SenderChainEntity(groupId, me, encodeChain(it))) }

    private suspend fun Batch.distributeChain(groupId: String, chain: SenderChain, memberIds: List<String>) {
        val body = SenderKeys.distribution(groupId, chain)
        memberIds.filter { it != me }.forEach { id ->
            contacts.get(id)?.let { sendToContact(it, content(dmId(id), 0, body), null) }
        }
    }

    private suspend fun newIntroducedContact(id: IdentityW, name: String, g: GroupW, introducer: String? = null): ContactEntity {
        val c = ContactEntity(
            id = id.sign, dhKey = id.dh, inboxKey = id.inbox, displayName = name.take(64), about = "", avatar = null,
            state = ContactState.ACCEPTED.name, verified = false, safetyCode = SafetyCode.compute(identity.keys().identity, id),
            presence = PresenceStatus.OFFLINE.name, lastSeen = null, addedAt = clock.now(),
            introducedBy = introducer ?: g.members.firstOrNull { it.identity.sign == g.signedBy }?.name ?: g.title,
            pendingEphemeral = null, theirEphemeral = null, requestedAt = null,
        )
        contacts.upsert(c)
        return c
    }

    // ───────────────────────── mending ─────────────────────────

    /** What a contact had from us when we agreed on a new session. The rest is sent as soon as it can carry messages. */
    private val owed = java.util.concurrent.ConcurrentHashMap<String, Map<String, Long>>()

    /** How long to wait for an answer before asking again. */
    var renewInterval = 10 * 60_000L
    /** Two failures close together have the same cause. */
    var renewPause = 60_000L

    /** Our copy of the session and theirs have parted. Nothing opens any more until both start a new one. */
    private suspend fun Batch.askToRenew(c: ContactEntity) {
        if (c.state != ContactState.ACCEPTED.name) return
        val now = clock.now()
        if (now - (c.requestedAt ?: 0) in 0 until (if (c.pendingEphemeral != null) renewInterval else renewPause)) return
        trace { "asking ${c.id.take(8)} for a new session" }
        val ek = X25519.generate()
        contacts.upsert(c.copy(pendingEphemeral = ek.private.toHex(), requestedAt = now))
        send(c.target(), Frame.Renew(ek.public.toHex(), now, seenFrom(c)), null)
    }

    private suspend fun Batch.onRenew(from: IdentityW, f: Frame.Renew, existing: ContactEntity?) {
        val c = existing?.takeIf { it.state == ContactState.ACCEPTED.name } ?: return
        // A copy of an old request, sent again by somebody else, must not break a good session.
        val last = c.requestedAt ?: 0
        val waiting = c.pendingEphemeral != null && clock.now() - last < renewInterval
        // Both noticed at once: the lower key waits for the answer to its own.
        if (waiting && from.sign > me) return
        if (!waiting && f.timestamp <= last) return
        trace { "new session for ${from.sign.take(8)}" }
        owed[c.id] = f.seen
        establishAsAccepter(c.copy(requestedAt = f.timestamp), f.ephemeral, null, seenFrom(c))
    }

    private suspend fun sharedGroups(c: ContactEntity) = conversations.groups().filter { g -> !g.left && groups.members(g.id).any { it.memberId == c.id } }.map { it.id }

    private suspend fun seenFrom(c: ContactEntity): Map<String, Long> = (listOf("" to dmId(c.id)) + sharedGroups(c).map { it to it }).associate { (name, conv) ->
        val s = GapTracker.decode(sequences.get(conv, c.id)?.gapState)
        name to maxOf(s.contiguous, s.ahead.maxOrNull() ?: 0)
    }

    /** Sends whatever [c] doesn't have, and catches up with our own numbers if they know more of them than we do. */
    private suspend fun Batch.settleOwed(c: ContactEntity) {
        val seen = owed.remove(c.id) ?: return
        val shared = sharedGroups(c)
        var behind = false
        val late = mutableListOf<Pair<String, MessageEntity>>()
        seen.forEach { (name, theirs) ->
            val conv = if (name.isEmpty()) dmId(c.id) else name.takeIf { it in shared } ?: return@forEach
            if (theirs !in 0..MAX_SEEN) return@forEach
            val row = sequences.get(conv, "me")
            if (theirs >= (row?.nextSendSeq ?: 1)) {
                // We went back in time: these numbers are taken, and what we wrote since then was thrown away as old.
                behind = true
                val again = messages.unconfirmed(conv, theirs)
                sequences.upsert(SequenceEntity(conv, "me", row?.gapState ?: "0", null, theirs + 1))
                again.forEach { messages.renumber(it, nextSeq(conv)) }
            }
            messages.mineInRange(conv, theirs + 1, Long.MAX_VALUE).takeLast(500).forEach { late += conv to it }
        }
        // Everyone has already seen this part of our group keys, so new ones are needed.
        if (behind) conversations.groups().filter { !it.left }.forEach { g -> distributeChain(g.id, newMyChain(g.id), groups.members(g.id).map { it.memberId }) }
        late.forEach { (conv, m) ->
            val content = contentFromEntity(m) ?: return@forEach
            conversations.get(conv)?.let { deliver(it, content, m.id, onlyTo = listOf(c.id)) }
        }
        if (behind) afterCommit += { renewAll(except = c.id) }
    }

    /** After going back to a backup every session is out of date, not only the first one that shows it. */
    private suspend fun renewAll(except: String? = null) = locked {
        contacts.all().filter { it.id != except && it.state == ContactState.ACCEPTED.name && sessions.get(it.id) != null }.forEach { askToRenew(it) }
    }

    // ───────────────────────── reliability ─────────────────────────

    private suspend fun Batch.flushPending(c: ContactEntity) {
        sendToContact(c, content(dmId(c.id), 0, presenceBody(inForeground || elsewhere)), null)
        sendParts(c, removed = false)
        // A friend from today on still sees what is up.
        if (isFriend(c)) hello(c)
        showAll(c)
        deliverShared()
        // Hand them our sender keys for every group we share.
        conversations.groups().forEach { g ->
            if (groups.members(g.id).any { it.memberId == c.id }) {
                myChain(g.id)?.let { distributeChain(g.id, it, listOf(c.id)) }
            }
        }
        settleOwed(c)
        val conv = conversations.get(dmId(c.id)) ?: return
        messages.getAll(messages.sendingIds(conv.id)).forEach { m -> contentFromEntity(m)?.let { sendToContact(c, it, m.id) } }
    }

    private suspend fun Batch.resend(requester: ContactEntity, convId: String, from: Long, to: Long) {
        if (to - from > 500) return
        val conv = conversations.get(convId) ?: return
        messages.mineInRange(convId, from, to).forEach { m ->
            val content = contentFromEntity(m) ?: return@forEach
            deliver(conv, content, m.id, onlyTo = listOf(requester.id))
        }
    }

    private val keyRequests = mutableMapOf<String, Long>()

    /** Asks a group member for their sender key, at most once every few minutes per member and group. */
    private suspend fun Batch.requestSenderKey(groupId: String, senderId: String) {
        val now = clock.now()
        val key = "$groupId:$senderId"
        synchronized(keyRequests) {
            if ((keyRequests[key] ?: 0L) > now) return
            keyRequests[key] = now + KEY_REQUEST_INTERVAL
        }
        val c = contacts.get(senderId)?.takeIf { it.state == ContactState.ACCEPTED.name } ?: return
        trace { "asking ${senderId.take(6)} for sender key ${groupId.take(6)}" }
        sendToContact(c, content(dmId(c.id), 0, Body.SenderKeyRequest(groupId)), null)
    }

    private suspend fun requestMissing() {
        val now = clock.now()
        sequences.withGaps().forEach { row ->
            val seen = row.lastGapSeenAt ?: now
            if (now - seen < GAP_GRACE) return@forEach
            val missing = GapTracker.missing(GapTracker.decode(row.gapState))
            if (missing.isEmpty()) return@forEach
            locked {
                wide = false
                val c = contacts.get(row.senderId) ?: return@locked
                missing.take(5).forEach { r -> sendToContact(c, content(row.conversationId, 0, Body.ResendRequest(row.senderId, r.first, r.last)), null) }
                sequences.upsert(row.copy(lastGapSeenAt = now + GAP_RETRY))
            }
        }
    }

    private fun queueReceipt(senderId: String, convId: String, messageId: String) = synchronized(pendingReceipts) {
        pendingReceipts.getOrPut(senderId) { mutableMapOf() }.getOrPut(convId) { mutableSetOf() }.add(messageId)
        receiptsDue.trySend(Unit)
    }
    private val receiptsDue = Channel<Unit>(Channel.CONFLATED)

    private suspend fun flushReceipts() {
        val batch = synchronized(pendingReceipts) {
            val copy = pendingReceipts.mapValues { (_, v) -> v.mapValues { it.value.toList() } }
            pendingReceipts.clear()
            copy
        }
        if (batch.isEmpty()) return
        locked {
            wide = false
            batch.forEach { (sender, byConv) ->
                val c = contacts.get(sender) ?: return@forEach
                byConv.forEach { (conv, ids) -> sendToContact(c, content(conv, 0, Body.Receipt(ids, read = false)), null) }
            }
        }
    }

    internal fun noteTyping(conversationId: String, name: String, active: Boolean) = _typing.update { all ->
        val conv = (all[conversationId] ?: emptyMap()).toMutableMap()
        if (active) conv[name] = clock.now() + 6_000 else conv.remove(name)
        all + (conversationId to conv)
    }

    /** On a linked computer: who the phone sees writing. */
    fun showTyping(all: Map<String, List<String>>) { val end = clock.now() + 8_000; _typing.value = all.mapValues { (_, names) -> names.associateWith { end } } }
    fun showError(text: String) { _errors.tryEmit(text) }
    suspend fun failed(messageId: String) = messages.advanceState(listOf(messageId), DeliveryState.FAILED.name, listOf(DeliveryState.SENDING.name))

    private fun expireTyping() {
        val now = clock.now()
        _typing.update { all -> all.mapValues { (_, v) -> v.filterValues { it > now } }.filterValues { it.isNotEmpty() } }
    }

    private suspend fun sweepExpired() {
        val ids = messages.expired(clock.now())
        if (ids.isEmpty()) return
        reactions.deleteFor(ids)
        messages.deleteAll(ids)
        outbox.deleteForMessages(ids)
    }

    // ───────────────────────── parking ─────────────────────────

    private suspend fun park(key: String, eventId: String, from: IdentityW, frame: Frame) {
        events.park(
            PendingFrameEntity(
                eventId = eventId, waitingFor = key,
                frameJson = WireJson.encodeToString(Frame.serializer(), frame),
                fromSign = WireJson.encodeToString(IdentityW.serializer(), from),
                receivedAt = clock.now(),
            ),
        )
    }

    private suspend fun Batch.drainParked(key: String) {
        events.parked(key).forEach { p ->
            events.unpark(p.eventId)
            val from = runCatching { WireJson.decodeFromString(IdentityW.serializer(), p.fromSign) }.getOrNull() ?: return@forEach
            val frame = runCatching { WireJson.decodeFromString(Frame.serializer(), p.frameJson) }.getOrNull() ?: return@forEach
            handleFrame(from, frame, p.eventId, p.receivedAt)
        }
    }

    // ───────────────────────── helpers ─────────────────────────

    private suspend fun systemMessage(convId: String, event: SystemEvent?, text: String) {
        insertSystem(convId, event, text)
        conversations.touch(convId, clock.now())
    }

    private suspend fun insertSystem(convId: String, event: SystemEvent?, text: String) {
        val now = clock.now()
        messages.insert(
            MessageEntity(
                id = newId(), conversationId = convId, senderId = "system", mine = false, kind = MessageKind.SYSTEM.name,
                body = text, createdAt = now, receivedAt = now, state = DeliveryState.RECEIVED.name, system = event?.name,
                readAt = now,
            ),
        )
    }

    private fun contentFromEntity(m: MessageEntity): Content? {
        val body: Body = when (m.kind) {
            MessageKind.TEXT.name -> if (m.deleted) Body.Delete(m.id) else {
                val extra = m.body(m.extraJson) as? Body.Text
                Body.Text(m.body, m.replyToId, m.threadRootId, extra?.title, extra?.fxw.takeIf { m.fx != null }, m.forwarded)
            }
            MessageKind.VOICE.name, MessageKind.IMAGE.name, MessageKind.FILE.name -> {
                val a = AttachmentCodec.decode(m.attachmentJson) ?: return null
                val inline = a.localPath?.takeIf { a.remoteUrl == null && m.fx != Fx.FILE }?.let { p -> runCatching { java.io.File(p).readBytes() }.getOrNull() }
                Body.Media(
                    mime = a.mime, size = a.size, caption = a.caption, inline = inline, url = a.remoteUrl, sha256 = a.sha256,
                    key = a.key?.unb64(), durationMs = a.durationMs, width = a.width, height = a.height, waveform = a.waveform,
                    replyTo = m.replyToId, threadRoot = m.threadRootId, fxw = (m.body(m.extraJson) as? Body.Media)?.fxw, forwarded = m.forwarded, root = m.fxRef.takeIf { m.fx != Fx.FILE }, pack = a.pack,
                )
            }
            MessageKind.POLL.name, MessageKind.STICKER.name ->
                m.extraJson?.let { runCatching { WireJson.decodeFromString(Body.serializer(), it) }.getOrNull() } ?: return null
            else -> return null
        }
        return Content(m.id, m.conversationId, m.seq, m.createdAt, body, m.expiresIn)
    }

    private fun MessageEntity.body(json: String?): Body? = json?.let { runCatching { WireJson.decodeFromString(Body.serializer(), it) }.getOrNull() }

    private suspend fun nextSeq(convId: String): Long {
        val row = sequences.get(convId, "me")
        val seq = row?.nextSendSeq ?: 1
        sequences.upsert(SequenceEntity(convId, "me", row?.gapState ?: "0", null, seq + 1))
        return seq
    }

    private fun content(convId: String, seq: Long, body: Body) = Content(newId(), convId, seq, clock.now(), body)

    private suspend fun saveSession(contactId: String, state: RatchetState) =
        sessions.upsert(SessionEntity(contactId, WireJson.encodeToString(RatchetState.serializer(), state), clock.now()))

    private fun decodeState(json: String) = WireJson.decodeFromString(RatchetState.serializer(), json)
    private fun decodeChain(json: String) = WireJson.decodeFromString(SenderChain.serializer(), json)
    private fun encodeChain(c: SenderChain) = WireJson.encodeToString(SenderChain.serializer(), c)
    private fun decodeGroup(json: String) = WireJson.decodeFromString(GroupW.serializer(), json)
    private fun encode(c: Content) = WireJson.encodeToString(Content.serializer(), c).toByteArray()
    private fun decodeContent(b: ByteArray) = runCatching { WireJson.decodeFromString(Content.serializer(), b.decodeToString()) }.getOrNull()
    private fun RatchetMessage.toFrame() = Frame.Ratchet(header, ciphertext)

    private fun ContactEntity.identityW() = IdentityW(id, dhKey, inboxKey)
    private fun ContactEntity.target() = Transport.Target(id, dhKey, inboxKey)
    private fun IdentityW.target() = Transport.Target(sign, dh, inbox)

    /** Stores inline media bytes to a file and returns its path. Set by the media layer. */
    @Volatile var mediaSink: ((messageId: String, mime: String, bytes: ByteArray) -> String?)? = null

    companion object {
        /** The first version of Fetch with comments and photos of the day. */
        const val MOMENTS_SINCE = "1.3.3"
        const val ARCHIVE_SINCE = "1.5.0"
        /** Where news about photos of the day lead. */
        const val MOMENTS = "moments"
        private const val TOLD = "told"
        /** A foreground app re-announces itself this often; silence longer than the TTL reads as offline. */
        const val PRESENCE_HEARTBEAT = 4 * 60_000L
        const val PRESENCE_TTL = 9 * 60_000L
        /** Between two looks at things that can wait, while nobody looks at the phone. */
        private const val CALM = 5 * 60_000L
        private const val CALM_AFTER = 20_000L
        const val KEY_REQUEST_INTERVAL = 5 * 60_000L
        const val INBOX_SUB = "fetch-inbox"
        const val MAX_TEXT = 8_000
        const val MAX_GROUP = 64
        private const val GAP_GRACE = 30_000L
        private const val MAX_SEEN = 1_000_000_000L
        /** Between two requests for the files of the same story. */
        private const val STORY_ASK = 10 * 60_000L
        private const val GAP_RETRY = 5 * 60_000L

        fun dmId(contactId: String) = "dm:$contactId"
        fun groupIdOf(conversationId: String): String? = conversationId.takeUnless { it.startsWith("dm:") || it.startsWith("srv:") || it == SAVED }

        /** The chat with ourselves. */
        const val SAVED = "saved"
        /** A shared background whose picture hasn't been fetched yet; its Body.Media follows. */
        const val REMOTE = "remote:"
        private val EDITABLE = setOf(Fx.LINK)

        fun newId(): String = Rand.bytes(16).toHex()
        fun uuid(): String = UUID.randomUUID().toString()
    }
}
