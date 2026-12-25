package com.fetch.core.data.engine

import com.fetch.core.common.Clock
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.Schnorr
import com.fetch.core.database.MessageDao
import com.fetch.core.database.OutboxDao
import com.fetch.core.database.OutboxEntity
import com.fetch.core.model.DeliveryState
import com.fetch.core.nostr.NostrEvent
import com.fetch.core.nostr.RelayPool
import com.fetch.core.protocol.Envelope
import com.fetch.core.protocol.Frame
import com.fetch.core.protocol.LocalKeys
import kotlinx.serialization.json.Json

/**
 * Turns frames into gift-wrapped Nostr events, publishes them and keeps them in the
 * outbox until the recipient acknowledges delivery, so a recipient who is offline for
 * days still gets them even if relays pruned the first copy.
 */
internal class Transport(
    private val pool: RelayPool,
    private val outbox: OutboxDao,
    private val messages: MessageDao,
    private val clock: Clock,
    /** Called when nobody took a message that has to arrive. */
    private val onUnsent: () -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true }

    data class Target(val id: String, val dh: String, val inbox: String)

    /** Seals [frame] for [to], stores it in the outbox and publishes it. */
    suspend fun send(keys: LocalKeys, to: Target, frame: Frame, messageId: String?, track: Boolean = true): Boolean =
        publish(wrap(keys, to, frame, messageId, track), messageId, track)

    /** Seals and signs without publishing; tracked events are written to the outbox first. */
    suspend fun wrap(keys: LocalKeys, to: Target, frame: Frame, messageId: String?, track: Boolean = true, fleeting: Boolean = false): NostrEvent {
        val now = clock.now()
        val content = Envelope.seal(keys, to.dh, frame, now)
        // A fresh secp256k1 key per event: relays can't link events to a sender.
        val ephemeral = Schnorr.generatePrivateKey()
        // Jitter created_at into the past so timing says less about who talks to whom.
        // Fleeting events aren't stored anywhere, and relays refuse them unless they are fresh.
        val createdAt = now / 1000 - if (fleeting) 0 else Rand.int(JITTER_SECONDS)
        val event = NostrEvent.sign(ephemeral, createdAt, if (fleeting) KIND_FLEETING else NostrEvent.KIND_WRAP, listOf(listOf("p", to.inbox)), content)
        if (track) {
            outbox.insert(
                OutboxEntity(
                    eventId = event.id,
                    messageId = messageId,
                    recipientId = to.id,
                    eventJson = json.encodeToString(NostrEvent.serializer(), event),
                    createdAt = now,
                    nextAttemptAt = now,
                ),
            )
        }
        return event
    }

    suspend fun publish(event: NostrEvent, messageId: String?, tracked: Boolean, wide: Boolean = true): Boolean {
        val result = pool.publish(event, wide = wide)
        trace { "publish ${event.id.take(8)} kind=${event.kind} accepted=${result.accepted.size} ok=${result.ok} ${result.rejected}" }
        val now = clock.now()
        if (tracked) {
            val next = if (result.ok) now + REPUBLISH_INTERVAL else now + RETRY_INTERVAL
            outbox.attempted(event.id, next, result.accepted.size)
            if (!result.ok) onUnsent()
        }
        if (result.ok && messageId != null) {
            messages.advanceState(listOf(messageId), DeliveryState.SENT.name, listOf(DeliveryState.SENDING.name, DeliveryState.FAILED.name))
        }
        return result.ok
    }

    /** Re-publishes outbox entries that are due: never accepted, or unacknowledged for a day. */
    suspend fun flushDue() {
        if (pool.connectedCount == 0) return
        val now = clock.now()
        val cutoff = now - MAX_AGE
        outbox.due(now, cutoff).forEach { item ->
            val ev = runCatching { json.decodeFromString(NostrEvent.serializer(), item.eventJson) }.getOrNull() ?: return@forEach
            publish(ev, item.messageId, tracked = true)
        }
        // Past the offline window: surface as "not delivered" with a retry button.
        val expired = outbox.expiredUnacked(cutoff)
        if (expired.isNotEmpty()) {
            messages.advanceState(expired, DeliveryState.FAILED.name, listOf(DeliveryState.SENDING.name, DeliveryState.SENT.name))
        }
        outbox.prune(ackedBefore = now - 86_400_000L, hardCutoff = now - MAX_AGE - 86_400_000L)
    }

    companion object {
        /** Delivered to whoever listens right now and never kept by relays. */
        const val KIND_FLEETING = 21059
        const val JITTER_SECONDS = 600
        const val RETRY_INTERVAL = 30_000L
        const val REPUBLISH_INTERVAL = 24 * 3_600_000L
        const val MAX_AGE = 14 * 86_400_000L
    }
}
