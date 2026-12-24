@file:OptIn(ExperimentalSerializationApi::class)

package com.fetch.core.protocol

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LinkWireTest {
    /** The kind of a message is written as "t"; a field of that name would break it only once it is sent. */
    @Test fun `no field takes the place of the kind`() {
        fun kinds(d: SerialDescriptor) = d.getElementDescriptor(1).elementDescriptors.toList()
        (kinds(LinkMsg.serializer().descriptor) + kinds(Act.serializer().descriptor)).also { assertTrue(it.size > 70) }.forEach { d ->
            assertFalse(d.serialName, "t" in d.elementNames)
        }
    }

    @Test fun `a code belongs to one computer and one moment`() {
        val a = LinkCode.keys(); val b = LinkCode.keys()
        val n = LinkCode.nonce()
        val code = LinkCode.of(a.identity, n)
        assertTrue(LinkCode.looksRight(code))
        assertTrue(LinkCode.looksRight(LinkCode.picture(code)))
        assertTrue(LinkCode.looksRight(" " + LinkCode.spoken(code).uppercase() + "\n"))
        assertTrue(LinkCode.fits(LinkCode.spoken(code), LinkMsg.Card(a.identity, n, "PC", "Windows")))
        assertFalse("somebody else's keys", LinkCode.fits(code, LinkMsg.Card(b.identity, n, "PC", "Windows")))
        assertFalse("an old code", LinkCode.fits(code, LinkMsg.Card(a.identity, LinkCode.nonce(), "PC", "Windows")))
        assertNotEquals(code, LinkCode.of(b.identity, n))
        assertFalse(LinkCode.looksRight(code.dropLast(1)))
        assertFalse(LinkCode.looksRight(code.dropLast(1) + "o"))
        assertEquals("both meet at the same place", LinkCode.meeting(code).identity, LinkCode.meeting(LinkCode.picture(LinkCode.spoken(code))).identity)
    }

    @Test fun `messages survive being cut, mixed and doubled`() {
        val big = LinkMsg.Loaded(1, Random(1).nextBytes(200_000))
        val small = LinkMsg.Typing("dm:x", true)
        val a = LinkCodec.cut(LinkCodec.pack(big), LinkCodec.RELAY_PIECE)
        val b = LinkCodec.cut(LinkCodec.pack(small), LinkCodec.RELAY_PIECE)
        assertTrue(a.size > 5); assertEquals(1, b.size)
        assertTrue(a.all { it.size <= LinkCodec.RELAY_PIECE + 20 })
        val j = LinkCodec.Joiner()
        val out = (a + a.take(3) + b).shuffled(Random(3)).mapNotNull(j::add).map(LinkCodec::unpack)
        assertTrue(small in out)
        assertArrayEquals(big.data, out.filterIsInstance<LinkMsg.Loaded>().single().data)
    }

    @Test fun `rubbish is ignored`() {
        val j = LinkCodec.Joiner()
        assertNull(j.add(ByteArray(3)))
        assertNull(j.add(ByteArray(12)))
        repeat(200) { runCatching { j.add(Random(it).nextBytes(60))?.let(LinkCodec::unpack) }.onFailure { e -> assertTrue("$e", e is ProtocolException || e is kotlinx.serialization.SerializationException) } }
    }
}
