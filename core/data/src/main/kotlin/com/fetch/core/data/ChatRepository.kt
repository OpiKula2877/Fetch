package com.fetch.core.data

import com.fetch.core.data.engine.AttachmentCodec
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.database.ContactDao
import com.fetch.core.database.ContactEntity
import com.fetch.core.database.ConversationDao
import com.fetch.core.database.ConversationEntity
import com.fetch.core.database.GroupDao
import com.fetch.core.database.MessageDao
import com.fetch.core.database.MessageEntity
import com.fetch.core.database.ReactionDao
import com.fetch.core.database.ReactionEntity
import com.fetch.core.model.Contact
import com.fetch.core.model.ContactState
import com.fetch.core.model.Conversation
import com.fetch.core.model.ConversationType
import com.fetch.core.model.DeliveryState
import com.fetch.core.model.GroupMember
import com.fetch.core.model.GroupRole
import com.fetch.core.model.Message
import com.fetch.core.model.MessageKind
import com.fetch.core.model.PresenceStatus
import com.fetch.core.model.ProfileLook
import com.fetch.core.model.PublicIdentity
import com.fetch.core.model.Reaction
import com.fetch.core.model.SystemEvent
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.PollVoteEntity
import com.fetch.core.model.Poll
import com.fetch.core.model.PollOption
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.ProfileLookW
import com.fetch.core.protocol.WireJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

data class ConversationDetail(
    val conversation: Conversation,
    val background: String?,
    val draft: String?,
    val isGroup: Boolean,
    val myRole: GroupRole?,
    val left: Boolean,
    val peer: Contact?,
)

@Singleton
class ChatRepository @Inject constructor(
    private val contacts: ContactDao,
    private val conversations: ConversationDao,
    private val messages: MessageDao,
    private val reactions: ReactionDao,
    private val groups: GroupDao,
    private val identity: IdentityRepository,
    private val engine: MessagingEngine,
    db: FetchDatabase,
) {
    private val votes = db.servers()

    fun conversations(): Flow<List<Conversation>> =
        combine(conversations.observeList(), engine.typing) { rows, typing ->
            rows.map { r ->
                Conversation(
                    id = r.id,
                    type = ConversationType.valueOf(r.type),
                    title = r.title,
                    avatar = r.avatar ?: r.peerAvatar,
                    lastMessage = preview(r.lastKind, r.lastBody, r.lastDeleted == true, r.lastSystem),
                    lastMessageAt = r.lastMessageAt,
                    lastMessageMine = r.lastMine == true,
                    unread = r.unread,
                    muted = r.muted,
                    pinned = r.pinned,
                    disappearingSeconds = r.disappearingSeconds,
                    peerId = r.peerId,
                    typing = typing[r.id].orEmpty(),
                    presence = r.peerPresence?.let { runCatching { PresenceStatus.valueOf(it) }.getOrNull() },
                )
            }
        }

    fun conversation(id: String): Flow<ConversationDetail?> =
        combine(conversations.observe(id), contacts.observeAll(), engine.typing) { c, people, typing ->
            c ?: return@combine null
            val peer = people.firstOrNull { it.id == c.peerId }
            ConversationDetail(
                conversation = c.toModel(peer, typing[c.id].orEmpty()),
                background = c.background,
                draft = c.draft,
                isGroup = c.type == ConversationType.GROUP.name,
                myRole = c.myRole?.let { r -> GroupRole.entries.firstOrNull { it.name.equals(r, true) } },
                left = c.left,
                peer = peer?.toModel(),
            )
        }

    fun timeline(conversationId: String, limit: Int = 300): Flow<List<Message>> =
        combine(
            messages.observeTimeline(conversationId, limit),
            reactions.observeForConversation(conversationId),
            messages.observeThreadActivity(conversationId),
            contacts.observeAll(),
            votes.observeVotes(conversationId),
        ) { list, reacts, threads, people, votes ->
            val names = people.associate { it.id to it.displayName }
            val byId = list.associateBy { it.id }
            val counts = threads.associateBy { it.rootId }
            val voteMap = votes.groupBy { it.messageId }
            val reactionMap = reacts.groupBy { it.messageId }
            list.map {
                it.toModel(names, byId, reactionMap[it.id].orEmpty(), counts[it.id]?.count ?: 0, voteMap[it.id].orEmpty(), counts[it.id]?.lastAt)
            }
        }

    /** Newest first, like [timeline]; the message the thread hangs on comes last. */
    fun thread(conversationId: String, rootId: String): Flow<List<Message>> =
        combine(messages.observeThread(rootId), messages.observe(rootId), reactions.observeForConversation(conversationId), contacts.observeAll(), votes.observeVotes(conversationId)) { replies, root, reacts, people, votes ->
            val names = people.associate { it.id to it.displayName }
            val list = replies + listOfNotNull(root)
            val byId = list.associateBy { it.id }
            val reactionMap = reacts.groupBy { it.messageId }
            list.map { m -> m.toModel(names, byId, reactionMap[m.id].orEmpty(), 0, votes.filter { it.messageId == m.id }) }
        }

    fun pinned(conversationId: String): Flow<List<Message>> =
        combine(messages.observePinned(conversationId), contacts.observeAll()) { list, people ->
            val names = people.associate { it.id to it.displayName }
            list.map { it.toModel(names, emptyMap(), emptyList(), 0) }
        }

    fun observeMessage(id: String): Flow<Message?> =
        combine(messages.observe(id), contacts.observeAll()) { m, people ->
            m?.toModel(people.associate { it.id to it.displayName }, emptyMap(), emptyList(), 0)
        }

    suspend fun message(id: String): Message? = messages.get(id)?.toModel(emptyMap(), emptyMap(), emptyList(), 0)

    fun contacts(): Flow<List<Contact>> = contacts.observeAll().map { list -> list.map { it.toModel() } }

    fun contact(id: String): Flow<Contact?> = contacts.observe(id).map { it?.toModel() }

    fun members(groupId: String): Flow<List<GroupMember>> =
        combine(groups.observeMembers(groupId), contacts.observeAll()) { members, people ->
            val byId = people.associateBy { it.id }
            members.map { m ->
                val c = byId[m.memberId]
                GroupMember(
                    id = m.memberId,
                    displayName = if (m.memberId == identity.identity.value?.id) "You" else c?.displayName ?: m.displayName,
                    role = GroupRole.entries.firstOrNull { it.name.equals(m.role, true) } ?: GroupRole.MEMBER,
                    verified = c?.verified ?: true,
                    introducedBy = c?.introducedBy,
                )
            }.sortedWith(compareBy({ it.role.ordinal }, { it.displayName.lowercase() }))
        }

    suspend fun setMuted(id: String, muted: Boolean) = conversations.setMuted(id, muted)
    suspend fun setPinned(id: String, pinned: Boolean) = conversations.setPinned(id, pinned)
    suspend fun setBackground(id: String, background: String?) = conversations.setBackground(id, background)
    suspend fun setDraft(id: String, draft: String?) = conversations.setDraft(id, draft?.ifBlank { null })

    suspend fun deleteConversation(id: String) {
        messages.clear(id)
        conversations.delete(id)
    }

    private fun preview(kind: String?, body: String?, deleted: Boolean, system: String?): String? = when {
        kind == null -> null
        deleted -> "Message deleted"
        kind == MessageKind.VOICE.name -> "Voice message"
        kind == MessageKind.IMAGE.name -> if (body.isNullOrBlank()) "Photo" else "Photo · $body"
        kind == MessageKind.FILE.name -> "File"
        kind == MessageKind.STICKER.name -> "Sticker"
        kind == MessageKind.POLL.name -> "Poll · $body"
        else -> body
    }

    private fun ConversationEntity.toModel(peer: ContactEntity?, typing: List<String>) = Conversation(
        id = id, type = ConversationType.valueOf(type), title = peer?.displayName ?: title, avatar = avatar ?: peer?.avatar,
        lastMessage = null, lastMessageAt = lastMessageAt, lastMessageMine = false, unread = 0, muted = muted,
        pinned = pinned, disappearingSeconds = disappearingSeconds, peerId = peerId, typing = typing,
        presence = peer?.presence?.let { runCatching { PresenceStatus.valueOf(it) }.getOrNull() },
    )

    private fun MessageEntity.toModel(
        names: Map<String, String>,
        byId: Map<String, MessageEntity>,
        reacts: List<ReactionEntity>,
        threadCount: Int,
        votes: List<PollVoteEntity> = emptyList(),
        lastReplyAt: Long? = null,
    ): Message {
        val me = identity.identity.value
        val extra = extraJson?.let { runCatching { WireJson.decodeFromString(Body.serializer(), it) }.getOrNull() }
        val reply = replyToId?.let { byId[it] }
        return Message(
            id = id,
            conversationId = conversationId,
            senderId = senderId,
            senderName = if (mine) (me?.profile?.displayName ?: "You") else senderName ?: names[senderId] ?: "Unknown",
            mine = mine,
            kind = MessageKind.valueOf(kind),
            body = body,
            createdAt = createdAt,
            editedAt = editedAt,
            deleted = deleted,
            state = DeliveryState.valueOf(state),
            replyToId = replyToId,
            replyPreview = reply?.let { if (it.deleted) "Message deleted" else preview(it.kind, it.body, false, null) },
            replyAuthor = reply?.let { if (it.mine) "You" else it.senderName ?: names[it.senderId] ?: "Unknown" },
            threadRootId = threadRootId,
            threadCount = threadCount,
            reactions = reacts.groupBy { it.emoji }.map { (e, rs) -> Reaction(e, rs.map { it.senderId }) },
            expiresAt = expiresAt,
            attachment = AttachmentCodec.decode(attachmentJson)?.toModel(),
            system = system?.let { s -> SystemEvent.entries.firstOrNull { it.name == s } },
            title = (extra as? Body.Text)?.title,
            poll = (extra as? Body.Poll)?.let { p ->
                Poll(
                    question = p.question,
                    options = p.options.mapIndexed { i, t ->
                        val mineToo = votes.filter { it.choice == i }
                        PollOption(t, mineToo.size, mineToo.any { it.senderId == me?.id })
                    },
                    multi = p.multi, closesAt = p.closesAt, voters = votes.distinctBy { it.senderId }.size,
                )
            },
            sticker = (extra as? Body.Sticker)?.name,
            pinned = pinnedAt != null,
            lastReplyAt = lastReplyAt,
        )
    }
}

fun ContactEntity.toModel() = Contact(
    id = id,
    identity = PublicIdentity(id, dhKey, inboxKey),
    displayName = displayName,
    about = about,
    avatar = avatar,
    state = ContactState.valueOf(state),
    verified = verified,
    safetyCode = safetyCode,
    presence = runCatching { PresenceStatus.valueOf(presence) }.getOrDefault(PresenceStatus.OFFLINE),
    lastSeen = lastSeen,
    addedAt = addedAt,
    introducedBy = introducedBy,
    look = lookJson?.let { runCatching { WireJson.decodeFromString(ProfileLookW.serializer(), it).model() }.getOrNull() } ?: ProfileLook(),
    banner = banner,
    motion = motion,
)
