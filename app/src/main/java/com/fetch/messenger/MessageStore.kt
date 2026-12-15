package com.fetch.messenger

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

data class ChatMessage(
    val id: String,
    val contactCode: String,
    val text: String,
    val sentAt: Long,
    val outgoing: Boolean,
    val status: String
)

class MessageStore(
    context: Context,
    private val identityRepository: IdentityRepository
) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun messages(contactCode: String): List<ChatMessage> = readMessages()
        .filter { it.contactCode == contactCode }
        .sortedBy { it.sentAt }

    @Synchronized
    fun queuedMessages(): List<ChatMessage> = readMessages()
        .filter { it.outgoing && (it.status == STATUS_QUEUED || it.status == "Not sent") }
        .sortedBy { it.sentAt }

    @Synchronized
    fun markIncomingRead(contactCode: String): List<ChatMessage> {
        val all = readMessages()
        val unread = all.filter { it.contactCode == contactCode && !it.outgoing && it.status == STATUS_RECEIVED }
        if (unread.isNotEmpty()) {
            val ids = unread.mapTo(mutableSetOf()) { it.id }
            replaceAll(all.map { if (it.id in ids) it.copy(status = STATUS_READ) else it })
        }
        return unread
    }

    @Synchronized
    fun updateOutgoingStatus(messageId: String, status: String) {
        val all = readMessages()
        val current = all.firstOrNull { it.id == messageId && it.outgoing } ?: return
        val rank = mapOf("Queued" to 0, "Sent" to 1, "Delivered" to 2, "Read" to 3)
        if ((rank[status] ?: 0) > (rank[current.status] ?: 0)) {
            replaceAll(all.map { if (it.id == messageId) it.copy(status = status) else it })
        }
    }

    @Synchronized
    fun save(message: ChatMessage) {
        val existing = readMessages()
        val previous = existing.firstOrNull { it.id == message.id }
        val retainedStatus = when {
            previous?.status == STATUS_READ && !message.outgoing -> STATUS_READ
            previous?.outgoing == true && message.outgoing -> listOf("Queued", "Sent", "Delivered", "Read")
                .maxByOrNull { rank(it) }
                ?.takeIf { rank(it) > rank(message.status) }
            else -> null
        }
        val updated = existing.filterNot { it.id == message.id } +
            if (retainedStatus == null) message else message.copy(status = retainedStatus)
        replaceAll(updated)
    }

    private fun rank(status: String) = when (status) {
        "Sent" -> 1
        "Delivered" -> 2
        "Read" -> 3
        else -> 0
    }

    @Synchronized
    private fun replaceAll(messages: List<ChatMessage>) {
        val array = JSONArray().apply { messages.forEach { put(it.toJson()) } }
        val encrypted = identityRepository.encryptLocalData(array.toString().toByteArray(Charsets.UTF_8))
        check(
            preferences.edit()
                .putString(KEY_MESSAGES, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .commit()
        ) { "Message could not be saved." }
    }

    private fun readMessages(): List<ChatMessage> = runCatching {
        val encoded = preferences.getString(KEY_MESSAGES, null) ?: return emptyList()
        val decrypted = identityRepository.decryptLocalData(Base64.decode(encoded, Base64.NO_WRAP))
        val array = JSONArray(String(decrypted, Charsets.UTF_8))
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            ChatMessage(
                id = item.getString("id"),
                contactCode = item.getString("contactCode"),
                text = item.getString("text"),
                sentAt = item.getLong("sentAt"),
                outgoing = item.getBoolean("outgoing"),
                status = item.getString("status")
            )
        }
    }.getOrElse { error ->
        throw IllegalStateException("Saved messages could not be decrypted.", error)
    }

    private fun ChatMessage.toJson() = JSONObject()
        .put("id", id)
        .put("contactCode", contactCode)
        .put("text", text)
        .put("sentAt", sentAt)
        .put("outgoing", outgoing)
        .put("status", status)

    private companion object {
        const val PREFERENCES_NAME = "fetch_messages"
        const val KEY_MESSAGES = "encrypted_messages"
        const val STATUS_QUEUED = "Queued"
        const val STATUS_RECEIVED = "Received"
        const val STATUS_READ = "Read"
    }
}
