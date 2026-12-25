package com.fetch.core.nostr

import com.fetch.core.common.PageHead
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

/**
 * Looks at a web page for a link preview: the head of the page and the picture it names, nothing else.
 * It keeps no cookies, says nothing about the app and never asks a device on the local network.
 */
class PagePeek(private val may: (HttpUrl) -> Boolean = ::fit, dns: Dns = PublicOnly) {
    class Page(val head: PageHead, val picture: ByteArray?)

    private val http = OkHttpClient.Builder()
        .dns(dns)
        // Every hop is checked by hand.
        .followRedirects(false).followSslRedirects(false)
        .callTimeout(8, TimeUnit.SECONDS)
        // No line stays open afterwards.
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .build()

    /** Null when there is nothing to show. Call off the main thread. */
    fun look(url: String): Page? = runCatching {
        ask(url.toHttpUrlOrNull() ?: return null) { at, type, body ->
            when {
                type.startsWith("image/") -> picture(body)?.let { Page(PageHead(null, null, null, null), it) }
                "html" !in type -> null
                else -> {
                    val head = PageHead.read(head(body))
                    val picture = head.image?.let(at::resolve)?.let { p -> runCatching { ask(p) { _, t, b -> if (t.startsWith("image/")) picture(b) else null } }.getOrNull() }
                    Page(head, picture)
                }
            }
        }
    }.getOrNull()

    private fun <T> ask(from: HttpUrl, read: (HttpUrl, String, ResponseBody) -> T?): T? {
        var at = from
        repeat(HOPS) {
            if (!may(at)) return null
            val request = Request.Builder().url(at).header("User-Agent", "Mozilla/5.0 (compatible; LinkPreview/1.0)").header("Accept", "text/html,image/*;q=0.8").build()
            http.newCall(request).execute().use { r ->
                if (!r.isRedirect) return if (r.isSuccessful) r.body?.let { read(at, it.contentType()?.toString().orEmpty().lowercase(), it) } else null
                at = r.header("Location")?.let(at::resolve) ?: return null
            }
        }
        return null
    }

    private fun picture(body: ResponseBody): ByteArray? {
        val got = Buffer()
        while (got.size <= MAX_PICTURE) if (body.source().read(got, 65_536) < 0) return got.readByteArray().takeIf { it.isNotEmpty() }
        return null
    }

    private fun head(body: ResponseBody): String {
        val got = Buffer()
        while (got.size < MAX_HEAD) {
            val from = (got.size - END.size).coerceAtLeast(0)
            if (body.source().read(got, 65_536) < 0 || got.indexOf(END, from) >= 0) break
        }
        val bytes = got.readByteArray()
        val named = body.contentType()?.charset() ?: CHARSET.find(String(bytes, 0, minOf(bytes.size, 2_048), Charsets.ISO_8859_1))?.let { m -> runCatching { Charset.forName(m.groupValues[1]) }.getOrNull() }
        return String(bytes, named ?: Charsets.UTF_8)
    }

    private object PublicOnly : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            Dns.SYSTEM.lookup(hostname).filter(::public).ifEmpty { throw UnknownHostException("$hostname isn't on the internet") }
    }

    companion object {
        const val MAX_PICTURE = 5 * 1024 * 1024
        private const val MAX_HEAD = 1_500_000L
        private const val HOPS = 5
        private val END = "</head".encodeUtf8()
        private val CHARSET = Regex("""<meta[^>]{0,200}charset\s*=\s*["']?([a-z0-9_-]{2,30})""", RegexOption.IGNORE_CASE)

        /** Only encrypted sites with a name. A bare number would go around the check of where a name leads. */
        fun fit(url: HttpUrl): Boolean = url.isHttps && url.host.let { h -> ':' !in h && '.' in h.trimEnd('.') && h.substringAfterLast('.').any(Char::isLetter) }
        fun fit(url: String): Boolean = url.toHttpUrlOrNull()?.let(::fit) == true

        /** Out on the internet, not in somebody's home or inside this device. */
        internal fun public(a: InetAddress): Boolean {
            if (a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
            val b = a.address.map { it.toInt() and 255 }
            if (a is Inet4Address) return !(b[0] == 0 || b[0] >= 240 || b[0] == 100 && b[1] in 64..127 || b[0] == 198 && b[1] in 18..19)
            // An IPv4 address the way networks with IPv6 only write it.
            if (b.take(12) == listOf(0, 0x64, 0xff, 0x9b, 0, 0, 0, 0, 0, 0, 0, 0)) return public(InetAddress.getByAddress(a.address.copyOfRange(12, 16)))
            return b[0] and 0xfe != 0xfc
        }
    }
}
