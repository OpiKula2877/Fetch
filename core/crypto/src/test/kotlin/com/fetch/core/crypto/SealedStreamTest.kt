package com.fetch.core.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class SealedStreamTest {
    private val key = ByteArray(32) { it.toByte() }
    private val label = "test".toByteArray()
    private fun seal(data: ByteArray, finish: Boolean = true) = ByteArrayOutputStream().also { o -> SealedOutput(o, key, label).apply { write(data); if (finish) finish() } }.toByteArray()
    private fun open(sealed: ByteArray, key: ByteArray = this.key, label: ByteArray = this.label) = SealedInput(sealed.inputStream(), key, label).readBytes()
    private fun data(n: Int) = ByteArray(n) { (it * 31 + it / 256).toByte() }

    @Test fun `it comes back as it was, whatever its size`() {
        for (n in intArrayOf(0, 1, SealedOutput.PIECE - 1, SealedOutput.PIECE, SealedOutput.PIECE + 1, 3 * SealedOutput.PIECE + 77)) assertArrayEquals("$n", data(n), open(seal(data(n))))
        val single = ByteArrayOutputStream().also { o -> SealedOutput(o, key, label).apply { data(999).forEach { write(it.toInt()) }; finish() } }.toByteArray()
        assertArrayEquals(data(999), open(single))
    }

    @Test fun `nothing can be changed, cut off or swapped`() {
        val whole = seal(data(3 * SealedOutput.PIECE))
        val piece = 5 + SealedOutput.PIECE + 40
        assertTrue(whole.size == 3 * piece)
        val swapped = whole.copyOfRange(piece, 2 * piece) + whole.copyOfRange(0, piece) + whole.copyOfRange(2 * piece, whole.size)
        val left = whole.copyOfRange(0, piece) + whole.copyOfRange(2 * piece, whole.size)
        val ended = whole.copyOf(piece).also { it[0] = 1 }
        listOf(
            "changed" to whole.copyOf().also { it[piece + 900] = (it[piece + 900] + 1).toByte() }, "cut between pieces" to whole.copyOf(2 * piece), "cut" to whole.copyOf(whole.size - 9),
            "swapped" to swapped, "left out" to left, "said to be the last" to ended, "huge" to whole.copyOf().also { it[1] = 127 }, "empty" to ByteArray(0), "never finished" to seal(data(3 * SealedOutput.PIECE), finish = false),
        ).forEach { (what, bytes) -> assertThrows(what, DecryptionException::class.java) { open(bytes) } }
        assertThrows(DecryptionException::class.java) { open(whole, key = ByteArray(32)) }
        assertThrows(DecryptionException::class.java) { open(whole, label = "tesT".toByteArray()) }
    }
}
