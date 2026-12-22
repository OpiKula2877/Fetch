package com.fetch.core.nostr

import com.fetch.core.crypto.Schnorr
import com.fetch.core.crypto.b64
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Stores encrypted blobs on public Blossom servers. Not every server takes data it can't recognise,
 * and any of them can be down, so an upload walks through a list until one accepts it.
 */
class Blossom(private val http: OkHttpClient) {
    /** The server that took the last blob. Asked first next time, after the user's own choice. */
    @Volatile private var lastGood: String? = null
    private val refused = ConcurrentHashMap<String, Long>()

    /** Returns the address of the stored blob. Call off the main thread. */
    fun upload(cipher: ByteArray, preferred: String, others: List<String> = SERVERS): String {
        val hash = sha256(cipher).toHex()
        val now = System.currentTimeMillis()
        val all = (listOf(preferred) + listOfNotNull(lastGood) + others).map { it.trimEnd('/') }.filter { it.isNotBlank() }.distinct()
        // Servers that refused a moment ago go last instead of slowing down every photo.
        val order = all.sortedBy { if (now - (refused[it] ?: 0) < REFUSED_FOR) 1 else 0 }
        var last: String? = null
        for (server in order) {
            val answer = runCatching { put(server, cipher, hash) }
            answer.onSuccess { lastGood = server; refused -= server; return it }
            val e = answer.exceptionOrNull()!!
            if (e !is IOException && e !is IllegalArgumentException) throw e
            refused[server] = now
            last = e.message
        }
        throw IOException(last ?: "No media server")
    }

    private fun put(server: String, cipher: ByteArray, hash: String): String {
        // BUD-02 auth: a kind 24242 event signed by a throwaway key, so uploads can't be linked to each other.
        val now = System.currentTimeMillis() / 1000
        val auth = NostrEvent.sign(
            Schnorr.generatePrivateKey(), now, 24242,
            listOf(listOf("t", "upload"), listOf("x", hash), listOf("expiration", (now + 600).toString())),
            "Upload blob",
        )
        val token = NostrJson.encodeToString(NostrEvent.serializer(), auth).toByteArray().b64()
        val req = Request.Builder().url("$server/upload").header("Authorization", "Nostr $token")
            .put(cipher.toRequestBody("application/octet-stream".toMediaType())).build()
        return http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("${r.request.url.host} answered ${r.code}")
            runCatching { NostrJson.parseToJsonElement(r.body?.string().orEmpty()).jsonObject["url"]?.jsonPrimitive?.content }.getOrNull()
                ?.takeIf { it.startsWith("http") } ?: "$server/$hash"
        }
    }

    companion object {
        /** Public servers that store encrypted data. Many others only take files they can look into. */
        val SERVERS = listOf("https://nostr.download", "https://blossom.data.haus", "https://blossom.sector01.com")
        private const val REFUSED_FOR = 30 * 60_000L
    }
}
