package com.fetch.core.call

import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.toHex
import com.fetch.core.protocol.CallSignal
import com.fetch.core.protocol.IceW
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.SdpCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** How signals reach other phones. */
interface CallNet {
    /** Seals [signal] for one person. [stored] ones wait on relays for a phone that is offline. */
    suspend fun send(to: Party, signal: CallSignal, stored: Boolean)
    /** Tells a server that we are in one of its voice rooms, or left it. */
    suspend fun sayVoice(conversationId: String, tag: String, inside: Boolean)
}

/** Who may be in which call. */
interface CallDirectory {
    val me: String
    /** Name and picture of the chat, group or room, or null if we have no business there (any more). */
    suspend fun place(conversationId: String): Place?
    /** Everybody else who belongs to it. */
    suspend fun people(conversationId: String): List<Party>
    suspend fun person(conversationId: String, id: String): Party? = people(conversationId).firstOrNull { it.id == id }

    data class Place(val title: String, val avatar: ByteArray?, val maySpeak: Boolean = true, /** Our id there, if it isn't [me]. */ val me: String? = null)
}

/** A media connection to one phone. Implemented with WebRTC, and by a fake in tests. */
interface Link {
    /** Describes our side of a new connection, or of a new attempt over the current network. */
    suspend fun offer(restart: Boolean): String
    suspend fun answer(offer: String): String
    suspend fun accept(answer: String)
    fun candidates(list: List<IceW>)
    /** Over the connection itself. */
    fun tell(flags: MediaFlags)
    /** Ignores what this person sends, because they aren't allowed to speak here. */
    fun silence(on: Boolean)
    fun close()
}

enum class Health { UP, SHAKY, DOWN }

interface LinkEvents {
    fun candidate(ice: IceW)
    fun health(health: Health)
    fun flags(flags: MediaFlags)
}

fun interface LinkFactory {
    fun open(peer: String, offerer: Boolean, events: LinkEvents): Link
}

data class CallTiming(
    val ring: Long = 45_000,
    /** Phones' clocks differ a little; a ring this much older than [ring] still rings. */
    val skew: Long = 30_000,
    val reRing: List<Long> = listOf(6_000, 9_000, 12_000),
    val batch: Long = 350,
    val retry: Long = 5_000,
    /** A connection that hasn't come up by then won't. */
    val giveUp: Long = 35_000,
    val shaky: Long = 3_000,
    val heartbeat: Long = 30_000,
    val seat: Long = 80_000,
    val farewell: Long = 1_800,
    /** Signals of a stay that ended may still arrive this long. Shorter than [heartbeat], so whoever only lost us gets back in. */
    val stale: Long = 10_000,
)

/**
 * The rules of calling, without any media in it. Every call is a mesh: each pair of phones holds its own
 * connection, so nobody in the middle carries (or hears) anything. A call between two people, a group call
 * and a voice room differ only in who may take part and in how people learn that a call is on.
 *
 * Of two phones the one with the lower id always makes the offer, so offers never cross.
 *
 * Not thread-safe by itself: [scope] must run one thing at a time.
 */
class CallCore(
    private val net: CallNet,
    private val directory: CallDirectory,
    private val links: LinkFactory,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val timing: CallTiming = CallTiming(),
    private val onFinished: suspend (CallRecord) -> Unit = {},
    /** Whether whoever sits here is in a call this account knows nothing about. */
    private val elsewhere: () -> Boolean = { false },
) {
    private inner class Peer(var party: Party) {
        /** Their stay in the call; null while we only know that we rang them. */
        var tag: String? = null
        var link: Link? = null
        var state = LinkState.RINGING
        var flags = MediaFlags()
        var speaking = false
        var direct: Boolean? = null
        var heard = false
        var round = 0
        var offer: CallSignal.Sdp? = null
        var answer: CallSignal.Sdp? = null
        /** The current round has both descriptions, so candidates can be used. */
        var settled = false
        var offeredAt = 0L
        var upAt = 0L
        val early = ArrayDeque<CallSignal.Ice>()
        val outgoing = mutableListOf<IceW>()
        var flush: Job? = null
        var tend: Job? = null
        val id get() = party.id
        /** The lower id offers. */
        val weOffer get() = (party.me ?: directory.me) < id

        fun reset() {
            tend?.cancel(); flush?.cancel(); link?.close()
            tend = null; flush = null; link = null
            round = 0; offer = null; answer = null; settled = false; offeredAt = 0; upAt = 0
            early.clear(); outgoing.clear()
            flags = MediaFlags(); speaking = false; direct = null
        }
    }

    private inner class Session(
        val call: String, val conv: String, val kind: CallKind, val incoming: Boolean, val video: Boolean,
        val caller: String, var place: CallDirectory.Place,
    ) {
        val tag = newId()
        val startedAt = clock()
        var joined = !incoming
        var connectedAt: Long? = null
        val peers = linkedMapOf<String, Peer>()
        val jobs = mutableListOf<Job>()
        val me get() = place.me ?: directory.me
        val group get() = conv.takeIf { kind == CallKind.GROUP }
        fun here() = CallSignal.Here(call, tag, group, video, clock())
    }

    private val _state = MutableStateFlow<CallState?>(null)
    val state: StateFlow<CallState?> = _state.asStateFlow()

    private val _ongoing = MutableStateFlow<Map<String, Ongoing>>(emptyMap())
    /** Conversation id -> the call or voice room going on there. Includes us. */
    val ongoing: StateFlow<Map<String, Ongoing>> = _ongoing.asStateFlow()

    private var session: Session? = null
    private var mine = MediaFlags()
    private var speaking = false
    /** Calls that are over for us; late signals must not bring them back. */
    private val over = LinkedHashSet<String>()
    /** Who left which stay, and when. A greeting can arrive after its goodbye and must not bring them back. */
    private val left = LinkedHashMap<Pair<String, String>, Long>()
    private var farewell: Job? = null

    init {
        scope.launch { _ongoing.map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { some -> while (some) { delay(5_000); expireSeats() } } }
    }

    private suspend fun <T> run(block: suspend () -> T): T = scope.async { runCatching { block() } }.await().getOrThrow()

    private fun kindOf(conv: String) = when {
        conv.startsWith("srv:") -> CallKind.ROOM
        conv.startsWith("dm:") -> CallKind.DIRECT
        else -> CallKind.GROUP
    }

    // ───────────────────────── what the user does ─────────────────────────

    /** Calls a person or a group, joins the call that's already on there, or walks into a voice room. */
    suspend fun start(conv: String, video: Boolean) = run {
        val current = session
        if (current?.conv == conv) {
            if (!current.joined) join(current)
            return@run
        }
        if (current != null) throw CallException("You're already in a call")
        val place = directory.place(conv) ?: throw CallException("You can't call here")
        val kind = kindOf(conv)
        val running = _ongoing.value[conv]
        if ((running?.people?.size ?: 0) >= MAX_PEOPLE) throw CallException("It's full. $MAX_PEOPLE people can talk at once.")
        val call = if (kind == CallKind.ROOM) conv else running?.call ?: newId()
        val people = directory.people(conv)
        if (kind != CallKind.ROOM && people.isEmpty()) throw CallException("There's nobody to call")
        val s = Session(call, conv, kind, false, video, place.me ?: directory.me, place)
        session = s
        over -= call
        mine = MediaFlags(mic = place.maySpeak, camera = video && place.maySpeak)
        speaking = false
        if (kind != CallKind.ROOM && running == null) {
            people.take(MAX_RING).forEach { s.peers[it.id] = Peer(it) }
            ring(s)
        } else {
            running?.people?.forEach { (id, seat) -> if (id != s.me) people.firstOrNull { it.id == id }?.let { s.peers[id] = Peer(it).apply { tag = seat.tag } } }
        }
        settle(s)
    }

    /** Picks up. [camera] decides whether we answer a video call with a picture. */
    suspend fun accept(camera: Boolean = true) = run {
        val s = session?.takeIf { it.incoming && !it.joined } ?: return@run
        join(s, camera)
    }

    private suspend fun join(s: Session, camera: Boolean = true) {
        s.joined = true
        mine = MediaFlags(mic = s.place.maySpeak, camera = camera && s.video && s.place.maySpeak)
        s.jobs.forEach { it.cancel() }
        s.jobs.clear()
        settle(s)
    }

    /** We are in: let everyone know, connect to those we know of and keep both going. */
    private suspend fun settle(s: Session) {
        seat(s.conv, s.call, s.video, s.me, s.tag, Long.MAX_VALUE)
        s.peers.values.filter { it.tag != null }.forEach { it.state = LinkState.CONNECTING; connect(s, it) }
        publish()
        if (s.incoming || s.kind == CallKind.ROOM || s.peers.values.any { it.tag != null }) announce(s)
        s.jobs += scope.launch {
            while (isActive) {
                delay(timing.heartbeat)
                check(s)
                if (session === s) announce(s)
            }
        }
    }

    suspend fun decline() = run {
        val s = session?.takeIf { it.incoming && !it.joined } ?: return@run
        s.peers[s.caller]?.let { send(it.party, CallSignal.Gone(s.call, null, CallSignal.Reason.DECLINED), stored = true) }
        finish(s, EndReason.DECLINED)
    }

    /** Another device of ours deals with this call: no more ringing here, and nobody is told, because we are still in it. */
    suspend fun taken(call: String) = run {
        val s = session?.takeIf { it.call == call }
        if (s == null) { if (!call.startsWith("srv:")) note(over, call); return@run }
        val last = snapshot(s)
        drop(s)
        speaking = false
        farewell?.cancel()
        if (!s.joined) { _state.value = null; return@run }
        _state.value = last.copy(phase = CallPhase.ENDED, ended = EndReason.ELSEWHERE, speaking = false)
        farewell = scope.launch { delay(timing.farewell); if (session == null) _state.value = null }
    }

    suspend fun hangUp() = run {
        val s = session ?: return@run
        if (!s.joined) return@run
        leave(s)
        finish(s, EndReason.HUNG_UP)
    }

    private suspend fun leave(s: Session) {
        val bye = CallSignal.Gone(s.call, s.tag)
        // A phone that is still asleep has the ring waiting; the goodbye must wait there too.
        val stored = s.connectedAt == null
        when (s.kind) {
            CallKind.DIRECT -> s.peers.values.forEach { send(it.party, bye, stored) }
            CallKind.GROUP -> directory.people(s.conv).forEach { send(it, bye, stored && it.id in s.peers) }
            CallKind.ROOM -> {
                // Also those we only greeted so far: they already wait for us to connect.
                s.peers.values.filter { it.link != null || it.tend != null }.forEach { send(it.party, bye, false) }
                scope.launch { runCatching { net.sayVoice(s.conv, s.tag, false) } }
            }
        }
    }

    /** Tells everyone what we send now. The media itself is switched by the caller. */
    suspend fun setMedia(change: (MediaFlags) -> MediaFlags) = run {
        val s = session ?: return@run
        val next = change(mine)
        mine = if (s.place.maySpeak) next else MediaFlags(mic = false)
        if (!mine.mic) speaking = false
        s.peers.values.forEach { it.link?.tell(mine) }
        publish()
    }

    /** Measurements from the media engine. A null id means our own microphone. */
    suspend fun onMeasured(id: String?, speaks: Boolean, direct: Boolean?) = run {
        if (id == null) speaking = speaks && mine.mic
        else session?.peers?.get(id)?.let { it.speaking = speaks && it.flags.mic && it.party.maySpeak; if (direct != null) it.direct = direct }
        publish()
    }

    // ───────────────────────── ringing ─────────────────────────

    private fun ring(s: Session) {
        val signal = CallSignal.Ring(s.call, s.tag, s.group, s.video, clock())
        s.jobs += scope.launch {
            s.peers.values.toList().forEach { send(it.party, signal, stored = true) }
            for (pause in timing.reRing) {
                delay(pause)
                s.peers.values.filter { it.tag == null && !it.heard }.forEach { send(it.party, signal, stored = true) }
            }
        }
        s.jobs += scope.launch {
            delay(timing.ring)
            val silent = s.peers.values.filter { it.tag == null }
            silent.forEach { send(it.party, CallSignal.Gone(s.call, s.tag), stored = true); s.peers.remove(it.id) }
            if (s.peers.isEmpty()) launchFinish(s, EndReason.NO_ANSWER) else publish()
        }
    }

    private suspend fun onRing(from: Party, conv: String, r: CallSignal.Ring) {
        val s = session
        if (s?.call == r.call) {
            if (s.incoming && !s.joined) send(from, CallSignal.Ringing(r.call)) else if (s.joined) send(from, s.here())
            return
        }
        val kind = kindOf(conv)
        val late = clock() - r.at > timing.ring + timing.skew
        if (late || r.call in over) {
            if (!late && !wasMissed(r.call)) return
            missed(r, conv, kind, from)
            return
        }
        if (kind == CallKind.GROUP) seat(conv, r.call, r.video, from.id, r.tag, clock() + timing.seat)
        if (s == null && elsewhere()) {
            send(from, CallSignal.Gone(r.call, null, CallSignal.Reason.BUSY), stored = true)
            missed(r, conv, kind, from)
            return
        }
        if (s != null) {
            if (s.conv != conv) {
                send(from, CallSignal.Gone(r.call, null, CallSignal.Reason.BUSY), stored = true)
                missed(r, conv, kind, from)
                return
            }
            val waiting = s.connectedAt == null
            if (kind == CallKind.DIRECT && !waiting) {
                // They aren't in our old call any more, or they wouldn't be calling again.
                finish(s, EndReason.LEFT)
            } else {
                // Two calls to the same place at once: everybody settles on the lower one.
                if (r.call > s.call) return
                val join = s.joined
                if (join && kind == CallKind.GROUP) leave(s)
                drop(s)
                val moved = incoming(from, conv, kind, r) ?: return
                if (join) join(moved)
                return
            }
        }
        incoming(from, conv, kind, r)
    }

    private suspend fun incoming(from: Party, conv: String, kind: CallKind, r: CallSignal.Ring): Session? {
        val place = directory.place(conv) ?: return null
        val s = Session(r.call, conv, kind, true, r.video, from.id, place)
        s.peers[from.id] = Peer(from).apply { tag = r.tag }
        _ongoing.value[conv]?.takeIf { it.call == r.call }?.people?.forEach { (id, seat) ->
            if (id != s.me && id != from.id) directory.person(conv, id)?.let { p -> s.peers[id] = Peer(p).apply { tag = seat.tag } }
        }
        session = s
        farewell?.cancel()
        send(from, CallSignal.Ringing(r.call))
        s.jobs += scope.launch {
            delay(timing.ring)
            launchFinish(s, EndReason.MISSED)
        }
        publish()
        return s
    }

    /** Calls whose goodbye came before their ring. */
    private val cancelled = LinkedHashSet<String>()
    private fun wasMissed(call: String) = cancelled.remove(call)

    private suspend fun missed(r: CallSignal.Ring, conv: String, kind: CallKind, from: Party) {
        note(over, r.call)
        onFinished(CallRecord(r.call, kind, conv, from.id, from.name, true, r.video, CallRecord.Outcome.MISSED, minOf(r.at, clock()), 0))
    }

    // ───────────────────────── signals ─────────────────────────

    suspend fun onSignal(from: IdentityW, signal: CallSignal) = run {
        if (from.sign == directory.me) return@run
        val s = session?.takeIf { it.call == signal.call }
        val conv = when {
            signal.call.startsWith("srv:") -> signal.call
            s != null -> s.conv
            signal is CallSignal.Ring -> signal.group ?: "dm:${from.sign}"
            signal is CallSignal.Here -> signal.group ?: "dm:${from.sign}"
            else -> _ongoing.value.entries.firstOrNull { it.value.call == signal.call }?.key ?: "dm:${from.sign}"
        }
        // A group id in a signal is only a claim: it counts if we both belong to that group.
        if (signal is CallSignal.Ring && kindOf(conv) == CallKind.ROOM) return@run
        val party = directory.person(conv, from.sign) ?: return@run
        when (signal) {
            is CallSignal.Ring -> onRing(party, conv, signal)
            is CallSignal.Ringing -> s?.peers?.get(party.id)?.let { it.heard = true; publish() }
            is CallSignal.Here -> onHere(party, conv, signal.call, signal.tag, signal.video, direct = true)
            is CallSignal.Gone -> onGone(party, conv, signal)
            is CallSignal.Sdp -> if (s != null) onSdp(s, party, signal)
            is CallSignal.Ice -> if (s != null) onIce(s, party, signal)
        }
    }

    /** From a server: a member sits in a voice room or left it. */
    suspend fun onVoice(conv: String, who: IdentityW, tag: String, inside: Boolean) = run {
        val party = directory.person(conv, who.sign) ?: return@run
        if (inside) onHere(party, conv, conv, tag, false, direct = false) else onGone(party, conv, CallSignal.Gone(conv, tag))
    }

    /** Somebody opened the server and wants to know who is in its rooms. */
    suspend fun onProbe(serverId: String) = run {
        session?.takeIf { it.conv.startsWith("srv:$serverId:") && it.joined }?.let { net.sayVoice(it.conv, it.tag, true) }
        Unit
    }

    private suspend fun onHere(from: Party, conv: String, call: String, tag: String, video: Boolean, direct: Boolean) {
        if (hasLeft(from.id, tag)) return
        if (kindOf(conv) != CallKind.DIRECT) seat(conv, call, video, from.id, tag, clock() + timing.seat)
        val s = session
        if (s == null) {
            // They picked up a call we have already given up.
            if (direct && call in over && kindOf(conv) == CallKind.DIRECT) send(from, CallSignal.Gone(call))
            return
        }
        if (s.call != call) {
            // Two group calls grew side by side; everybody moves to the lower one.
            if (s.conv == conv && s.kind == CallKind.GROUP && s.joined && call < s.call) {
                leave(s)
                drop(s)
                val place = directory.place(conv) ?: return
                val moved = Session(call, conv, s.kind, true, s.video, from.id, place)
                moved.joined = true
                moved.peers[from.id] = Peer(from).apply { this.tag = tag }
                session = moved
                settle(moved)
            }
            return
        }
        val p = s.peers.getOrPut(from.id) { Peer(from) }
        if (p.tag != tag) {
            if (s.joined && s.peers.values.count { it.link != null } >= MAX_PEOPLE - 1) {
                s.peers.remove(from.id)
                send(from, CallSignal.Gone(s.call, null, CallSignal.Reason.FULL))
                return
            }
            p.reset()
            p.tag = tag
            if (s.joined) { p.state = LinkState.CONNECTING; connect(s, p) }
            publish()
            return
        }
        if (!s.joined || !direct) {
            if (s.joined && p.link == null && p.tend == null) connect(s, p)
            return
        }
        // Same stay, yet they ask again: they have no working connection to us.
        if (p.weOffer) {
            val now = clock()
            when {
                p.link == null -> connect(s, p)
                !p.settled -> p.offer?.let { if (now - p.offeredAt > timing.retry / 2) send(from, it) }
                now - maxOf(p.offeredAt, p.upAt) > timing.retry -> offer(s, p, restart = true)
            }
        }
    }

    private fun hasLeft(id: String, tag: String) = left[id to tag]?.let { clock() - it < timing.stale } == true

    private suspend fun onGone(from: Party, conv: String, g: CallSignal.Gone) {
        if (g.reason == CallSignal.Reason.LEFT) g.tag?.let {
            left[from.id to it] = clock()
            while (left.size > 200) left.remove(left.keys.first())
        }
        if (g.reason == CallSignal.Reason.LEFT) unseat(conv, g.call, from.id, g.tag)
        val s = session?.takeIf { it.call == g.call }
        if (s == null) {
            // The goodbye can overtake its ring on the way through the relays.
            if (g.reason == CallSignal.Reason.LEFT && g.call !in over && kindOf(conv) != CallKind.ROOM) {
                note(over, g.call)
                note(cancelled, g.call)
            }
            return
        }
        val p = s.peers[from.id] ?: return
        when (g.reason) {
            CallSignal.Reason.FULL -> {
                remove(s, p)
                if (s.joined && s.peers.values.none { it.state == LinkState.CONNECTED }) { leave(s); finish(s, EndReason.FULL) }
            }
            CallSignal.Reason.DECLINED, CallSignal.Reason.BUSY -> {
                if (p.link != null) return
                remove(s, p)
                if (s.peers.isEmpty() && s.kind != CallKind.ROOM) finish(s, if (g.reason == CallSignal.Reason.BUSY) EndReason.BUSY else EndReason.DECLINED)
            }
            CallSignal.Reason.LEFT -> {
                if (g.tag != null && p.tag != null && g.tag != p.tag) return
                remove(s, p)
                if (s.peers.isEmpty() && s.kind != CallKind.ROOM) finish(s, if (s.joined) EndReason.LEFT else EndReason.MISSED)
            }
        }
        publish()
    }

    private fun remove(s: Session, p: Peer) {
        p.reset()
        s.peers.remove(p.id)
    }

    // ───────────────────────── connecting ─────────────────────────

    private fun connect(s: Session, p: Peer) {
        p.tend?.cancel()
        p.tend = scope.launch {
            val since = clock()
            if (p.weOffer) offer(s, p, restart = p.link != null) else send(p.party, s.here())
            while (isActive && p.state != LinkState.CONNECTED) {
                delay(timing.retry)
                if (p.state == LinkState.CONNECTED) break
                if (clock() - since > timing.giveUp) {
                    launchLost(s, p)
                    break
                }
                when {
                    !p.weOffer -> send(p.party, s.here())
                    !p.settled -> p.offer?.let { send(p.party, it) }
                    clock() - p.offeredAt > timing.retry * 2 -> offer(s, p, restart = true)
                }
            }
        }
    }

    /** Runs outside [p]'s own job, which the clean-up cancels. */
    private fun launchLost(s: Session, p: Peer) = scope.launch {
        if (session !== s || s.peers[p.id] !== p) return@launch
        send(p.party, CallSignal.Gone(s.call, s.tag))
        remove(s, p)
        if (s.peers.isEmpty() && s.kind != CallKind.ROOM) finish(s, EndReason.LOST) else publish()
    }

    private fun launchFinish(s: Session, reason: EndReason) = scope.launch { if (session === s) finish(s, reason) }

    private fun open(s: Session, p: Peer): Link = p.link ?: links.open(p.id, p.weOffer, object : LinkEvents {
        fun mine(block: suspend () -> Unit) { scope.launch { if (session === s && s.peers[p.id] === p) block() } }
        override fun candidate(ice: IceW) = mine {
            p.outgoing += ice
            if (p.flush?.isActive != true) p.flush = scope.launch { delay(timing.batch); flush(s, p) }
        }
        override fun health(health: Health) = mine { onHealth(s, p, health) }
        override fun flags(flags: MediaFlags) = mine {
            p.flags = if (p.party.maySpeak) flags else MediaFlags(mic = false, sounds = flags.sounds)
            if (!p.flags.mic) p.speaking = false
            publish()
        }
    }).also { p.link = it; it.silence(!p.party.maySpeak) }

    private fun flush(s: Session, p: Peer) {
        if (p.outgoing.isEmpty()) return
        val list = p.outgoing.toList()
        p.outgoing.clear()
        send(p.party, CallSignal.Ice(s.call, s.tag, p.round, list))
    }

    private suspend fun offer(s: Session, p: Peer, restart: Boolean) {
        val link = open(s, p)
        p.round++
        p.settled = false
        p.offeredAt = clock()
        val round = p.round
        val sdp = runCatching { link.offer(restart && round > 1) }.getOrNull() ?: return
        if (p.link !== link || p.round != round) return
        val signal = CallSignal.Sdp(s.call, s.tag, p.tag, true, round, SdpCodec.pack(sdp))
        p.offer = signal
        send(p.party, signal)
    }

    private suspend fun onSdp(s: Session, from: Party, d: CallSignal.Sdp) {
        if (!s.joined) return
        if (d.to != null && d.to != s.tag) {
            // Meant for our previous stay.
            send(from, s.here())
            return
        }
        if (!d.offer) {
            val p = s.peers[from.id]?.takeIf { it.weOffer && it.tag == d.tag && it.round == d.round && !it.settled } ?: return
            val link = p.link ?: return
            val sdp = runCatching { SdpCodec.unpack(d.data) }.getOrNull() ?: return
            p.settled = true
            if (runCatching { link.accept(sdp) }.isFailure) { p.settled = false; return }
            useEarly(p)
            return
        }
        if (hasLeft(from.id, d.tag)) return
        val p = s.peers.getOrPut(from.id) { Peer(from) }
        if (p.weOffer) return
        if (p.tag != d.tag) {
            if (s.peers.values.count { it.link != null && it !== p } >= MAX_PEOPLE - 1) {
                remove(s, p)
                send(from, CallSignal.Gone(s.call, null, CallSignal.Reason.FULL))
                return
            }
            val early = p.early.filter { it.tag == d.tag }
            p.reset()
            p.early += early
            p.tag = d.tag
            p.state = LinkState.CONNECTING
            if (s.kind != CallKind.DIRECT) seat(s.conv, s.call, s.video, from.id, d.tag, clock() + timing.seat)
        }
        if (d.round < p.round) return
        if (d.round == p.round) {
            p.answer?.let { send(from, it) }
            return
        }
        p.round = d.round
        p.answer = null
        p.settled = false
        publish()
        val sdp = runCatching { SdpCodec.unpack(d.data) }.getOrNull() ?: return
        val link = open(s, p)
        val answer = runCatching { link.answer(sdp) }.getOrNull() ?: return
        if (p.link !== link || p.round != d.round) return
        p.settled = true
        p.answer = CallSignal.Sdp(s.call, s.tag, d.tag, false, d.round, SdpCodec.pack(answer)).also { send(from, it) }
        useEarly(p)
        if (p.tend?.isActive != true && p.state != LinkState.CONNECTED) connectLater(s, p)
    }

    /** We answered; if nothing comes of it, ask again. */
    private fun connectLater(s: Session, p: Peer) {
        p.tend = scope.launch {
            delay(timing.retry * 2)
            if (p.state != LinkState.CONNECTED) launchConnect(s, p)
        }
    }

    private fun launchConnect(s: Session, p: Peer) = scope.launch { if (session === s && s.peers[p.id] === p) connect(s, p) }

    private fun onIce(s: Session, from: Party, ice: CallSignal.Ice) {
        if (!s.joined) return
        val p = s.peers.getOrPut(from.id) { Peer(from) }
        if (p.settled && p.tag == ice.tag && p.round == ice.round) {
            p.link?.candidates(ice.candidates.take(MAX_ICE))
        } else {
            // Relays don't keep order: candidates can beat the description they belong to.
            if (p.early.size >= MAX_EARLY) p.early.removeFirst()
            p.early += ice
        }
    }

    private fun useEarly(p: Peer) {
        p.early.filter { it.tag == p.tag && it.round == p.round }.forEach { p.link?.candidates(it.candidates.take(MAX_ICE)) }
        p.early.removeAll { it.tag != p.tag || it.round <= p.round }
    }

    private fun onHealth(s: Session, p: Peer, health: Health) {
        when (health) {
            Health.UP -> {
                p.state = LinkState.CONNECTED
                p.upAt = clock()
                p.tend?.cancel()
                p.tend = null
                if (s.connectedAt == null) s.connectedAt = clock()
                p.link?.tell(mine)
            }
            Health.SHAKY, Health.DOWN -> {
                if (p.state != LinkState.CONNECTED) return
                p.state = LinkState.RECONNECTING
                p.speaking = false
                p.tend?.cancel()
                p.tend = scope.launch {
                    // A short hiccup heals by itself.
                    if (health == Health.SHAKY) delay(timing.shaky)
                    launchConnect(s, p)
                }
            }
        }
        publish()
    }

    // ───────────────────────── keeping it going ─────────────────────────

    /** Repeats that we are here, for those who can't tell from a connection. */
    private suspend fun announce(s: Session) {
        when (s.kind) {
            CallKind.ROOM -> scope.launch { runCatching { net.sayVoice(s.conv, s.tag, true) } }
            CallKind.GROUP -> directory.people(s.conv).filter { s.peers[it.id]?.state != LinkState.CONNECTED }.forEach { send(it, s.here()) }
            CallKind.DIRECT -> Unit
        }
    }

    /** Somebody may have been removed, or lost the right to speak, while the call went on. */
    private suspend fun check(s: Session) {
        val place = directory.place(s.conv)
        if (session !== s) return
        if (place == null) {
            leave(s)
            finish(s, EndReason.REMOVED)
            return
        }
        s.place = place
        if (!place.maySpeak && mine != MediaFlags(mic = false)) {
            mine = MediaFlags(mic = false)
            s.peers.values.forEach { it.link?.tell(mine) }
        }
        val people = directory.people(s.conv).associateBy { it.id }
        s.peers.values.toList().forEach { p ->
            val now = people[p.id]
            when {
                now == null -> { send(p.party, CallSignal.Gone(s.call, s.tag)); unseat(s.conv, s.call, p.id, null); remove(s, p) }
                now != p.party -> {
                    p.party = now
                    p.link?.silence(!now.maySpeak)
                    if (!now.maySpeak) p.flags = MediaFlags(mic = false, sounds = p.flags.sounds)
                }
            }
        }
        publish()
    }

    private fun seat(conv: String, call: String, video: Boolean, id: String, tag: String, until: Long) = _ongoing.update { all ->
        val now = all[conv]
        // Two calls in one group: the lower id is the one that stays.
        if (now != null && now.call != call && now.call < call && now.people.isNotEmpty()) return@update all
        val people = if (now?.call == call) now.people else emptyMap()
        all + (conv to Ongoing(call, video || now?.takeIf { it.call == call }?.video == true, people + (id to Ongoing.Seat(tag, until))))
    }

    private fun unseat(conv: String, call: String, id: String, tag: String?) = _ongoing.update { all ->
        val now = all[conv]?.takeIf { it.call == call } ?: return@update all
        val seat = now.people[id] ?: return@update all
        if (tag != null && seat.tag != tag) return@update all
        val left = now.people - id
        if (left.isEmpty()) all - conv else all + (conv to now.copy(people = left))
    }

    private fun expireSeats() {
        val now = clock()
        val s = session
        _ongoing.update { all ->
            all.mapNotNull { (conv, o) ->
                val left = o.people.filter { (id, seat) -> seat.until > now || s?.conv == conv && s.peers[id]?.state == LinkState.CONNECTED }
                if (left.isEmpty()) null else conv to if (left.size == o.people.size) o else o.copy(people = left)
            }.toMap()
        }
    }

    // ───────────────────────── ending ─────────────────────────

    /** Forgets a call without a trace: another one takes its place. */
    private fun drop(s: Session) {
        s.jobs.forEach { it.cancel() }
        s.peers.values.forEach { it.reset() }
        unseat(s.conv, s.call, s.me, s.tag)
        note(over, s.call)
        if (session === s) session = null
    }

    private suspend fun finish(s: Session, reason: EndReason) {
        if (session !== s) return
        val last = snapshot(s)
        // Whoever is left alone in a group call ends it, and the rest of the group should know.
        if (s.joined && s.kind == CallKind.GROUP && reason !in SAID_GOODBYE) leave(s)
        drop(s)
        speaking = false
        _state.value = last.copy(phase = CallPhase.ENDED, ended = reason, speaking = false)
        farewell?.cancel()
        farewell = scope.launch { delay(timing.farewell); if (session == null) _state.value = null }
        if (s.kind == CallKind.ROOM) { over -= s.call; return }
        val talked = s.connectedAt?.let { clock() - it } ?: 0
        val outcome = when {
            s.connectedAt != null -> CallRecord.Outcome.ANSWERED
            s.incoming -> when { reason == EndReason.DECLINED -> CallRecord.Outcome.DECLINED; s.joined -> CallRecord.Outcome.FAILED; else -> CallRecord.Outcome.MISSED }
            reason == EndReason.BUSY -> CallRecord.Outcome.BUSY
            reason == EndReason.DECLINED -> CallRecord.Outcome.DECLINED
            reason == EndReason.LOST || reason == EndReason.FULL || reason == EndReason.REMOVED -> CallRecord.Outcome.FAILED
            else -> CallRecord.Outcome.NO_ANSWER
        }
        // Somebody who gave up calling has left the call already, so ask who they are.
        val caller = last.caller?.name ?: if (s.incoming) directory.person(s.conv, s.caller)?.name.orEmpty() else ""
        onFinished(CallRecord(s.call, s.kind, s.conv, s.caller, caller, s.incoming, s.video, outcome, s.startedAt, talked))
    }

    private fun publish() {
        val s = session ?: return
        _state.value = snapshot(s)
    }

    private fun snapshot(s: Session) = CallState(
        call = s.call, kind = s.kind, conversationId = s.conv, title = s.place.title, avatar = s.place.avatar,
        phase = when {
            !s.joined -> CallPhase.INCOMING
            s.connectedAt != null || s.kind == CallKind.ROOM -> CallPhase.ACTIVE
            s.incoming || s.peers.values.any { it.tag != null } -> CallPhase.CONNECTING
            else -> CallPhase.OUTGOING
        },
        incoming = s.incoming, video = s.video, callerId = s.caller, startedAt = s.startedAt, connectedAt = s.connectedAt,
        people = s.peers.values.map { CallPerson(it.id, it.party.name, it.party.avatar, it.state, it.flags, it.party.maySpeak, it.speaking, it.direct) },
        reached = s.peers.values.any { it.heard }, me = mine, maySpeak = s.place.maySpeak, speaking = speaking, ended = null,
    )

    private fun send(to: Party, signal: CallSignal, stored: Boolean = false) {
        scope.launch { runCatching { net.send(to, signal, stored) } }
    }

    private fun note(set: LinkedHashSet<String>, id: String) {
        set += id
        while (set.size > 200) set.remove(set.first())
    }

    companion object {
        /** Everybody sends to everybody, so this is as far as a phone's upload goes. */
        const val MAX_PEOPLE = 8
        private const val MAX_RING = 31
        private val SAID_GOODBYE = setOf(EndReason.HUNG_UP, EndReason.FULL, EndReason.REMOVED)
        private const val MAX_ICE = 40
        private const val MAX_EARLY = 24
        fun newId() = Rand.bytes(16).toHex()
    }
}
