package com.fetch.core.protocol

import com.fetch.core.crypto.DecryptionException
import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.Schnorr
import com.fetch.core.crypto.X25519
import com.fetch.core.crypto.hexToBytes
import com.fetch.core.crypto.toHex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    /** How 1.2.1 declared a shared background. */
    @kotlinx.serialization.Serializable
    private data class OldBackdrop(val value: String, val at: Long)

    @Test fun `a look goes along with the background, and versions without looks still understand it`() {
        val look = ChatLook(dim = 30, mine = 0xFF3050FF, theirs = 0xFF202020)
        val text = WireJson.encodeToString(Body.serializer(), Body.Backdrop("preset:space", 7, look = look))
        assertEquals(look, (WireJson.decodeFromString(Body.serializer(), text) as Body.Backdrop).look)
        assertEquals(OldBackdrop("preset:space", 7), WireJson.decodeFromString(OldBackdrop.serializer(), text))
        // The usual look is told as well: only from an old version there is none at all.
        assertEquals(ChatLook(), (WireJson.decodeFromString(Body.serializer(), WireJson.encodeToString(Body.serializer(), Body.Backdrop("", 7, look = ChatLook()))) as Body.Backdrop).look)
        assertNull((WireJson.decodeFromString(Body.serializer(), """{"t":"backdrop","value":"preset:space","at":7}""") as Body.Backdrop).look)
    }

    @Test fun `a look from somebody else is made to fit`() {
        assertEquals(ChatLook(ChatLook.MAX_DIM, 0xFF123456, 0, 0xFF000001), ChatLook(900, 0x123456, 0, 0x7F000001).clean())
        assertEquals("nothing to fade from", ChatLook(), ChatLook(-5, 0, 0xFFFFFFFF).clean())
        assertEquals(ChatLook(), ChatLook.read("not json")); assertNull(ChatLook().write())
        assertEquals(ChatLook(dim = 20), ChatLook.read(ChatLook(dim = 20).write()))
    }


    private fun newKeys(): LocalKeys {
        val sign = Ed25519.generate()
        val dh = X25519.generate()
        val inbox = Schnorr.generatePrivateKey()
        return LocalKeys(sign.private, dh.private, inbox, IdentityW(sign.public.toHex(), dh.public.toHex(), Schnorr.publicKey(inbox).toHex()))
    }

    /** What 1.1 knew of a look. */
    @kotlinx.serialization.Serializable
    private data class OldLook(@kotlinx.serialization.SerialName("c") val accent: Long = 0, @kotlinx.serialization.SerialName("x") val effect: String = "")

    @Test
    fun aLookWithABanner_isReadByOlderVersions_andTheOtherWayRound() {
        val now = ProfileLookW(accent = 5, effect = "rain", banner = "devil")
        val text = WireJson.encodeToString(ProfileLookW.serializer(), now)
        assertEquals(now, WireJson.decodeFromString(ProfileLookW.serializer(), text))
        assertEquals(OldLook(5, "rain"), WireJson.decodeFromString(OldLook.serializer(), text))
        assertEquals(ProfileLookW(accent = 5, effect = "rain"), WireJson.decodeFromString(ProfileLookW.serializer(), WireJson.encodeToString(OldLook.serializer(), OldLook(5, "rain"))))
        assertFalse("nobody pays for a banner they don't have", "\"b\"" in WireJson.encodeToString(ProfileLookW.serializer(), ProfileLookW(accent = 5)))
    }

    @Test
    fun contactCode_roundTrips_andDetectsTypos() {
        val k = newKeys()
        val code = ContactCode.encode(k.identity)
        assertEquals(k.identity, ContactCode.decode(code))
        assertEquals(k.identity, ContactCode.decode(ContactCode.pretty(code).lowercase()))
        val broken = code.dropLast(1) + (if (code.last() == 'A') 'B' else 'A')
        assertThrows(ProtocolException::class.java) { ContactCode.decode(broken) }
        assertEquals("hunter22", ContactCode.passwordFrom("$code#hunter22"))
    }

    @Test
    fun safetyCode_isSymmetric_20chars_andDiffersPerPair() {
        val a = newKeys().identity
        val b = newKeys().identity
        val c = newKeys().identity
        assertEquals(SafetyCode.compute(a, b), SafetyCode.compute(b, a))
        assertEquals(20, SafetyCode.compute(a, b).length)
        assertNotEquals(SafetyCode.compute(a, b), SafetyCode.compute(a, c))
    }

    @Test
    fun contactProof_acceptsRightPassword_rejectsWrong() {
        val alice = newKeys().identity
        val bob = newKeys().identity
        val proof = ContactProof.create("correct horse", alice, bob, "ek", 42)
        val key = ContactProof.passwordKey("correct horse", alice)
        assertTrue(ContactProof.verify(key, bob, "ek", 42, proof))
        assertFalse(ContactProof.verify(ContactProof.passwordKey("wrong", alice), bob, "ek", 42, proof))
        assertFalse(ContactProof.verify(key, bob, "ek", 43, proof))
        // Typed back in capitals or without dashes, a password still proves the same thing.
        val typed = ContactProof.create(" 4ZTB Q8VN-czv4-V9FF ", alice, bob, "ek", 42)
        assertTrue(ContactProof.verify(ContactProof.passwordKey("4ztb-q8vn-czv4-v9ff", alice), bob, "ek", 42, typed))
    }

    @Test
    fun envelope_onlyOpensForRecipient_andRevealsSender() {
        val alice = newKeys()
        val bob = newKeys()
        val eve = newKeys()
        val frame = Frame.ContactRequest(ProfileW("Alice"), "ab", "cd", 1)
        val sealed = Envelope.seal(alice, bob.identity.dh, frame, 1000)
        val opened = Envelope.open(bob, sealed)
        assertEquals(alice.identity, opened.from)
        assertEquals(frame, opened.frame)
        assertThrows(ProtocolException::class.java) { Envelope.open(eve, sealed) }
    }

    @Test
    fun envelope_lengthIsBucketed() {
        val a = newKeys()
        val b = newKeys()
        val short = Envelope.seal(a, b.identity.dh, Frame.ContactRequest(ProfileW("x"), "", "", 1), 1)
        val longer = Envelope.seal(a, b.identity.dh, Frame.ContactRequest(ProfileW("x".repeat(40)), "", "", 1), 1)
        assertEquals(short.length, longer.length)
    }

    /** Full handshake: Bob requests, Alice accepts, both get the same session. */
    private fun establish(): Pair<RatchetState, RatchetState> {
        val alice = newKeys()
        val bob = newKeys()
        val bobEk = X25519.generate()
        val aliceEk = X25519.generate()
        val aliceRoot = SessionSetup.rootForAccepter(alice.dhPrivate, aliceEk.private, bob.identity.dh.hexToBytes(), bobEk.public)
        val bobRoot = SessionSetup.rootForRequester(bob.dhPrivate, bobEk.private, alice.identity.dh.hexToBytes(), aliceEk.public)
        assertArrayEquals(aliceRoot, bobRoot)
        val ad = SessionSetup.associatedData(bob.identity, alice.identity)
        val bobState = DoubleRatchet.initSender(bobRoot, aliceEk.public, ad)
        val aliceState = DoubleRatchet.initReceiver(aliceRoot, aliceEk.private, aliceEk.public, ad)
        return aliceState to bobState
    }

    @Test
    fun ratchet_conversationBothWays_withOutOfOrderDelivery() {
        var (alice, bob) = establish()
        assertFalse(alice.canSend)

        val m1 = DoubleRatchet.encrypt(bob, "hello".toByteArray()).also { bob = it.first }.second
        val m2 = DoubleRatchet.encrypt(bob, "second".toByteArray()).also { bob = it.first }.second
        val m3 = DoubleRatchet.encrypt(bob, "third".toByteArray()).also { bob = it.first }.second

        // Third arrives first.
        DoubleRatchet.decrypt(alice, m3).let { alice = it.first; assertEquals("third", it.second.decodeToString()) }
        DoubleRatchet.decrypt(alice, m1).let { alice = it.first; assertEquals("hello", it.second.decodeToString()) }
        assertTrue(alice.canSend)

        val r1 = DoubleRatchet.encrypt(alice, "hi bob".toByteArray()).also { alice = it.first }.second
        DoubleRatchet.decrypt(bob, r1).let { bob = it.first; assertEquals("hi bob", it.second.decodeToString()) }

        DoubleRatchet.decrypt(alice, m2).let { alice = it.first; assertEquals("second", it.second.decodeToString()) }

        // Several rounds to exercise repeated DH ratchet steps.
        repeat(5) { i ->
            val a = DoubleRatchet.encrypt(alice, "a$i".toByteArray()).also { alice = it.first }.second
            DoubleRatchet.decrypt(bob, a).let { bob = it.first; assertEquals("a$i", it.second.decodeToString()) }
            val b = DoubleRatchet.encrypt(bob, "b$i".toByteArray()).also { bob = it.first }.second
            DoubleRatchet.decrypt(alice, b).let { alice = it.first; assertEquals("b$i", it.second.decodeToString()) }
        }
    }

    @Test
    fun ratchet_rejectsReplayAndTampering_withoutCorruptingState() {
        var (alice, bob) = establish()
        val m1 = DoubleRatchet.encrypt(bob, "once".toByteArray()).also { bob = it.first }.second
        alice = DoubleRatchet.decrypt(alice, m1).first
        assertThrows(DecryptionException::class.java) { DoubleRatchet.decrypt(alice, m1) }

        val m2 = DoubleRatchet.encrypt(bob, "real".toByteArray()).also { bob = it.first }.second
        val tampered = RatchetMessage(m2.header, m2.ciphertext.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() })
        assertThrows(DecryptionException::class.java) { DoubleRatchet.decrypt(alice, tampered) }
        // The untouched state still decrypts the genuine message.
        assertEquals("real", DoubleRatchet.decrypt(alice, m2).second.decodeToString())
    }

    @Test
    fun ratchet_stateSurvivesSerialization() {
        var (alice, bob) = establish()
        val m = DoubleRatchet.encrypt(bob, "persist".toByteArray()).also { bob = it.first }.second
        val json = WireJson.encodeToString(RatchetState.serializer(), alice)
        val restored = WireJson.decodeFromString(RatchetState.serializer(), json)
        assertEquals("persist", DoubleRatchet.decrypt(restored, m).second.decodeToString())
    }

    @Test
    fun senderKeys_groupMessage_outOfOrder_andForgeryRejected() {
        var mine = SenderKeys.newChain()
        var theirs = SenderKeys.fromDistribution(SenderKeys.distribution("g1", mine))
        val msgs = (0 until 4).map { i ->
            SenderKeys.encrypt("g1", mine, "m$i".toByteArray()).also { mine = it.first }.second
        }
        SenderKeys.decrypt(theirs, msgs[2]).let { theirs = it.first; assertEquals("m2", it.second.decodeToString()) }
        SenderKeys.decrypt(theirs, msgs[0]).let { theirs = it.first; assertEquals("m0", it.second.decodeToString()) }
        SenderKeys.decrypt(theirs, msgs[3]).let { theirs = it.first; assertEquals("m3", it.second.decodeToString()) }

        // A member who knows the chain key but not the signing key can't forge.
        val forger = SenderKeys.fromDistribution(SenderKeys.distribution("g1", mine)).copy(signPrivate = Ed25519.generate().private)
        val forged = SenderKeys.encrypt("g1", forger, "fake".toByteArray()).second
        assertThrows(DecryptionException::class.java) { SenderKeys.decrypt(theirs, forged) }
    }

    /** The message comes first, then the key we asked for, and the one it was written with last. */
    @Test
    fun senderKeys_theSameKeyTwice_inAnyOrder_losesNothing() {
        var mine = SenderKeys.newChain()
        val first = SenderKeys.distribution("g1", mine)
        val keys = mutableListOf(first)
        val msgs = (0 until 5).map { i -> SenderKeys.encrypt("g1", mine, "m$i".toByteArray()).also { mine = it.first; keys += SenderKeys.distribution("g1", mine) }.second }
        fun opens(c: SenderChain, i: Int): SenderChain { val (next, text) = SenderKeys.decrypt(c, msgs[i]); assertEquals("m$i", text.decodeToString()); return next }

        var theirs = SenderKeys.take(null, keys[1])
        assertEquals(1, theirs.start)
        assertThrows(DecryptionException::class.java) { SenderKeys.decrypt(theirs, msgs[0]) }
        theirs = opens(theirs, 2)
        theirs = SenderKeys.take(theirs, first)
        assertEquals(0, theirs.start)
        listOf(0, 4, 1, 3).forEach { theirs = opens(theirs, it) }

        // The other way round the later key says nothing new.
        var other = SenderKeys.take(SenderKeys.take(null, first), keys[3])
        (0 until 5).forEach { other = opens(other, it) }
        // A new chain, after somebody was removed, always counts.
        val new = SenderKeys.newChain()
        assertEquals(new.chainId, SenderKeys.take(other, SenderKeys.distribution("g1", new)).chainId)
    }

    @Test
    fun gapTracker_findsMissingRanges() {
        var s = GapState()
        listOf(1L, 2L, 5L, 6L, 9L).forEach { s = GapTracker.record(s, it).first }
        assertEquals(2L, s.contiguous)
        assertEquals(listOf(3L..4L, 7L..8L), GapTracker.missing(s))
        assertFalse(GapTracker.record(s, 5).second)
        listOf(3L, 4L).forEach { s = GapTracker.record(s, it).first }
        assertEquals(6L, s.contiguous)
        assertEquals(s, GapTracker.decode(GapTracker.encode(s)))
    }

    @Test
    fun groupState_signatureAndAuthority() {
        val owner = newKeys()
        val member = newKeys()
        val g0 = GroupSigning.sign(
            GroupW("g", "Night", null, 1, listOf(
                GroupMemberW(owner.identity, "o", "owner"),
                GroupMemberW(member.identity, "m", "member"),
            ), owner.identity.sign),
            owner.signPrivate,
        )
        assertTrue(GroupSigning.verify(g0))
        assertTrue(GroupSigning.signerAllowed(g0, null))

        val byMember = GroupSigning.sign(g0.copy(epoch = 2, title = "Mine now", signedBy = member.identity.sign), member.signPrivate)
        assertTrue(GroupSigning.verify(byMember))
        assertFalse(GroupSigning.signerAllowed(byMember, g0))

        val tampered = g0.copy(title = "x")
        assertFalse(GroupSigning.verify(tampered))
        assertTrue(GroupSigning.supersedes(g0.copy(epoch = 2), g0))
    }
}
