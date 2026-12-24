package com.fetch.core.call

import com.fetch.core.protocol.CallSignal
import com.fetch.core.protocol.IceW
import com.fetch.core.protocol.IdentityW
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whole calls between simulated phones: a network with delays and losses, links without media. */
@OptIn(ExperimentalCoroutinesApi::class)
class CallCoreTest {
    private inner class World(val scope: TestScope) {
        val phones = linkedMapOf<String, Phone>()
        val groups = mutableMapOf<String, MutableSet<String>>()
        val mute = mutableSetOf<String>()
        var latency: (CallSignal) -> Long = { 40 }
        var lose: (from: String, to: String, CallSignal) -> Boolean = { _, _, _ -> false }
        val log = mutableListOf<Triple<String, String, CallSignal>>()
        /** Pairs whose media can't get through. */
        val blocked = mutableSetOf<Set<String>>()

        fun phone(id: String) = Phone(this, id).also { phones[id] = it }
        fun group(id: String, vararg members: String) { groups[id] = members.toMutableSet() }
        suspend fun pass(ms: Long) { scope.advanceTimeBy(ms); scope.runCurrent() }
    }

    private inner class Phone(val w: World, val id: String) : CallNet, CallDirectory, LinkFactory {
        var online = true
        val kept = mutableListOf<Pair<IdentityW, CallSignal>>()
        val records = mutableListOf<CallRecord>()
        val open = mutableMapOf<String, FakeLink>()
        val identity = IdentityW(id, "dh$id", "in$id")
        val core = CallCore(this, this, this, w.scope.backgroundScope, { w.scope.currentTime + 1_000_000 }, onFinished = { records += it })
        val state get() = core.state.value

        override suspend fun send(to: Party, signal: CallSignal, stored: Boolean) {
            w.log += Triple(id, to.id, signal)
            if (!online || w.lose(id, to.id, signal)) return
            delay(w.latency(signal))
            val other = w.phones[to.id] ?: return
            if (other.online) other.core.onSignal(identity, signal) else if (stored) other.kept += identity to signal
        }

        override suspend fun sayVoice(conversationId: String, tag: String, inside: Boolean) {
            if (!online) return
            delay(40)
            w.phones.values.filter { it !== this && it.online }.forEach { it.core.onVoice(conversationId, identity, tag, inside) }
        }

        suspend fun wake() {
            online = true
            kept.toList().also { kept.clear() }.forEach { (from, s) -> core.onSignal(from, s) }
        }

        override val me get() = id
        private fun members(conv: String): Set<String> = if (conv.startsWith("dm:")) setOf(id, conv.removePrefix("dm:")) else w.groups[conv].orEmpty()
        override suspend fun place(conversationId: String) =
            if (id in members(conversationId)) CallDirectory.Place(conversationId, null, id !in w.mute) else null
        override suspend fun people(conversationId: String): List<Party> {
            val m = members(conversationId)
            if (id !in m) return emptyList()
            return (m - id).map { Party(IdentityW(it, "dh$it", "in$it"), "Name $it", null, it !in w.mute) }
        }

        override fun open(peer: String, offerer: Boolean, events: LinkEvents): Link = FakeLink(this, peer, offerer, events).also { open[peer] = it }
        val connected get() = state?.people?.filter { it.link == LinkState.CONNECTED }?.map { it.id }?.toSet().orEmpty()
    }

    /** Comes up once both ends have both descriptions and a candidate of the other. */
    private inner class FakeLink(val phone: Phone, val peer: String, val offerer: Boolean, val events: LinkEvents) : Link {
        var closed = false
        var ready = 0
        var offers = 0
        var heard = 0
        var silenced = false
        val told = mutableListOf<MediaFlags>()
        private var up = false
        private fun other() = phone.w.phones[peer]?.open?.get(phone.id)?.takeIf { !it.closed }

        override suspend fun offer(restart: Boolean): String { offers++; up = false; emit(); return "offer$offers restart=$restart" }
        override suspend fun answer(offer: String): String { assertTrue(offer.startsWith("offer")); up = false; ready = 2; emit(); return "answer to $offer" }
        override suspend fun accept(answer: String) { assertTrue(answer.startsWith("answer")); ready = 2; tryUp() }
        override fun candidates(list: List<IceW>) { assertTrue("candidates before the description", ready == 2); heard += list.size; tryUp() }
        private fun emit() { phone.w.scope.backgroundScope.launch { delay(20); events.candidate(IceW("0", 0, "a")); events.candidate(IceW("0", 0, "b")) } }
        private fun tryUp() {
            val o = other() ?: return
            if (setOf(phone.id, peer) in phone.w.blocked) return
            if (ready == 2 && o.ready == 2 && heard > 0 && o.heard > 0) listOf(this, o).forEach { if (!it.up) { it.up = true; it.events.health(Health.UP) } }
        }
        override fun tell(flags: MediaFlags) { told += flags; other()?.events?.flags(flags) }
        override fun silence(on: Boolean) { silenced = on }
        override fun close() { closed = true; if (up) other()?.events?.health(Health.SHAKY) }
        fun fail(h: Health) { up = false; heard = 0; events.health(h) }
    }

    private fun test(block: suspend World.() -> Unit) = runTest { World(this).block() }

    @Test fun ringAnswerTalkHangUp() = test {
        val a = phone("a"); val b = phone("b")
        a.core.start("dm:b", video = false)
        assertEquals(CallPhase.OUTGOING, a.state!!.phase)
        pass(100)
        assertEquals(CallPhase.INCOMING, b.state!!.phase)
        assertEquals("Name a", b.state!!.caller!!.name)
        assertTrue(a.state!!.reached)
        b.core.accept()
        pass(2_000)
        assertEquals(CallPhase.ACTIVE, a.state!!.phase)
        assertEquals(CallPhase.ACTIVE, b.state!!.phase)
        pass(60_000)
        assertEquals(1, a.open["b"]!!.offers)
        b.core.hangUp()
        pass(100)
        assertEquals(EndReason.LEFT, a.state!!.ended)
        pass(3_000)
        assertNull(a.state); assertNull(b.state)
        assertTrue(a.open["b"]!!.closed && b.open["a"]!!.closed)
        assertEquals(CallRecord.Outcome.ANSWERED, a.records.single().outcome)
        assertTrue(b.records.single().durationMs >= 60_000)
        assertTrue(b.records.single().incoming && !a.records.single().incoming)
    }

    /** The other phone's address is nobody's business until it picks up. */
    @Test fun nothingAboutTheNetworkBeforeThePickUp() = test {
        val a = phone("a"); val b = phone("b")
        a.core.start("dm:b", true)
        pass(20_000)
        assertTrue(log.none { it.third is CallSignal.Sdp || it.third is CallSignal.Ice })
        b.core.decline()
        pass(200)
        assertEquals(EndReason.DECLINED, a.state!!.ended)
        assertTrue(log.none { it.third is CallSignal.Sdp || it.third is CallSignal.Ice })
        assertEquals(CallRecord.Outcome.DECLINED, a.records.single().outcome)
        assertEquals(CallRecord.Outcome.DECLINED, b.records.single().outcome)
    }

    @Test fun worksWhicheverSideCalls() = test {
        val a = phone("a"); val b = phone("b")
        b.core.start("dm:a", false)
        pass(100); a.core.accept(); pass(2_000)
        assertEquals(setOf("b"), a.connected)
        assertEquals(setOf("a"), b.connected)
    }

    @Test fun nobodyPicksUp() = test {
        val a = phone("a"); val b = phone("b")
        a.core.start("dm:b", false)
        pass(46_000)
        assertEquals(EndReason.NO_ANSWER, a.state!!.ended)
        pass(3_000)
        assertNull(b.state)
        assertEquals(CallRecord.Outcome.MISSED, b.records.single().outcome)
        assertTrue("a missed call says who called", b.records.single().callerName.isNotEmpty())
        assertEquals(CallRecord.Outcome.NO_ANSWER, a.records.single().outcome)
        assertEquals(1, b.records.size)
    }

    @Test fun offlinePhoneFindsOneMissedCall() = test {
        val a = phone("a"); val b = phone("b")
        b.online = false
        a.core.start("dm:b", false)
        pass(20_000)
        a.core.hangUp()
        pass(300_000)
        b.wake(); pass(100)
        assertNull(b.state)
        assertEquals(1, b.records.distinctBy { it.call }.size)
        assertEquals(CallRecord.Outcome.MISSED, b.records.first().outcome)
    }

    @Test fun cancelledRingThatArrivesAfterItsGoodbyeDoesntRing() = test {
        val a = phone("a"); val b = phone("b")
        latency = { if (it is CallSignal.Ring) 3_000 else 40 }
        a.core.start("dm:b", false)
        pass(500); a.core.hangUp(); pass(6_000)
        assertNull(b.state)
        assertEquals(CallRecord.Outcome.MISSED, b.records.single().outcome)
    }

    @Test fun bothCallEachOther() = test {
        val a = phone("a"); val b = phone("b")
        latency = { 300 }
        a.core.start("dm:b", false)
        b.core.start("dm:a", false)
        pass(5_000)
        assertEquals(setOf("b"), a.connected)
        assertEquals(setOf("a"), b.connected)
        assertEquals(a.state!!.call, b.state!!.call)
    }

    @Test fun busyWhileTalking() = test {
        val a = phone("a"); val b = phone("b"); val c = phone("c")
        a.core.start("dm:b", false); pass(100); b.core.accept(); pass(2_000)
        c.core.start("dm:a", false); pass(200)
        assertEquals(EndReason.BUSY, c.state!!.ended)
        assertEquals(CallRecord.Outcome.MISSED, a.records.single().outcome)
        assertEquals(setOf("b"), a.connected)
    }

    @Test fun survivesLostAndReorderedSignals() = test {
        val a = phone("a"); val b = phone("b")
        val dropped = mutableSetOf<String>()
        // The first of every kind of signal vanishes; the rest overtake each other.
        lose = { from, _, s -> dropped.add(from + s::class.simpleName) }
        latency = { if (it is CallSignal.Sdp) 900 else 30 }
        a.core.start("dm:b", false)
        pass(8_000)
        assertEquals(CallPhase.INCOMING, b.state!!.phase)
        b.core.accept()
        pass(30_000)
        assertEquals(setOf("b"), a.connected)
        assertEquals(setOf("a"), b.connected)
    }

    @Test fun reconnectsAfterTheNetworkChanges() = test {
        val a = phone("a"); val b = phone("b")
        a.core.start("dm:b", false); pass(100); b.core.accept(); pass(2_000)
        a.open["b"]!!.fail(Health.DOWN); b.open["a"]!!.fail(Health.SHAKY)
        pass(50)
        assertEquals(LinkState.RECONNECTING, a.state!!.people.single().link)
        assertEquals(CallPhase.ACTIVE, a.state!!.phase)
        pass(8_000)
        assertEquals(setOf("b"), a.connected)
        assertEquals(2, a.open["b"]!!.offers)
        assertFalse(a.open["b"]!!.closed)
    }

    /** Only the side that doesn't offer notices; it has to ask for a new connection. */
    @Test fun oneSidedLossIsNoticed() = test {
        val a = phone("a"); val b = phone("b")
        a.core.start("dm:b", false); pass(100); b.core.accept(); pass(20_000)
        b.open["a"]!!.fail(Health.DOWN)
        pass(15_000)
        assertTrue(a.open["b"]!!.offers >= 2)
        assertEquals(setOf("a"), b.connected)
    }

    @Test fun givesUpWhenTheOtherPhoneIsGone() = test {
        val a = phone("a"); val b = phone("b")
        a.core.start("dm:b", false); pass(100); b.core.accept(); pass(2_000)
        b.online = false
        a.open["b"]!!.fail(Health.DOWN)
        pass(43_000)
        assertNull(a.state)
        assertEquals(CallRecord.Outcome.ANSWERED, a.records.single().outcome)
    }

    @Test fun saysSoWhenPhonesCantReachEachOther() = test {
        val a = phone("a"); val b = phone("b")
        blocked += setOf("a", "b")
        a.core.start("dm:b", false); pass(100); b.core.accept(); pass(41_000)
        assertTrue(a.state?.ended == EndReason.LOST || a.records.single().outcome == CallRecord.Outcome.FAILED)
        assertEquals(CallRecord.Outcome.FAILED, b.records.single().outcome)
    }

    @Test fun mediaChangesReachTheOther() = test {
        val a = phone("a"); val b = phone("b")
        a.core.start("dm:b", true); pass(100); b.core.accept(); pass(2_000)
        assertTrue(b.state!!.people.single().media.camera)
        a.core.setMedia { it.copy(mic = false, screen = true) }
        pass(10)
        assertEquals(MediaFlags(mic = false, camera = true, screen = true), b.state!!.people.single().media)
    }

    @Test fun groupCallIsAFullMesh() = test {
        val all = listOf("a", "b", "c", "d").map { phone(it) }
        group("g", "a", "b", "c", "d")
        all[1].core.start("g", false)
        pass(200)
        listOf(all[0], all[2], all[3]).forEach { assertEquals(CallPhase.INCOMING, it.state!!.phase) }
        all[3].core.accept(); pass(2_000)
        all[0].core.accept(); pass(2_000)
        assertEquals(setOf("a", "d"), all[1].connected)
        assertEquals(setOf("b", "d"), all[0].connected)
        // The third lets it ring out, then changes their mind: the call can still be joined from the chat.
        all[2].core.decline(); pass(20_000)
        assertEquals(setOf("a", "b", "d"), all[2].core.ongoing.value["g"]!!.people.keys)
        all[2].core.start("g", false); pass(3_000)
        all.forEach { p -> assertEquals(setOf("a", "b", "c", "d") - p.id, p.connected) }
        assertEquals(1, all.map { it.state!!.call }.toSet().size)
        // The one who called leaves; the others go on.
        all[1].core.hangUp(); pass(1_000)
        assertEquals(setOf("c", "d"), all[0].connected)
        pass(3_000)
        assertEquals(setOf("a", "c", "d"), all[1].core.ongoing.value["g"]!!.people.keys)
        all[0].core.hangUp(); pass(100); all[2].core.hangUp(); pass(100)
        assertEquals(EndReason.LEFT, all[3].state!!.ended)
        pass(100)
        assertTrue(all.all { it.core.ongoing.value.isEmpty() })
    }

    @Test fun twoGroupCallsAtOnceBecomeOne() = test {
        val a = phone("a"); val b = phone("b"); val c = phone("c")
        group("g", "a", "b", "c")
        latency = { 400 }
        a.core.start("g", false); b.core.start("g", false)
        pass(2_000); c.core.accept(); pass(12_000)
        listOf(a, b, c).forEach { p -> assertEquals(p.id, setOf("a", "b", "c") - p.id, p.connected) }
    }

    @Test fun voiceRoomFillsUpToEight() = test {
        val room = "srv:s:r"
        val all = ('a'..'i').map { phone(it.toString()) }
        group(room, *all.map { it.id }.toTypedArray())
        all.take(8).forEach { it.core.start(room, false); pass(300) }
        pass(4_000)
        all.take(8).forEach { assertEquals(it.id, 7, it.connected.size) }
        val full = runCatching { all[8].core.start(room, false) }.exceptionOrNull()
        assertTrue(full is CallException)
        assertNotNull(all[8].core.ongoing.value[room])
        all[0].core.hangUp(); pass(500)
        all[8].core.start(room, false); pass(4_000)
        assertEquals(7, all[8].connected.size)
        assertTrue(all.all { it.records.isEmpty() })
    }

    @Test fun vanishedPhoneLeavesTheRoom() = test {
        val room = "srv:s:r"
        val a = phone("a"); val b = phone("b"); val c = phone("c")
        group(room, "a", "b", "c")
        a.core.start(room, false); b.core.start(room, false); pass(3_000)
        assertEquals(setOf("a", "b"), c.core.ongoing.value[room]!!.people.keys)
        b.online = false
        a.open["b"]!!.fail(Health.DOWN)
        pass(100_000)
        assertEquals(setOf("a"), c.core.ongoing.value[room]!!.people.keys)
        assertEquals(CallPhase.ACTIVE, a.state!!.phase)
        assertTrue(a.state!!.people.isEmpty())
    }

    @Test fun whoLeavesARoomRightAwayIsGone() = test {
        val room = "srv:s:r"
        // Whichever of the two has to make the offer.
        listOf("a" to "b", "b" to "a").forEach { (first, second) ->
            val stays = phone(first); val goes = phone(second)
            group(room, "a", "b")
            stays.core.start(room, false); pass(1_000)
            goes.core.start(room, false); pass(60)
            goes.core.hangUp(); pass(1_000)
            assertTrue("$second is still there", stays.state!!.people.isEmpty())
            stays.core.hangUp(); pass(1_000)
        }
    }

    @Test fun aGoodbyeThatOvertakesTheGreetingCounts() = test {
        val room = "srv:s:r"
        listOf("a" to "b", "b" to "a").forEach { (first, second) ->
            val stays = phone(first); val goes = phone(second); val watches = phone("c")
            group(room, "a", "b", "c")
            latency = { if (it is CallSignal.Here || it is CallSignal.Sdp) 900 else 40 }
            stays.core.start(room, false); pass(2_000)
            goes.core.start(room, false); pass(10)
            goes.core.hangUp(); pass(3_000)
            assertTrue("$second is still there", stays.state!!.people.isEmpty())
            assertEquals(setOf(first), watches.core.ongoing.value[room]!!.people.keys)
            // Coming back is a new stay.
            latency = { 40 }
            goes.core.start(room, false); pass(3_000)
            assertEquals(setOf(second), stays.connected)
            goes.core.hangUp(); stays.core.hangUp(); pass(3_000)
        }
    }

    @Test fun whoMayNotSpeakIsNotHeard() = test {
        val room = "srv:s:r"
        val a = phone("a"); val b = phone("b")
        group(room, "a", "b"); mute += "b"
        a.core.start(room, false); b.core.start(room, false); pass(3_000)
        assertTrue(a.open["b"]!!.silenced)
        assertFalse(b.state!!.me.mic)
        b.core.setMedia { MediaFlags(mic = true, camera = true) }
        assertEquals(MediaFlags(mic = false), b.state!!.me)
        assertFalse(a.state!!.people.single().media.mic)
        mute.clear(); pass(31_000)
        assertFalse(a.open["b"]!!.silenced)
        b.core.setMedia { it.copy(mic = true) }; pass(10)
        assertTrue(a.state!!.people.single().media.mic)
    }

    @Test fun removedMemberIsCutOff() = test {
        val room = "srv:s:r"
        val a = phone("a"); val b = phone("b")
        group(room, "a", "b")
        a.core.start(room, false); b.core.start(room, false); pass(3_000)
        groups[room]!!.remove("b"); pass(31_000)
        assertTrue(a.open["b"]!!.closed)
        assertTrue(a.state!!.people.isEmpty())
        assertTrue(b.state == null || b.state!!.ended == EndReason.REMOVED)
    }

    @Test fun strangersCantRing() = test {
        val a = phone("a"); phone("x")
        group("g", "a", "b")
        a.core.onSignal(IdentityW("x", "dhx", "inx"), CallSignal.Ring("1", "t", "g", false, scope.currentTime + 1_000_000))
        pass(100)
        assertNull(a.state)
        assertTrue(a.core.ongoing.value.isEmpty())
    }

    @Test fun callingBackAfterACrash() = test {
        val a = phone("a"); val b = phone("b")
        a.core.start("dm:b", false); pass(100); b.core.accept(); pass(2_000)
        // The app on phone A dies without a goodbye and calls again.
        val again = Phone(this, "a").also { phones["a"] = it }
        again.core.start("dm:b", false); pass(300)
        assertEquals(CallPhase.INCOMING, b.state!!.phase)
        b.core.accept(); pass(3_000)
        assertEquals(setOf("a"), b.connected)
        assertEquals(setOf("b"), again.connected)
    }
}
