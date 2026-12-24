package com.fetch.core.data

import com.fetch.core.data.engine.AttachmentCodec
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.data.engine.ServerCore
import com.fetch.core.data.engine.effect
import com.fetch.core.data.engine.plain
import com.fetch.core.data.engine.previewOf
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
import com.fetch.core.protocol.Act
import com.fetch.core.protocol.Blasts
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.ProfileLookW
import com.fetch.core.protocol.WireJson
import com.fetch.core.protocol.ChatLook
import com.fetch.core.protocol.fx
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** What a chat wears. */
data class ChatDress(val background: String? = null, val look: ChatLook = ChatLook())

data class ConversationDetail(
    val conversation: Conversation,
    val background: String?,
    val draft: String?,
    val isGroup: Boolean,
    val myRole: GroupRole?,
    val left: Boolean,
    val peer: Contact?,
    /** The background everybody here may use, if somebody set one. */
    val shared: String? = null,
    val usesShared: Boolean = false,
    /** The colours and dimming that go with [background]. */
    val look: ChatLook = ChatLook(),
    /** Both to choose from, whichever is in use: our own, and the one everybody shares or null while there is none. */
    val own: ChatDress = ChatDress(),
    val ours: ChatDress? = null,
)

data class FoundMessage(val id: String, val conversationId: String, val threadRootId: String?, val place: String, val author: String, val text: String, val at: Long)

@Singleton
class ChatRepository @Inject constructor(
    private val contacts: ContactDao,
    private val conversations: ConversationDao,
    private val messages: MessageDao,
    private val reactions: ReactionDao,
    private val groups: GroupDao,
    private val identity: IdentityRepository,
    private val engine: MessagingEngine,
    private val media: MediaRepository,
    private val line: PhoneLine,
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
                    lastMessage = previewOf(r.lastKind, r.lastBody, r.lastFx, r.lastDeleted == true),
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
            val ours = if (c.sharedBackground == null && c.sharedLook == null) null else ChatDress(c.sharedBackground, ChatLook.read(c.sharedLook))
            val own = ChatDress(c.background, ChatLook.read(c.look))
            val sharing = c.backgroundMode == SHARED || c.backgroundMode == null && c.background == null && c.look == null && ours != null
            ConversationDetail(
                conversation = c.toModel(peer, typing[c.id].orEmpty()),
                // A picture may still be on its way.
                background = (if (sharing) c.sharedBackground else c.background)?.takeUnless { it.startsWith(MessagingEngine.REMOTE) || it.startsWith(LinkCopy.ON_PHONE) },
                look = if (sharing) ours?.look ?: ChatLook() else own.look,
                own = own,
                ours = ours,
                shared = c.sharedBackground,
                usesShared = sharing && ours != null,
                draft = c.draft,
                isGroup = c.type == ConversationType.GROUP.name,
                myRole = c.myRole?.let { r -> GroupRole.entries.firstOrNull { it.name.equals(r, true) } },
                left = c.left,
                peer = peer?.toModel(),
            )
        }

    fun timeline(conversationId: String, limit: Int = 300): Flow<List<Message>> =
        combine(
            messages.observeTimeline(conversationId, limit).map { it to alias(conversationId) },
            reactions.observeForConversation(conversationId),
            messages.observeThreadActivity(conversationId),
            contacts.observeAll(),
            votes.observeVotes(conversationId),
        ) { (list, alias), reacts, threads, people, votes ->
            val names = people.associate { it.id to it.shownName }
            val byId = list.associateBy { it.id }
            val counts = threads.associateBy { it.rootId }
            val voteMap = votes.groupBy { it.messageId }
            val reactionMap = reacts.groupBy { it.messageId }
            list.map {
                it.toModel(names, byId, reactionMap[it.id].orEmpty(), counts[it.id]?.count ?: 0, voteMap[it.id].orEmpty(), counts[it.id]?.lastAt, alias)
            }
        }

    /** Newest first, like [timeline]; the message the thread hangs on comes last. */
    fun thread(conversationId: String, rootId: String): Flow<List<Message>> =
        combine(messages.observeThread(rootId).map { it to alias(conversationId) }, messages.observe(rootId), reactions.observeForConversation(conversationId), contacts.observeAll(), votes.observeVotes(conversationId)) { (replies, alias), root, reacts, people, votes ->
            val names = people.associate { it.id to it.shownName }
            val list = replies + listOfNotNull(root)
            val byId = list.associateBy { it.id }
            val reactionMap = reacts.groupBy { it.messageId }
            list.map { m -> m.toModel(names, byId, reactionMap[m.id].orEmpty(), 0, votes.filter { it.messageId == m.id }, alias = alias) }
        }

    fun pinned(conversationId: String): Flow<List<Message>> =
        combine(messages.observePinned(conversationId), contacts.observeAll()) { list, people ->
            val names = people.associate { it.id to it.shownName }
            list.map { it.toModel(names, emptyMap(), emptyList(), 0) }
        }

    fun observeMessage(id: String): Flow<Message?> =
        combine(messages.observe(id), contacts.observeAll()) { m, people ->
            m?.toModel(people.associate { it.id to it.shownName }, emptyMap(), emptyList(), 0)
        }

    private suspend fun alias(conversationId: String): String? = ServerCore.parseRoom(conversationId)?.let { votes.get(it.first)?.myId }

    /** Every nuke of a chat and whether time was turned back since. */
    fun blasts(conversationId: String): Flow<List<Blasts.Nuke>> = messages.observeBlasts(conversationId).map(MessagingEngine::settle).distinctUntilChanged()

    /** Newest first. Hidden words are never found: they aren't stored where this looks. */
    suspend fun search(text: String, conversationId: String? = null): List<FoundMessage> {
        val q = text.trim().takeIf { it.length >= 2 } ?: return emptyList()
        val people = contacts.all().associateBy { it.id }
        val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val gone = HashMap<String, Long>()
        val now = System.currentTimeMillis()
        return messages.search(escaped, conversationId, 200).filter { m ->
            m.createdAt > gone.getOrPut(m.conversationId) { Blasts.gone(MessagingEngine.settle(messages.blasts(m.conversationId)), now) } || m.fx == Fx.NUKE
        }.mapNotNull { m ->
            val c = conversations.get(m.conversationId) ?: return@mapNotNull null
            val place = when (c.type) {
                ConversationType.ROOM.name -> "${c.serverId?.let { votes.get(it)?.name }.orEmpty()} · #${c.title}"
                ConversationType.DIRECT.name -> people[c.peerId]?.shownName ?: c.title
                else -> c.title
            }
            FoundMessage(m.id, m.conversationId, m.threadRootId, place, if (m.mine) "You" else m.senderName ?: people[m.senderId]?.shownName ?: "Unknown", plain(m.body), m.createdAt)
        }
    }

    /** How far back a message is, so a chat can be loaded up to it. */
    suspend fun depthOf(messageId: String): Int = messages.get(messageId)?.let { messages.countSince(it.conversationId, it.createdAt) } ?: 0

    fun events(serverId: String? = null, now: Long = System.currentTimeMillis()): Flow<List<Message>> =
        combine(messages.observeEvents(now, serverId), contacts.observeAll()) { list, people ->
            val names = people.associate { it.id to it.shownName }
            list.map { it.toModel(names, emptyMap(), emptyList(), 0) }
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
                    displayName = if (m.memberId == identity.identity.value?.id) "You" else c?.shownName ?: m.displayName,
                    role = GroupRole.entries.firstOrNull { it.name.equals(m.role, true) } ?: GroupRole.MEMBER,
                    verified = c?.verified ?: true,
                    introducedBy = c?.introducedBy,
                )
            }.sortedWith(compareBy({ it.role.ordinal }, { it.displayName.lowercase() }))
        }

    suspend fun setMuted(id: String, muted: Boolean) { conversations.setMuted(id, muted); line.phone?.tell(Act.Mute(id, muted)) }
    suspend fun setPinned(id: String, pinned: Boolean) { conversations.setPinned(id, pinned); line.phone?.tell(Act.Pin(id, pinned)) }
    /** Without a [look] the one there is stays. */
    suspend fun setBackground(id: String, background: String?, look: ChatLook? = null) {
        val picture = if (line.phone == null) null else background?.takeIf { it.startsWith(PICTURE) }?.let { media.keepBackground(it.removePrefix(PICTURE)) }
        conversations.setBackground(id, picture?.let { PICTURE + it.first } ?: background)
        if (look != null) conversations.setLook(id, look.write())
        conversations.setBackgroundMode(id, OWN)
        line.phone?.tell(Act.Background(id, if (picture == null) background else PICTURE, picture?.second, look))
    }
    /** Use the background everybody shares, or our own. */
    suspend fun useShared(id: String, on: Boolean) { conversations.setBackgroundMode(id, if (on) SHARED else OWN); line.phone?.tell(Act.UseShared(id, on)) }
    suspend fun setNickname(contactId: String, name: String?) { contacts.setNickname(contactId, name?.trim()?.take(48)?.ifEmpty { null }); line.phone?.tell(Act.Nickname(contactId, name)) }
    suspend fun setDraft(id: String, draft: String?) = conversations.setDraft(id, draft?.ifBlank { null })

    suspend fun deleteConversation(id: String) {
        messages.clear(id)
        conversations.delete(id)
        line.phone?.tell(Act.DeleteChat(id))
    }

    private fun ConversationEntity.toModel(peer: ContactEntity?, typing: List<String>) = Conversation(
        id = id, type = ConversationType.valueOf(type), title = peer?.shownName ?: title, avatar = avatar ?: peer?.avatar,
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
        alias: String? = null,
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
            replyPreview = reply?.let { previewOf(it.kind, it.body, it.fx, it.deleted) },
            replyAuthor = reply?.let { if (it.mine) "You" else it.senderName ?: names[it.senderId] ?: "Unknown" },
            threadRootId = threadRootId,
            threadCount = threadCount,
            reactions = reacts.groupBy { it.emoji }.map { (e, rs) -> Reaction(e, rs.map { if (it.senderId == alias) me?.id ?: it.senderId else it.senderId }) },
            expiresAt = expiresAt,
            attachment = AttachmentCodec.decode(attachmentJson)?.toModel(),
            system = system?.let { s -> SystemEvent.entries.firstOrNull { it.name == s } },
            title = (extra as? Body.Text)?.title,
            poll = (extra as? Body.Poll)?.let { p ->
                Poll(
                    question = p.question,
                    options = p.options.mapIndexed { i, t ->
                        val mineToo = votes.filter { it.choice == i }
                        PollOption(t, mineToo.size, mineToo.any { it.senderId == me?.id || it.senderId == alias })
                    },
                    multi = p.multi, closesAt = p.closesAt, voters = votes.distinctBy { it.senderId }.size,
                )
            },
            sticker = (extra as? Body.Sticker)?.name,
            pinned = pinnedAt != null,
            lastReplyAt = lastReplyAt,
            effect = if (fx != null) extra?.fx else null,
            forwarded = forwarded,
            burnedAt = fxAt.takeIf { fx == Fx.BURN && extra == null },
        )
    }
}

private const val OWN = "OWN"
private const val PICTURE = "image:"
private const val SHARED = "SHARED"

fun ContactEntity.toModel() = Contact(
    id = id,
    identity = PublicIdentity(id, dhKey, inboxKey),
    displayName = shownName,
    realName = displayName,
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
