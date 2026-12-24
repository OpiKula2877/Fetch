package com.fetch.core.data

import android.content.Context
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.data.engine.effect
import com.fetch.core.data.engine.ServerCore
import com.fetch.core.database.FetchDatabase
import com.fetch.core.protocol.Act
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.Games
import com.fetch.core.protocol.Veil
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

/** All moves made in a chat. [me] is who we are there, which on some servers isn't who we are elsewhere. */
data class GameTable(val me: String, val steps: List<Games.Step>, val names: Map<String, String>)

@Singleton
class GameRepository @Inject constructor(@ApplicationContext context: Context, db: FetchDatabase, private val identity: IdentityRepository, private val engine: MessagingEngine, private val line: PhoneLine) {
    private val messages = db.messages()
    private val contacts = db.contacts()
    private val servers = db.servers()
    /** What we picked in rock paper scissors, until the other has picked too. */
    private val picks = context.getSharedPreferences("games", Context.MODE_PRIVATE)

    fun table(conversationId: String): Flow<GameTable> = combine(messages.observeMoves(conversationId), contacts.observeAll()) { moves, people ->
        val names = people.associate { it.id to it.shownName } + moves.mapNotNull { m -> m.senderName?.let { m.senderId to it } }
        GameTable(me(conversationId), moves.mapNotNull { m -> (m.effect as? Fx.Move)?.let { Games.Step(m.id, m.senderId, m.createdAt, it) } }, names)
    }

    private suspend fun me(conversationId: String): String =
        ServerCore.parseRoom(conversationId)?.let { servers.get(it.first)?.myId } ?: identity.identity.value?.id.orEmpty()

    suspend fun start(conversationId: String, kind: String, word: String?, threadRoot: String?) =
        engine.sendText(conversationId, "", threadRoot = threadRoot, fx = Fx.Game(kind, word?.let { Veil.on(it, me(conversationId)) }.orEmpty()))

    suspend fun move(conversationId: String, game: String, n: Int, move: String) = engine.sendText(conversationId, "", fx = Fx.Move(game, n, move))

    suspend fun pick(conversationId: String, game: String, n: Int, choice: Char) {
        val (lock, key) = Games.commit(choice)
        // The phone has to know as well: whichever is open shows the pick once both are made.
        line.phone?.let { it.ask(Act.Pick(conversationId, game, n, lock, key)); picks.edit().putString(game, key).apply(); return }
        pick(conversationId, game, n, lock, key)
    }

    suspend fun pick(conversationId: String, game: String, n: Int, lock: String, key: String) {
        picks.edit().putString(game, key).apply()
        move(conversationId, game, n, lock)
    }

    fun picked(game: String): Char? = picks.getString(game, null)?.getOrNull(1)

    /** Shows our pick once both are locked in. */
    suspend fun show(conversationId: String, game: String, n: Int) {
        line.phone?.let { it.ask(Act.ShowPick(conversationId, game, n)); picks.edit().remove(game).apply(); return }
        val key = picks.getString(game, null) ?: return
        picks.edit().remove(game).apply()
        runCatching { move(conversationId, game, n, key) }.onFailure { picks.edit().putString(game, key).apply() }
    }
}
