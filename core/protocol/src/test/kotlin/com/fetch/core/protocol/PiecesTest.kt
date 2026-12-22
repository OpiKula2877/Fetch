package com.fetch.core.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Random

class PiecesTest {
    private fun bytes(n: Int, seed: Long = 1) = ByteArray(n).also { Random(seed).nextBytes(it) }

    @Test fun everyPieceCanBeChecked() {
        val data = bytes(Pieces.SIZE * 2 + 77)
        val out = ByteArrayOutputStream()
        val s = Pieces.copy(data.inputStream(), out)
        assertArrayEquals(data, out.toByteArray())
        assertEquals(data.size.toLong(), s.size)
        assertEquals(3, Pieces.count(s.size))
        assertEquals(3 * Pieces.HASH, s.map.size)
        assertEquals(s.root, Pieces.root(s.size, s.map))
        val last = data.copyOfRange(Pieces.SIZE * 2, data.size)
        assertTrue(Pieces.fits(s.map, 2, last))
        assertFalse(Pieces.fits(s.map, 1, last))
        assertFalse(Pieces.fits(s.map, 3, last))
        assertFalse(Pieces.fits(s.map, 2, last.also { it[5] = (it[5] + 1).toByte() }))
    }

    @Test fun anyChangeMakesAnotherRoot() {
        val data = bytes(Pieces.SIZE)
        val a = Pieces.of(data)
        assertEquals(1, Pieces.count(a.size))
        assertNotEquals(a.root, Pieces.of(data.copyOf(data.size - 1)).root)
        assertNotEquals(a.root, Pieces.root(a.size + 1, a.map))
    }

    @Test fun talk() {
        assertEquals(70_000, Handover.start(Handover.from(70_000)))
        assertNull(Handover.start(byteArrayOf(0, 1)))
        val p = Handover.piece(bytes(100), 10, 5)
        assertTrue(Handover.isPiece(p)); assertFalse(Handover.isMap(p)); assertEquals(6, p.size)
        assertTrue(Handover.isMap(Handover.map(bytes(32))))
    }
}
