package com.fetch.core.protocol

import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * How a file is cut up for passing on. The message names a file by its [root]: the fingerprint of the list of
 * its pieces' fingerprints. Whoever knows the root can check the list, and with the list every single piece, so a
 * broken or forged piece is noticed at once and it doesn't matter who sends which one.
 */
object Pieces {
    const val SIZE = 256 * 1024
    const val HASH = 32
    /** Above this the list of pieces alone would be a megabyte. */
    const val MAX_FILE = 8L * 1024 * 1024 * 1024

    class Summary(val root: String, val size: Long, val map: ByteArray)

    fun count(size: Long): Int = ((size + SIZE - 1) / SIZE).toInt()

    fun root(size: Long, map: ByteArray): String = sha256(LABEL + ByteBuffer.allocate(8).putLong(size).array() + map).toHex()

    fun of(bytes: ByteArray): Summary = copy(bytes.inputStream(), null)

    /** Reads all of [from], writes it to [to] and works out its fingerprints on the way. */
    fun copy(from: InputStream, to: OutputStream?, onRead: (Long) -> Unit = {}): Summary {
        val map = java.io.ByteArrayOutputStream()
        val buf = ByteArray(SIZE)
        var size = 0L
        while (true) {
            var n = 0
            while (n < SIZE) { val r = from.read(buf, n, SIZE - n); if (r < 0) break; n += r }
            if (n == 0) break
            to?.write(buf, 0, n)
            map.write(sha256(if (n == SIZE) buf else buf.copyOf(n)))
            size += n
            if (size > MAX_FILE) throw ProtocolException("That file is too big")
            onRead(size)
            if (n < SIZE) break
        }
        val m = map.toByteArray()
        return Summary(root(size, m), size, m)
    }

    /** Whether [data] is piece [index] of the file [map] describes. */
    fun fits(map: ByteArray, index: Int, data: ByteArray): Boolean {
        val at = index * HASH
        return index >= 0 && at + HASH <= map.size && sha256(data).contentEquals(map.copyOfRange(at, at + HASH))
    }

    private val LABEL = "fetch-file-1".encodeToByteArray()
}

/** What two phones say over an open file connection, next to the file's own bytes. */
object Handover {
    /** From the one who fetches: send from piece [n] on. */
    fun from(n: Int): ByteArray = byteArrayOf(START) + ByteBuffer.allocate(4).putInt(n).array()
    fun start(data: ByteArray): Int? = data.takeIf { it.size == 5 && it[0] == START }?.let { ByteBuffer.wrap(it, 1, 4).int }

    fun map(part: ByteArray): ByteArray = byteArrayOf(MAP) + part
    fun piece(buf: ByteArray, at: Int, n: Int): ByteArray = ByteArray(n + 1).also { it[0] = DATA; buf.copyInto(it, 1, at, at + n) }

    fun isMap(data: ByteArray) = data.size > 1 && data[0] == MAP
    fun isPiece(data: ByteArray) = data.size > 1 && data[0] == DATA

    /** Bytes in one go; more than this not every WebRTC takes. */
    const val STEP = 32 * 1024

    private const val START: Byte = 0
    private const val MAP: Byte = 1
    private const val DATA: Byte = 2
}
