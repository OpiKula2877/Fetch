package com.fetch.core.call

import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.engine.ServerEngine
import com.fetch.core.database.ContactEntity
import com.fetch.core.database.FetchDatabase
import com.fetch.core.model.ContactState
import com.fetch.core.protocol.IdentityW
import com.fetch.core.protocol.Perm
import com.fetch.core.protocol.RoomKind
import com.fetch.core.protocol.ServerRules
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** Who belongs to which chat, and how to reach them. */
@Singleton
class PhoneBook @Inject constructor(
    private val db: FetchDatabase,
    private val servers: ServerEngine,
    private val identity: IdentityRepository,
) : CallDirectory {
    override val me get() = identity.identity.value?.id.orEmpty()

    private fun ContactEntity.party() = Party(IdentityW(id, dhKey, inboxKey), displayName, avatar)

    override suspend fun place(conversationId: String): CallDirectory.Place? {
        if (conversationId.startsWith("srv:")) {
            val (s, room) = servers.room(conversationId) ?: return null
            val me = servers.keysIn(conversationId).identity.sign
            if (room.kind != RoomKind.VOICE || !ServerRules.canView(s, me, room.id)) return null
            return CallDirectory.Place(room.name, null, ServerRules.canIn(s, me, room, Perm.SPEAK), me)
        }
        if (conversationId.startsWith("dm:")) {
            val c = contact(conversationId.removePrefix("dm:")) ?: return null
            return CallDirectory.Place(c.name, c.avatar)
        }
        val c = db.conversations().get(conversationId)?.takeIf { !it.left && it.groupJson != null } ?: return null
        return CallDirectory.Place(c.title, c.avatar)
    }

    private suspend fun contact(id: String): Party? = db.contacts().get(id)?.takeIf { it.state == ContactState.ACCEPTED.name }?.party()

    override suspend fun people(conversationId: String): List<Party> {
        if (conversationId.startsWith("srv:")) {
            val (s, room) = servers.room(conversationId) ?: return emptyList()
            val me = servers.keysIn(conversationId).identity.sign
            val pictures = db.servers().observeAssets(s.identity.sign).first().associate { it.assetKey to it.data }
            return s.members.filter { it.id != me && ServerRules.canView(s, it.id, room.id) && !blocked(it.id) }
                .map { Party(it.identity, it.name, pictures["avatar:${it.id}"], ServerRules.canIn(s, it.id, room, Perm.SPEAK), me, conversationId) }
        }
        if (conversationId.startsWith("dm:")) return listOfNotNull(contact(conversationId.removePrefix("dm:")))
        if (place(conversationId) == null) return emptyList()
        return db.groups().members(conversationId).filter { it.memberId != me }
            .mapNotNull { m -> db.contacts().get(m.memberId)?.takeIf { it.state != ContactState.BLOCKED.name }?.party() }
    }

    override suspend fun person(conversationId: String, id: String): Party? =
        if (conversationId.startsWith("dm:")) contact(id)?.takeIf { conversationId == "dm:$id" } else people(conversationId).firstOrNull { it.id == id }

    private suspend fun blocked(id: String) = db.contacts().get(id)?.state == ContactState.BLOCKED.name
}
