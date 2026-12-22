package com.fetch.core.data

import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.data.engine.effect
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.MessageEntity
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.Rsvp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

data class PlannedEvent(val messageId: String, val conversationId: String, val event: Fx.Event, val going: Int, val threadRoot: String? = null)

/** Plans made in chats. They are messages; the answers are reactions, so older versions take part too. */
@Singleton
class EventRepository @Inject constructor(db: FetchDatabase, private val identity: IdentityRepository, private val engine: MessagingEngine) {
    private val messages = db.messages()
    private val reactions = db.reactions()
    private val servers = db.servers()

    suspend fun plan(conversationId: String, e: Fx.Event, threadRoot: String?) {
        val id = engine.sendText(conversationId, "", threadRoot = threadRoot, fx = e)
        // Whoever plans it comes.
        runCatching { answer(id, Rsvp.YES) }
    }

    suspend fun answer(messageId: String, emoji: String) = engine.answer(messageId, emoji, Rsvp.all)

    /** What is coming up on a server, and what began in the last two hours. */
    fun onServer(serverId: String): Flow<List<PlannedEvent>> = messages.observeEvents("srv:$serverId:%", System.currentTimeMillis() - 2 * 3_600_000).map { list ->
        list.mapNotNull { m -> planned(m, reactions.of(m.id).count { it.emoji == Rsvp.YES }) }
    }

    private fun planned(m: MessageEntity, going: Int) = (m.effect as? Fx.Event)?.let { PlannedEvent(m.id, m.conversationId, it, going, m.threadRootId) }

    /** Every event ahead that we said yes or maybe to. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun ours(): Flow<List<PlannedEvent>> =
        combine(identity.identity.map { it?.id }.distinctUntilChanged(), servers.observeAll().map { l -> l.mapNotNull { it.myId } }.distinctUntilChanged()) { me, there -> there + listOfNotNull(me) }
            .flatMapLatest { ids -> messages.observeAnswered(System.currentTimeMillis() - AHEAD, ids, listOf(Rsvp.YES, Rsvp.MAYBE)) }
            .map { l -> l.mapNotNull { planned(it, 0) } }

    /** Moments to speak up, soonest first: a while before each event and when it starts. */
    val reminders: Flow<List<Pair<Long, PlannedEvent>>> = ours().map { l -> l.flatMap { e -> listOf(e.event.at - AHEAD to e, e.event.at to e) }.sortedBy { it.first } }

    companion object {
        const val AHEAD = 15 * 60_000L
    }
}
