package com.fetch.core.data

import com.fetch.core.common.SystemClock
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.ScheduledEntity
import com.fetch.core.protocol.Act
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.FxW
import com.fetch.core.protocol.Retired
import com.fetch.core.protocol.WireJson
import com.fetch.core.protocol.wire
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Messages that wait on this phone for their time. The app sets an alarm for the next one. */
@Singleton
class ScheduleRepository @Inject constructor(db: FetchDatabase, private val engine: MessagingEngine, private val line: PhoneLine) {
    private val dao = db.scheduled()
    private val lock = Mutex()

    val next: Flow<Long?> = dao.observeNext()
    fun of(conversationId: String): Flow<List<ScheduledEntity>> = dao.observe(conversationId)

    suspend fun put(conversationId: String, text: String, at: Long, replyTo: String?, threadRoot: String?, fx: Fx? = null) = put(
        ScheduledEntity(
            MessagingEngine.newId(), conversationId, text, fx?.wire()?.let { WireJson.encodeToString(FxW.serializer(), it) }, replyTo, threadRoot, at, SystemClock.now(),
        ),
    )

    suspend fun put(s: ScheduledEntity) {
        dao.put(s)
        line.phone?.tell(Act.Later(s.id, s.conversationId, s.text, s.fxJson, s.replyTo, s.threadRoot, s.at, s.createdAt))
    }

    suspend fun drop(id: String) = dao.drop(id).also { line.phone?.tell(Act.DropLater(id)) }

    /** Sends whatever is due. One that can't be sent, because its chat is gone, is dropped rather than tried forever. */
    suspend fun run(): Unit = if (line.phone != null) Unit else withContext(NonCancellable) {
        lock.withLock {
            dao.due(SystemClock.now()).forEach { s ->
                // Taken off first: a crash in between loses one message instead of sending it twice.
                // That is also why nobody may cancel this between the two steps.
                if (dao.drop(s.id) == 0) return@forEach
                val w = s.fxJson?.let { runCatching { WireJson.decodeFromString(FxW.serializer(), it) }.getOrNull() }
                // Written for a kind that is no more: its words go out as they are.
                val text = Retired.of(w)?.text ?: s.text
                runCatching { engine.sendText(s.conversationId, text, s.replyTo, s.threadRoot, Fx.of(w)) }
            }
        }
    }
}
