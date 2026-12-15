package com.fetch.messenger

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class SavedContact(
    val code: String,
    val username: String,
    val bio: String,
    val nostrPublicKey: String
)

data class ContactRequest(
    val requestId: String,
    val code: String,
    val username: String,
    val bio: String,
    val nostrPublicKey: String
)

data class OutgoingContactRequest(
    val requestId: String,
    val code: String,
    val username: String,
    val bio: String,
    val nostrPublicKey: String
)

class ContactStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun contacts(): List<SavedContact> = readArray(KEY_CONTACTS).mapNotNull { item ->
        runCatching {
            SavedContact(
                code = item.getString("code"),
                username = item.getString("username"),
                bio = item.optString("bio"),
                nostrPublicKey = item.getString("pubkey")
            )
        }.getOrNull()
    }

    fun incomingRequests(): List<ContactRequest> = readArray(KEY_INCOMING).mapNotNull { item ->
        runCatching {
            ContactRequest(
                requestId = item.getString("requestId"),
                code = item.getString("code"),
                username = item.getString("username"),
                bio = item.optString("bio"),
                nostrPublicKey = item.getString("pubkey")
            )
        }.getOrNull()
    }

    fun outgoingRequests(): List<OutgoingContactRequest> = readArray(KEY_OUTGOING).mapNotNull { item ->
        runCatching {
            OutgoingContactRequest(
                requestId = item.getString("requestId"),
                code = item.getString("code"),
                username = item.getString("username"),
                bio = item.optString("bio"),
                nostrPublicKey = item.getString("pubkey")
            )
        }.getOrNull()
    }

    fun addIncoming(request: ContactRequest) {
        val requests = incomingRequests().filterNot { it.requestId == request.requestId } + request
        writeArray(KEY_INCOMING, JSONArray().apply { requests.forEach { put(it.toJson()) } })
    }

    fun removeIncoming(requestId: String) {
        val requests = incomingRequests().filterNot { it.requestId == requestId }
        writeArray(KEY_INCOMING, JSONArray().apply { requests.forEach { put(it.toJson()) } })
    }

    fun saveContact(contact: SavedContact) {
        val updated = contacts().filterNot { it.code == contact.code } + contact
        writeArray(KEY_CONTACTS, JSONArray().apply { updated.forEach { put(it.toJson()) } })
    }

    fun addOutgoing(request: OutgoingContactRequest) {
        val updated = outgoingRequests().filterNot { it.requestId == request.requestId } + request
        writeArray(KEY_OUTGOING, JSONArray().apply { updated.forEach { put(it.toJson()) } })
    }

    fun removeOutgoing(requestId: String) {
        val updated = outgoingRequests().filterNot { it.requestId == requestId }
        writeArray(KEY_OUTGOING, JSONArray().apply { updated.forEach { put(it.toJson()) } })
    }

    fun finishOutgoing(
        requestId: String,
        accepted: Boolean,
        responderPublicKey: String,
        responderUsername: String,
        responderBio: String
    ) {
        val request = outgoingRequests().firstOrNull { it.requestId == requestId } ?: return
        if (accepted) {
            saveContact(
                SavedContact(
                    code = request.code,
                    username = responderUsername,
                    bio = responderBio,
                    nostrPublicKey = responderPublicKey
                )
            )
        }
        val updated = outgoingRequests().filterNot { it.requestId == requestId }
        writeArray(KEY_OUTGOING, JSONArray().apply { updated.forEach { put(it.toJson()) } })
        preferences.edit().putString(
            KEY_LAST_RESULT,
            if (accepted) "${request.username} accepted your request." else "${request.username} declined your request."
        ).apply()
    }

    fun takeLastResult(): String? = preferences.getString(KEY_LAST_RESULT, null).also {
        preferences.edit().remove(KEY_LAST_RESULT).apply()
    }

    fun wasMessageProcessed(eventId: String): Boolean =
        readArray(KEY_PROCESSED_EVENTS).any { it.optString("id") == eventId }

    fun markMessageProcessed(eventId: String) {
        val ids = readArray(KEY_PROCESSED_EVENTS)
            .mapNotNull { it.optString("id").takeIf(String::isNotBlank) }
            .filterNot { it == eventId }
            .takeLast(MAX_PROCESSED_EVENTS - 1) + eventId
        writeArray(KEY_PROCESSED_EVENTS, JSONArray().apply {
            ids.forEach { put(JSONObject().put("id", it)) }
        })
    }

    private fun readArray(key: String): List<JSONObject> = runCatching {
        val array = JSONArray(preferences.getString(key, "[]"))
        (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }.getOrDefault(emptyList())

    private fun writeArray(key: String, array: JSONArray) {
        check(preferences.edit().putString(key, array.toString()).commit()) {
            "Contact data could not be saved."
        }
    }

    private fun SavedContact.toJson() = JSONObject()
        .put("code", code)
        .put("username", username)
        .put("bio", bio)
        .put("pubkey", nostrPublicKey)

    private fun ContactRequest.toJson() = JSONObject()
        .put("requestId", requestId)
        .put("code", code)
        .put("username", username)
        .put("bio", bio)
        .put("pubkey", nostrPublicKey)

    private fun OutgoingContactRequest.toJson() = JSONObject()
        .put("requestId", requestId)
        .put("code", code)
        .put("username", username)
        .put("bio", bio)
        .put("pubkey", nostrPublicKey)

    private companion object {
        const val PREFERENCES_NAME = "fetch_contacts"
        const val KEY_CONTACTS = "contacts"
        const val KEY_INCOMING = "incoming_requests"
        const val KEY_OUTGOING = "outgoing_requests"
        const val KEY_PROCESSED_EVENTS = "processed_events"
        const val KEY_LAST_RESULT = "last_result"
        const val MAX_PROCESSED_EVENTS = 5_000
    }
}
