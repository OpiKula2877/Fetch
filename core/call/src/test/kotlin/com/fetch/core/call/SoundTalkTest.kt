package com.fetch.core.call

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SoundTalkTest {
    private var now = 0L
    private val sound = Random(1).nextBytes(40_000)

    private inner class End(val wants: (Boolean) -> Boolean = { true }) {
        lateinit var other: End
        val heard = mutableListOf<Pair<String, ByteArray>>()
        var bytes = 0
        var bend: (ByteArray) -> ByteArray = { it }
        val talk: SoundTalk = SoundTalk({ d, binary -> if (binary) { bytes += d.size; other.talk.onBytes(bend(d)) } else other.talk.onText(d.decodeToString()) }, SoundCache(), { now }, wants) { n, d, _ -> heard += n to d }
    }

    private fun pair(wants: (Boolean) -> Boolean = { true }) = (End() to End(wants)).also { (a, b) -> a.other = b; b.other = a }

    @Test fun soundTravelsOnce() {
        val (a, b) = pair()
        a.talk.play("Horn", sound)
        now += 5_000
        a.talk.play("Horn", sound)
        assertEquals(listOf("Horn", "Horn"), b.heard.map { it.first })
        assertArrayEquals(sound, b.heard[1].second)
        assertEquals(sound.size, a.bytes)
    }

    @Test fun mutedSoundsAreNotEvenAskedFor() {
        val (a, b) = pair { entrance -> !entrance }
        a.talk.play("Hello", sound, entrance = true)
        assertTrue(b.heard.isEmpty()); assertEquals(0, a.bytes)
        a.talk.play("Horn", sound)
        assertEquals(1, b.heard.size)
    }

    @Test fun changedBytesAreDropped() {
        val (a, b) = pair()
        a.bend = { p -> p.copyOf().also { it[3] = (it[3] + 1).toByte() } }
        a.talk.play("Horn", sound)
        assertTrue(b.heard.isEmpty())
    }

    @Test fun hammeringIsCut() {
        val (a, b) = pair()
        repeat(20) { a.talk.play("Horn", sound) }
        assertEquals(SoundTalk.IN_WINDOW, b.heard.size)
        now += SoundTalk.WINDOW + 1
        a.talk.play("Horn", sound)
        assertEquals(SoundTalk.IN_WINDOW + 1, b.heard.size)
    }

    @Test fun onlyOfferedSoundsAreHandedOut() {
        val (a, b) = pair()
        b.talk.onText("""{"k":"want","h":"${"0".repeat(64)}"}""")
        a.talk.onText("not json")
        a.talk.play("Big", ByteArray(SoundTalk.MAX + 1))
        assertEquals(0, a.bytes + b.bytes); assertTrue(b.heard.isEmpty())
    }
}
