package com.fetch.core.nostr

import com.fetch.core.crypto.Schnorr
import com.fetch.core.crypto.hexToBytes
import com.fetch.core.crypto.sha256
import com.fetch.core.crypto.toHex
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put

@Serializable
data class NostrEvent(
    val id: String,
    val pubkey: String,
    @SerialName("created_at") val createdAt: Long,
    val kind: Int,
    val tags: List<List<String>>,
    val content: String,
    val sig: String,
) {
    fun tag(name: String): String? = tags.firstOrNull { it.size >= 2 && it[0] == name }?.get(1)

    /** Checks both the id hash and the Schnorr signature. */
    fun isValid(): Boolean = runCatching {
        computeId(pubkey, createdAt, kind, tags, content) == id &&
            Schnorr.verify(pubkey.hexToBytes(), id.hexToBytes(), sig.hexToBytes())
    }.getOrDefault(false)

    companion object {
        /** NIP-59 style gift wrap: the kind Fetch uses for every envelope. */
        const val KIND_WRAP = 1059

        fun computeId(pubkey: String, createdAt: Long, kind: Int, tags: List<List<String>>, content: String): String {
            val arr = buildJsonArray {
                add(0)
                add(pubkey)
                add(createdAt)
                add(kind)
                add(JsonArray(tags.map { t -> JsonArray(t.map(::JsonPrimitive)) }))
                add(content)
            }
            return sha256(Json.encodeToString(JsonArray.serializer(), arr).toByteArray()).toHex()
        }

        fun sign(secret: ByteArray, createdAt: Long, kind: Int, tags: List<List<String>>, content: String): NostrEvent {
            val pub = Schnorr.publicKey(secret).toHex()
            val id = computeId(pub, createdAt, kind, tags, content)
            val sig = Schnorr.sign(secret, id.hexToBytes()).toHex()
            return NostrEvent(id, pub, createdAt, kind, tags, content, sig)
        }
    }
}

data class Filter(
    val kinds: List<Int>? = null,
    val pTags: List<String>? = null,
    val since: Long? = null,
    val until: Long? = null,
    val limit: Int? = null,
    val ids: List<String>? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        ids?.let { put("ids", JsonArray(it.map(::JsonPrimitive))) }
        kinds?.let { put("kinds", JsonArray(it.map(::JsonPrimitive))) }
        pTags?.let { put("#p", JsonArray(it.map(::JsonPrimitive))) }
        since?.let { put("since", it) }
        until?.let { put("until", it) }
        limit?.let { put("limit", it) }
    }
}

internal val NostrJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
