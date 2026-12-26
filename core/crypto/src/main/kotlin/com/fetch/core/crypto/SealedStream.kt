package com.fetch.core.crypto

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/*
 * Something large, sealed piece by piece, so that it never has to be in memory as a whole. Each piece is
 * last(1) ‖ size(4) ‖ XChaCha20-Poly1305 box, and the box answers for the label, its number and whether it is the
 * last one: nothing can be left out, swapped or cut off at the end without notice.
 */
private fun bound(label: ByteArray, number: Long, last: Boolean): ByteArray =
    ByteBuffer.allocate(label.size + 9).put(label).putLong(number).put(if (last) 1 else 0).array()

private const val EXTRA = XChaCha20Poly1305.NONCE_SIZE + XChaCha20Poly1305.TAG_SIZE

/** [label] says what it is, and belongs to this one alone. Only [finish] makes it whole: what broke off stays unreadable. */
class SealedOutput(out: OutputStream, private val key: ByteArray, private val label: ByteArray) : OutputStream() {
    private val to = DataOutputStream(out)
    private val piece = ByteArray(PIECE)
    private var held = 0
    private var number = 0L

    override fun write(b: Int) { if (held == PIECE) put(false); piece[held++] = b.toByte() }

    override fun write(b: ByteArray, off: Int, len: Int) {
        var at = off; val end = off + len
        while (at < end) {
            if (held == PIECE) put(false)
            val n = minOf(PIECE - held, end - at)
            b.copyInto(piece, held, at, at + n); held += n; at += n
        }
    }

    fun finish() { put(true); to.flush() }

    private fun put(last: Boolean) {
        val box = XChaCha20Poly1305.seal(key, piece.copyOf(held), bound(label, number++, last))
        to.writeBoolean(last); to.writeInt(box.size); to.write(box)
        held = 0
    }

    companion object { const val PIECE = 256 * 1024 }
}

/** Reads what [SealedOutput] wrote. Throws a [DecryptionException] for a wrong key and for anything that was changed. */
class SealedInput(from: InputStream, private val key: ByteArray, private val label: ByteArray) : InputStream() {
    private val from = DataInputStream(from)
    private var piece = ByteArray(0)
    private var at = 0
    private var number = 0L
    private var last = false

    private fun more(): Boolean {
        while (at == piece.size) {
            if (last) return false
            try {
                last = from.readBoolean()
                val size = from.readInt()
                if (size !in EXTRA..SealedOutput.PIECE + EXTRA) throw DecryptionException("Broken piece")
                piece = XChaCha20Poly1305.open(key, ByteArray(size).also(from::readFully), bound(label, number++, last)); at = 0
            } catch (_: EOFException) { throw DecryptionException("It breaks off") }
        }
        return true
    }

    override fun read(): Int = if (more()) piece[at++].toInt() and 255 else -1

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!more()) return -1
        val n = minOf(len, piece.size - at)
        piece.copyInto(b, off, at, at + n); at += n
        return n
    }
}
