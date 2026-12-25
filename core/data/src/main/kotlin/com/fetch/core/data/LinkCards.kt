package com.fetch.core.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import com.fetch.core.common.Links
import com.fetch.core.nostr.PagePeek
import com.fetch.core.protocol.Fx
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/** Makes the previews of links that go out from here. Whoever receives one never has to ask the site. */
@Singleton
class LinkCards @Inject constructor() {
    /** Looks at a page; blocks. */
    var peek: (String) -> PagePeek.Page? = PagePeek()::look

    private class Asked(val at: Long) { @Volatile var empty = false; lateinit var card: Deferred<Fx.Link?> }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val asked = LinkedHashMap<String, Asked>()

    /** The address in [text] a preview would be about: the first one that isn't hidden. */
    fun about(text: String): String? = Links.open(text).firstOrNull()?.takeIf { it.length <= MAX_URL && it.startsWith("https://") }

    /** Asks each page once, however often the text around its address changes. */
    fun of(url: String): Deferred<Fx.Link?> = synchronized(asked) {
        val now = System.nanoTime() / 1_000_000
        asked.values.removeAll { now - it.at > if (it.empty) RETRY else KEPT }
        if (asked.size >= 20) asked.remove(asked.keys.first())
        asked.getOrPut(url) { Asked(now).also { a -> a.card = scope.async { runCatching { make(url) }.getOrNull().also { a.empty = it == null } } } }.card
    }

    private fun make(url: String): Fx.Link? {
        val page = peek(url) ?: return null
        val picture = page.picture?.let(::small)
        val title = page.head.title ?: page.head.site
        if (title == null && picture == null) return null
        return Fx.Link(url, title.orEmpty().short(140), page.head.about?.takeIf { it != title }.orEmpty().short(200), picture)
    }

    private fun String.short(max: Int) = if (length <= max) this else take(max - 1).trimEnd().let { if (it.last().isHighSurrogate()) it.dropLast(1) else it } + "…"

    companion object {
        private const val KEPT = 5 * 60_000L
        /** Nothing found may only mean that the device was offline. */
        private const val RETRY = 20_000L
        private const val MAX_URL = 2_000
        /** With the words around it a message still fits through every relay. */
        const val MAX_PICTURE = 13_000

        /** A picture small enough to travel inside a message. Icons and pictures that can't be read are left out. */
        internal fun small(bytes: ByteArray): ByteArray? {
            val look = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, look)
            val w = look.outWidth; val h = look.outHeight
            if (w < 48 || h < 48 || w.toLong() * h > 40_000_000) return null
            var step = 1
            while (maxOf(w, h) / (step * 2) >= 480) step *= 2
            val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = step }) ?: return null
            for ((side, quality) in listOf(480 to 62, 480 to 45, 360 to 50, 260 to 45, 160 to 40)) {
                val k = minOf(1f, side.toFloat() / maxOf(b.width, b.height))
                val s = Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
                // A logo without a background would end up on black.
                val flat = Bitmap.createBitmap(s.width, s.height, Bitmap.Config.ARGB_8888)
                flat.eraseColor(Color.WHITE)
                Canvas(flat).drawBitmap(s, 0f, 0f, null)
                val out = ByteArrayOutputStream().also { flat.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
                if (out.size <= MAX_PICTURE) return out
            }
            return null
        }
    }
}
