package com.fetch.messenger

import android.content.Context
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.reqs.IRequestListener
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.relay.sockets.okhttp.BasicOkHttpWebSocket
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip17Dm.NIP17Factory
import com.vitorpamplona.quartz.nip17Dm.messages.ChatMessageEvent
import com.vitorpamplona.quartz.nip59Giftwrap.seals.SealedRumorEvent
import com.vitorpamplona.quartz.nip59Giftwrap.wraps.GiftWrapEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class ContactEnvelope(
    val eventId: String,
    val senderPublicKey: String,
    val payload: JSONObject
)

class NostrRelayService(
    private val context: Context,
    private val identityRepository: IdentityRepository,
    private val contactStore: ContactStore,
    private val messageStore: MessageStore
) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nostrKeyPair = identityRepository.loadOrCreateNostrKeyPair()
    private val signer = NostrSignerInternal(nostrKeyPair)
    private val relayUrls: Set<NormalizedRelayUrl> = DEFAULT_RELAYS
        .map(RelayUrlNormalizer::normalize)
        .toSet()
    private val httpClient = OkHttpClient.Builder().build()
    private val client = NostrClient(
        BasicOkHttpWebSocket.Builder { httpClient },
        appScope
    )
    private val started = AtomicBoolean(false)
    private val inboxSubscriptionId = "fetch-inbox-${UUID.randomUUID()}"
    private val _status = kotlinx.coroutines.flow.MutableStateFlow("Relay is disconnected.")
    val status: kotlinx.coroutines.flow.StateFlow<String> = _status
    val updateVersion = kotlinx.coroutines.flow.MutableStateFlow(0)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        client.connect()
        client.openReqSubscription(
            inboxSubscriptionId,
            relayUrls.associateWith { relay ->
                listOf(
                    Filter(
                        kinds = listOf(GiftWrapEvent.KIND),
                        tags = mapOf("p" to listOf(signer.pubKey)),
                        limit = 500
                    )
                )
            },
            object : IRequestListener {
                override fun onEvent(
                    event: Event,
                    isLive: Boolean,
                    relay: NormalizedRelayUrl,
                    filters: List<Filter>?
                ) {
                    appScope.launch { receiveGiftWrap(event) }
                }

                override fun onCannotConnect(
                    relay: NormalizedRelayUrl,
                    message: String,
                    filters: List<Filter>?
                ) {
                    _status.value = "Relay connection is unavailable. Retrying…"
                }

            }
        )
        appScope.launch {
            runCatching { publishDirectory() }
                .onSuccess { _status.value = "Connected to public relays." }
                .onFailure { _status.value = "Could not publish your public code. Retrying…" }
        }
        appScope.launch {
            while (started.get()) {
                delay(60_000L)
                if (!started.get()) break
                runCatching {
                    client.connect()
                    retryQueuedMessages()
                }
            }
        }
    }

    fun stop() {
        if (!started.compareAndSet(true, false)) return
        client.close(inboxSubscriptionId)
        client.disconnect()
        _status.value = "Relay is disconnected."
    }

    fun publishDirectoryAsync() {
        appScope.launch {
            runCatching { publishDirectory() }
                .onFailure { _status.value = "Could not publish your public code. Retrying…" }
        }
    }

    suspend fun addContact(
        codeInput: String,
        password: String,
        username: String,
        bio: String
    ): String {
        val targetCode = normalizeCode(codeInput)
        require(targetCode != identityRepository.loadOrCreateIdentity().publicCode.replace(" ", "")) {
            "You cannot add your own code."
        }
        val directory = findDirectoryEntry(targetCode)
            ?: throw IllegalArgumentException("Code not found on the relay.")
        val salt = directory.optString("salt")
        require(salt.isNotBlank()) { "This code does not have a contact password set." }

        val targetPublicKey = directory.optString("pubkey")
        require(targetPublicKey.length == 64) { "The relay returned an invalid contact entry." }

        val requestId = UUID.randomUUID().toString()
        val myCode = identityRepository.loadOrCreateIdentity().publicCode.replace(" ", "")
        val proof = identityRepository.makeContactProof(password, salt, requestId, myCode, targetCode)
        val request = JSONObject()
            .put("type", "contact_request")
            .put("requestId", requestId)
            .put("fromCode", myCode)
            .put("toCode", targetCode)
            .put("username", username)
            .put("bio", bio)
            .put("salt", salt)
            .put("proof", proof)

        val outgoing = OutgoingContactRequest(
            requestId = requestId,
            code = "$targetCode ".chunked(4).joinToString(" ").trim(),
            username = "New contact",
            bio = "",
            nostrPublicKey = targetPublicKey
        )
        contactStore.addOutgoing(outgoing)
        try {
            sendPrivateMessage(targetPublicKey, request.toString())
        } catch (error: Throwable) {
            contactStore.removeOutgoing(requestId)
            throw error
        }
        updateVersion.value += 1
        return "Request sent. Waiting for ${outgoing.username}."
    }

    suspend fun respondToRequest(request: ContactRequest, accepted: Boolean) {
        val currentCode = identityRepository.loadOrCreateIdentity().publicCode.replace(" ", "")
        val response = JSONObject()
            .put("type", "contact_response")
            .put("requestId", request.requestId)
            .put("status", if (accepted) "accepted" else "declined")
            .put("fromCode", currentCode)
            .put("username", identityRepository.loadOrCreateIdentity().username)
            .put("bio", identityRepository.loadOrCreateIdentity().bio)

        if (accepted) {
            contactStore.saveContact(
                SavedContact(request.code, request.username, request.bio, request.nostrPublicKey)
            )
        }
        contactStore.removeIncoming(request.requestId)
        sendPrivateMessage(request.nostrPublicKey, response.toString())
        updateVersion.value += 1
    }

    suspend fun sendChatMessage(contact: SavedContact, text: String) {
        val body = text.trim()
        require(body.isNotEmpty()) { "Enter a message first." }
        require(body.length <= MAX_MESSAGE_LENGTH) { "Messages can be up to $MAX_MESSAGE_LENGTH characters." }
        val currentCode = identityRepository.loadOrCreateIdentity().publicCode.replace(" ", "")
        val contactCode = normalizeCode(contact.code)
        val messageId = UUID.randomUUID().toString()
        val timestamp = System.currentTimeMillis()
        val payload = JSONObject()
            .put("type", "chat_message")
            .put("messageId", messageId)
            .put("fromCode", currentCode)
            .put("toCode", contactCode)
            .put("text", body)
            .put("sentAt", timestamp)
        messageStore.save(
            ChatMessage(messageId, contactCode, body, timestamp, outgoing = true, status = "Queued")
        )
        updateVersion.value += 1
        try {
            sendPrivateMessage(contact.nostrPublicKey, payload.toString())
            messageStore.save(
                ChatMessage(messageId, contactCode, body, timestamp, outgoing = true, status = "Sent")
            )
        } catch (error: Throwable) {
            messageStore.save(
                ChatMessage(messageId, contactCode, body, timestamp, outgoing = true, status = "Queued")
            )
            _status.value = "Message is queued and will retry when internet is available."
        }
        updateVersion.value += 1
    }

    suspend fun syncOnce() {
        client.connect()
        retryQueuedMessages()
        val events = query(
            Filter(
                kinds = listOf(GiftWrapEvent.KIND),
                tags = mapOf("p" to listOf(signer.pubKey)),
                limit = 500
            )
        )
        events.forEach { receiveGiftWrap(it) }
    }

    suspend fun markConversationRead(contact: SavedContact) {
        val contactCode = normalizeCode(contact.code)
        val currentCode = identityRepository.loadOrCreateIdentity().publicCode.replace(" ", "")
        messageStore.markIncomingRead(contactCode).forEach { message ->
            sendReceipt(contact, currentCode, contactCode, message.id, "read")
        }
        updateVersion.value += 1
    }

    fun close() {
        stop()
        appScope.cancel()
        httpClient.dispatcher.cancelAll()
        httpClient.connectionPool.evictAll()
    }

    private suspend fun publishDirectory() {
        val identity = identityRepository.loadOrCreateIdentity()
        val code = identity.publicCode.replace(" ", "")
        val salt = identityRepository.contactPasswordSalt().orEmpty()
        val content = JSONObject()
            .put("version", 1)
            .put("salt", salt)
            .put("identityPublicKey", identityRepository.identityPublicKeyBase64())
            .put("nostrPublicKey", signer.pubKey)
            .put("bindingSignature", identityRepository.signDirectoryBinding(code, signer.pubKey, salt))
            .toString()
        val template = EventTemplate<Event>(
            System.currentTimeMillis() / 1000,
            DIRECTORY_KIND,
            arrayOf(arrayOf("d", code)),
            content
        )
        val event = signer.sign(template)
        client.send(event, relayUrls)
    }

    private suspend fun findDirectoryEntry(code: String): JSONObject? {
        val events = query(
            Filter(
                kinds = listOf(DIRECTORY_KIND),
                tags = mapOf("d" to listOf(code)),
                limit = 5
            )
        )
        return events
            .filter { event -> event.tags.any { tag -> tag.size >= 2 && tag[0] == "d" && tag[1] == code } }
            .sortedByDescending { it.createdAt }
            .firstNotNullOfOrNull { event ->
                val content = runCatching { JSONObject(event.content) }.getOrNull() ?: return@firstNotNullOfOrNull null
                val salt = content.optString("salt")
                val identityPublicKey = content.optString("identityPublicKey")
                val bindingSignature = content.optString("bindingSignature")
                if (content.optInt("version") != 1 || content.optString("nostrPublicKey") != event.pubKey ||
                    salt.isBlank() || !identityRepository.verifyDirectoryBinding(
                        identityPublicKey, code, event.pubKey, salt, bindingSignature
                    )
                ) return@firstNotNullOfOrNull null
                content.put("pubkey", event.pubKey)
            }
    }

    private suspend fun sendPrivateMessage(recipientPublicKey: String, message: String) {
        val template = EventTemplate<ChatMessageEvent>(
            System.currentTimeMillis() / 1000,
            ChatMessageEvent.KIND,
            arrayOf(arrayOf("p", recipientPublicKey)),
            message
        )
        val result = NIP17Factory().createMessageNIP17(template, signer) as NIP17Factory.Result
        result.wraps.forEach { giftWrap -> client.send(giftWrap, relayUrls) }
    }

    private suspend fun sendReceipt(contact: SavedContact, senderCode: String, recipientCode: String, messageId: String, status: String) {
        val receipt = JSONObject()
            .put("type", "message_receipt")
            .put("messageId", messageId)
            .put("fromCode", senderCode)
            .put("toCode", recipientCode)
            .put("status", status)
        sendPrivateMessage(contact.nostrPublicKey, receipt.toString())
    }

    private suspend fun retryQueuedMessages() {
        val contacts = contactStore.contacts().associateBy { normalizeCode(it.code) }
        messageStore.queuedMessages().forEach { message ->
            val contact = contacts[message.contactCode] ?: return@forEach
            val currentCode = identityRepository.loadOrCreateIdentity().publicCode.replace(" ", "")
            val payload = JSONObject()
                .put("type", "chat_message")
                .put("messageId", message.id)
                .put("fromCode", currentCode)
                .put("toCode", message.contactCode)
                .put("text", message.text)
                .put("sentAt", message.sentAt)
            runCatching { sendPrivateMessage(contact.nostrPublicKey, payload.toString()) }
                .onSuccess { messageStore.updateOutgoingStatus(message.id, "Sent") }
        }
        updateVersion.value += 1
    }

    private suspend fun receiveGiftWrap(event: Event) {
        if (event.kind != GiftWrapEvent.KIND || contactStore.wasMessageProcessed(event.id)) return
        runCatching {
            val giftWrap = if (event is GiftWrapEvent) event else {
                GiftWrapEvent(event.id, event.pubKey, event.createdAt, event.tags, event.content, event.sig)
            }
            val sealed = giftWrap.unwrapOrNull(signer) as? SealedRumorEvent ?: return
            val message = sealed.unsealOrNull(signer) ?: return
            if (message.pubKey != sealed.pubKey) return
            val payload = JSONObject(message.content)
            when (payload.optString("type")) {
                "contact_request" -> processContactRequest(event.id, message.pubKey, payload)
                "contact_response" -> processContactResponse(event.id, message.pubKey, payload)
                "chat_message" -> processChatMessage(message.pubKey, payload)
                "message_receipt" -> processMessageReceipt(message.pubKey, payload)
            }
            contactStore.markMessageProcessed(event.id)
            updateVersion.value += 1
        }.onFailure {
            _status.value = "A relay message could not be processed."
        }
    }

    private suspend fun processChatMessage(senderPublicKey: String, payload: JSONObject) {
        val messageId = payload.optString("messageId")
        val senderCode = normalizeCode(payload.optString("fromCode"))
        val recipientCode = normalizeCode(payload.optString("toCode"))
        val ownCode = identityRepository.loadOrCreateIdentity().publicCode.replace(" ", "")
        if (messageId.isBlank() || recipientCode != ownCode) return
        val contact = contactStore.contacts().firstOrNull {
            normalizeCode(it.code) == senderCode && it.nostrPublicKey == senderPublicKey
        } ?: return
        val body = payload.optString("text")
        if (body.isBlank() || body.length > MAX_MESSAGE_LENGTH) return
        messageStore.save(
            ChatMessage(
                id = messageId,
                contactCode = normalizeCode(contact.code),
                text = body,
                sentAt = payload.optLong("sentAt", System.currentTimeMillis()),
                outgoing = false,
                status = "Received"
            )
        )
        sendReceipt(contact, ownCode, senderCode, messageId, "delivered")
        NotificationHelper.showIncomingMessage(context, contact.username, body, contact.code)
    }

    private fun processMessageReceipt(senderPublicKey: String, payload: JSONObject) {
        val messageId = payload.optString("messageId")
        val senderCode = normalizeCode(payload.optString("fromCode"))
        val recipientCode = normalizeCode(payload.optString("toCode"))
        val ownCode = identityRepository.loadOrCreateIdentity().publicCode.replace(" ", "")
        if (messageId.isBlank() || recipientCode != ownCode) return
        val contact = contactStore.contacts().firstOrNull {
            normalizeCode(it.code) == senderCode && it.nostrPublicKey == senderPublicKey
        } ?: return
        when (payload.optString("status")) {
            "delivered" -> messageStore.updateOutgoingStatus(messageId, "Delivered")
            "read" -> messageStore.updateOutgoingStatus(messageId, "Read")
        }
    }

    private suspend fun processContactRequest(
        eventId: String,
        senderPublicKey: String,
        payload: JSONObject
    ) {
        val requestId = payload.optString("requestId")
        val senderCode = normalizeCode(payload.optString("fromCode"))
        val recipientCode = normalizeCode(payload.optString("toCode"))
        val ownCode = identityRepository.loadOrCreateIdentity().publicCode.replace(" ", "")
        if (requestId.isBlank() || recipientCode != ownCode) return

        val senderDirectory = findDirectoryEntry(senderCode) ?: return
        if (senderDirectory.optString("pubkey") != senderPublicKey) return

        val verified = identityRepository.verifyContactProof(
            salt = payload.optString("salt"),
            proof = payload.optString("proof"),
            requestId = requestId,
            senderCode = senderCode,
            recipientCode = recipientCode
        )
        if (!verified) {
            val response = JSONObject()
                .put("type", "contact_response")
                .put("requestId", requestId)
                .put("status", "declined")
                .put("fromCode", ownCode)
            sendPrivateMessage(senderPublicKey, response.toString())
            return
        }

        contactStore.addIncoming(
            ContactRequest(
                requestId = requestId,
                code = senderCode.chunked(4).joinToString(" "),
                username = payload.optString("username", "Fetch user").take(40),
                bio = payload.optString("bio").take(280),
                nostrPublicKey = senderPublicKey
            )
        )
        NotificationHelper.showIncomingMessage(context, "Contact request", "A new contact request is waiting.", senderCode)
    }

    private fun processContactResponse(eventId: String, senderPublicKey: String, payload: JSONObject) {
        val requestId = payload.optString("requestId")
        if (requestId.isBlank()) return
        contactStore.finishOutgoing(
            requestId = requestId,
            accepted = payload.optString("status") == "accepted",
            responderPublicKey = senderPublicKey,
            responderUsername = payload.optString("username", "Fetch user").take(40),
            responderBio = payload.optString("bio").take(280)
        )
    }

    private suspend fun query(filter: Filter): List<Event> = withTimeout(QUERY_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            val subscriptionId = "fetch-query-${UUID.randomUUID()}"
            val results = mutableListOf<Event>()
            val completedRelays = mutableSetOf<String>()
            val lock = Any()

            fun completeRelay(relay: NormalizedRelayUrl) {
                val complete = synchronized(lock) {
                    completedRelays.add(relay.url) && completedRelays.size == relayUrls.size
                }
                if (complete && continuation.isActive) {
                    client.close(subscriptionId)
                    continuation.resume(synchronized(lock) { results.toList() })
                }
            }

            continuation.invokeOnCancellation { client.close(subscriptionId) }
            client.openReqSubscription(
                subscriptionId,
                relayUrls.associateWith { listOf(filter) },
                object : IRequestListener {
                    override fun onEvent(
                        event: Event,
                        isLive: Boolean,
                        relay: NormalizedRelayUrl,
                        filters: List<Filter>?
                    ) {
                        synchronized(lock) {
                            if (results.none { it.id == event.id }) results.add(event)
                        }
                    }

                    override fun onEose(relay: NormalizedRelayUrl, filters: List<Filter>?) = completeRelay(relay)

                    override fun onCannotConnect(
                        relay: NormalizedRelayUrl,
                        message: String,
                        filters: List<Filter>?
                    ) = completeRelay(relay)
                }
            )
        }
    }

    private fun normalizeCode(input: String): String {
        val code = input.uppercase().filterNot(Char::isWhitespace)
        require(code.matches(Regex("[A-Z2-7]{24}"))) { "Enter the full 6-group public code." }
        return code
    }

    companion object {
        const val DIRECTORY_KIND = 30078
        const val MAX_MESSAGE_LENGTH = 4_000
        const val QUERY_TIMEOUT_MS = 15_000L
        val DEFAULT_RELAYS = listOf(
            "wss://relay.damus.io",
            "wss://nos.lol",
            "wss://relay.nostr.band"
        )
    }
}
