package com.fetch.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactDao {
    @Query("SELECT * FROM contacts WHERE state != 'ARCHIVED' ORDER BY COALESCE(nickname, displayName) COLLATE NOCASE")
    fun observeAll(): Flow<List<ContactEntity>>

    @Query("SELECT * FROM contacts WHERE id = :id")
    fun observe(id: String): Flow<ContactEntity?>

    @Query("SELECT * FROM contacts WHERE id = :id")
    suspend fun get(id: String): ContactEntity?

    @Query("SELECT * FROM contacts")
    suspend fun all(): List<ContactEntity>

    @Query("SELECT * FROM contacts WHERE state = 'ACCEPTED'")
    suspend fun accepted(): List<ContactEntity>

    @Upsert
    suspend fun upsert(contact: ContactEntity)

    @Query("UPDATE contacts SET presence = :presence, lastSeen = :lastSeen WHERE id = :id")
    suspend fun setPresence(id: String, presence: String, lastSeen: Long?)

    /** Anyone whose "online" heartbeat went quiet (app killed, phone off) drops to offline, last seen at the heartbeat. */
    @Query("UPDATE contacts SET presence = 'OFFLINE' WHERE presence != 'OFFLINE' AND (lastSeen IS NULL OR lastSeen < :cutoff)")
    suspend fun expirePresence(cutoff: Long)

    @Query("UPDATE contacts SET verified = :verified WHERE id = :id")
    suspend fun setVerified(id: String, verified: Boolean)

    @Query("UPDATE contacts SET banner = :data WHERE id = :id")
    suspend fun setBanner(id: String, data: ByteArray?)

    @Query("UPDATE contacts SET motion = :data WHERE id = :id")
    suspend fun setMotion(id: String, data: ByteArray?)

    @Query("UPDATE contacts SET state = :state WHERE id = :id")
    suspend fun setState(id: String, state: String)

    @Query("UPDATE contacts SET nickname = :name WHERE id = :id")
    suspend fun setNickname(id: String, name: String?)

    @Query("DELETE FROM contacts WHERE id = :id")
    suspend fun delete(id: String)

    /** From now on [hidden] don't get our stories and everybody else does. */
    @Query("UPDATE contacts SET noStories = (id IN (:hidden)) WHERE COALESCE(noStories, 0) != (id IN (:hidden))")
    suspend fun setNoStories(hidden: List<String>)

    @Query("UPDATE contacts SET speaks = :level WHERE id = :id")
    suspend fun setSpeaks(id: String, level: Int)
}

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions WHERE contactId = :contactId")
    suspend fun get(contactId: String): SessionEntity?

    @Upsert
    suspend fun upsert(session: SessionEntity)

    @Query("DELETE FROM sessions WHERE contactId = :contactId")
    suspend fun delete(contactId: String)
}

data class ConversationRow(
    val id: String,
    val type: String,
    val title: String,
    val avatar: ByteArray?,
    val peerId: String?,
    val muted: Boolean,
    val pinned: Boolean,
    val disappearingSeconds: Long,
    val lastMessageAt: Long,
    val lastBody: String?,
    val lastKind: String?,
    val lastMine: Boolean?,
    val lastDeleted: Boolean?,
    val lastSystem: String?,
    val lastFx: String?,
    val unread: Int,
    val peerPresence: String?,
    val peerAvatar: ByteArray?,
    val left: Boolean,
)

@Dao
interface ConversationDao {
    @Query(
        """
        SELECT c.id, c.type, COALESCE(p.nickname, c.title) AS title, c.avatar, c.peerId, c.muted, c.pinned, c.disappearingSeconds, c.lastMessageAt,
            m.body AS lastBody, m.kind AS lastKind, m.mine AS lastMine, m.deleted AS lastDeleted, m.system AS lastSystem, m.fx AS lastFx,
            (SELECT COUNT(*) FROM messages u WHERE u.conversationId = c.id AND u.mine = 0 AND u.readAt IS NULL AND u.kind != 'SYSTEM') AS unread,
            p.presence AS peerPresence, p.avatar AS peerAvatar, c.left
        FROM conversations c
        LEFT JOIN messages m ON m.id = (
            SELECT id FROM messages WHERE conversationId = c.id AND threadRootId IS NULL AND NOT (deleted = 1 AND fx IS 'bomb') ORDER BY createdAt DESC LIMIT 1
        )
        LEFT JOIN contacts p ON p.id = c.peerId
        WHERE c.archived = 0 AND c.type != 'ROOM'
        ORDER BY c.pinned DESC, c.lastMessageAt DESC
        """,
    )
    fun observeList(): Flow<List<ConversationRow>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observe(id: String): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun get(id: String): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE serverId = :serverId")
    suspend fun ofServer(serverId: String): List<ConversationEntity>

    /** Unread count and last activity of every room, for the server list and the room list. */
    @Query(
        """
        SELECT c.id, c.serverId, c.muted, c.lastMessageAt,
            (SELECT COUNT(*) FROM messages u WHERE u.conversationId = c.id AND u.mine = 0 AND u.readAt IS NULL AND u.kind != 'SYSTEM') AS unread
        FROM conversations c WHERE c.type = 'ROOM'
        """,
    )
    fun observeRooms(): Flow<List<RoomRow>>

    @Query("UPDATE conversations SET left = 1 WHERE serverId = :serverId")
    suspend fun closeServer(serverId: String)

    @Query("SELECT * FROM conversations WHERE type = 'GROUP' AND left = 0")
    suspend fun groups(): List<ConversationEntity>

    @Upsert
    suspend fun upsert(conversation: ConversationEntity)

    @Query("UPDATE conversations SET lastMessageAt = MAX(lastMessageAt, :at) WHERE id = :id")
    suspend fun touch(id: String, at: Long)

    @Query("UPDATE conversations SET disappearingSeconds = :seconds WHERE id = :id")
    suspend fun setDisappearing(id: String, seconds: Long)

    @Query("UPDATE conversations SET muted = :muted WHERE id = :id")
    suspend fun setMuted(id: String, muted: Boolean)

    @Query("UPDATE conversations SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean)

    @Query("UPDATE conversations SET background = :background WHERE id = :id")
    suspend fun setBackground(id: String, background: String?)

    @Query("UPDATE conversations SET look = :look WHERE id = :id")
    suspend fun setLook(id: String, look: String?)

    @Query("UPDATE conversations SET backgroundMode = :mode WHERE id = :id")
    suspend fun setBackgroundMode(id: String, mode: String?)

    /** The latest one wins, whatever order they arrive in. */
    @Query("UPDATE conversations SET sharedBackground = :value, sharedLook = :look, sharedPicture = :picture, sharedAt = :at, sharedBy = :by WHERE id = :id AND sharedAt < :at")
    suspend fun setShared(id: String, value: String?, look: String?, picture: String?, at: Long, by: String): Int

    @Query("UPDATE conversations SET sharedBackground = :value WHERE id = :id AND sharedAt = :at")
    suspend fun fillShared(id: String, value: String, at: Long)

    @Query("UPDATE conversations SET draft = :draft WHERE id = :id")
    suspend fun setDraft(id: String, draft: String?)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND threadRootId IS NULL AND (fx IS NULL OR (fx != 'move' AND NOT (fx = 'bomb' AND deleted = 1))) ORDER BY createdAt DESC LIMIT :limit")
    fun observeTimeline(conversationId: String, limit: Int): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE threadRootId = :rootId AND (fx IS NULL OR (fx != 'move' AND NOT (fx = 'bomb' AND deleted = 1))) ORDER BY createdAt DESC")
    fun observeThread(rootId: String): Flow<List<MessageEntity>>

    @Query("SELECT threadRootId AS rootId, COUNT(*) AS count FROM messages WHERE conversationId = :conversationId AND threadRootId IS NOT NULL GROUP BY threadRootId")
    fun observeThreadCounts(conversationId: String): Flow<List<ThreadCount>>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun get(id: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE id IN (:ids)")
    suspend fun getAll(ids: List<String>): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(message: MessageEntity): Long

    @Upsert
    suspend fun upsert(message: MessageEntity)

    @Query("UPDATE messages SET state = :state WHERE id = :id AND mine = 1")
    suspend fun setState(id: String, state: String)

    /** Only moves state forward (SENT -> DELIVERED -> READ). */
    @Query("UPDATE messages SET state = :state WHERE id IN (:ids) AND mine = 1 AND state IN (:from)")
    suspend fun advanceState(ids: List<String>, state: String, from: List<String>)

    @Query("UPDATE messages SET body = :body, editedAt = :at WHERE id = :id AND senderId = :senderId AND deleted = 0 AND (fx IS NULL OR fx IN ('quake', 'ink', 'link'))")
    suspend fun edit(id: String, senderId: String, body: String, at: Long): Int

    @Query("UPDATE messages SET body = '', deleted = 1, attachmentJson = NULL WHERE id = :id AND senderId = :senderId")
    suspend fun markDeleted(id: String, senderId: String): Int

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND mine = 0 AND readAt IS NULL")
    suspend fun unread(conversationId: String): List<MessageEntity>

    @Query("UPDATE messages SET readAt = :at, expiresAt = CASE WHEN expiresIn > 0 THEN :at + expiresIn * 1000 ELSE expiresAt END WHERE id IN (:ids)")
    suspend fun markRead(ids: List<String>, at: Long)

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND mine = 1 AND seq BETWEEN :from AND :to ORDER BY seq")
    suspend fun mineInRange(conversationId: String, from: Long, to: Long): List<MessageEntity>

    /** Numbered messages of ours nobody has confirmed, up to [upTo]. */
    @Query("SELECT id FROM messages WHERE conversationId = :conversationId AND mine = 1 AND state IN ('SENDING', 'SENT') AND seq BETWEEN 1 AND :upTo ORDER BY createdAt")
    suspend fun unconfirmed(conversationId: String, upTo: Long): List<String>

    @Query("UPDATE messages SET seq = :seq WHERE id = :id")
    suspend fun renumber(id: String, seq: Long)

    @Query("SELECT id FROM messages WHERE conversationId = :conversationId AND mine = 1 AND state = 'SENDING' ORDER BY createdAt")
    suspend fun sendingIds(conversationId: String): List<String>

    /** Rooms keep their own books: there the host removes what has run out. */
    @Query("SELECT id FROM messages WHERE expiresAt IS NOT NULL AND expiresAt <= :now AND conversationId NOT LIKE 'srv:%'")
    suspend fun expired(now: Long): List<String>

    @Query("SELECT MIN(expiresAt) FROM messages WHERE expiresAt IS NOT NULL AND conversationId NOT LIKE 'srv:%'")
    fun observeNextExpiry(): Flow<Long?>

    @Query("SELECT MIN(expiresAt) FROM messages WHERE expiresAt IS NOT NULL")
    suspend fun nextExpiry(): Long?

    @Query("DELETE FROM messages WHERE id IN (:ids)")
    suspend fun deleteAll(ids: List<String>)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun clear(conversationId: String)

    @Query("SELECT * FROM messages WHERE id = :id")
    fun observe(id: String): Flow<MessageEntity?>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND pinnedAt IS NOT NULL AND deleted = 0 ORDER BY pinnedAt DESC")
    fun observePinned(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT threadRootId AS rootId, COUNT(*) AS count, MAX(createdAt) AS lastAt FROM messages WHERE conversationId = :conversationId AND threadRootId IS NOT NULL AND deleted = 0 GROUP BY threadRootId")
    fun observeThreadActivity(conversationId: String): Flow<List<ThreadActivity>>

    @Query("UPDATE messages SET pinnedAt = :at WHERE id = :id")
    suspend fun setPinned(id: String, at: Long?)

    @Query("UPDATE messages SET body = '', deleted = 1, attachmentJson = NULL, extraJson = NULL, pinnedAt = NULL, expiresAt = NULL WHERE id = :id")
    suspend fun erase(id: String)

    /** The host accepted our message: it now has its place in the room. */
    @Query("UPDATE messages SET seq = :seq, createdAt = :at, state = 'DELIVERED' WHERE id = :id")
    suspend fun placed(id: String, seq: Long, at: Long)

    /** Somebody else's message that was shown before a host had seen it got its place. */
    @Query("UPDATE messages SET seq = :seq, createdAt = :at WHERE id = :id AND seq = 0")
    suspend fun filed(id: String, seq: Long, at: Long)

    /** Words only: what an effect hides is never in [MessageEntity.body], so it can't be found either. */
    @Query("SELECT * FROM messages WHERE body LIKE '%' || :q || '%' ESCAPE '\\' AND deleted = 0 AND kind != 'SYSTEM' AND (fx IS NULL OR fx IN ('quake', 'link', 'event', 'file', 'theme')) AND (:conversationId IS NULL OR conversationId = :conversationId) ORDER BY createdAt DESC LIMIT :limit")
    suspend fun search(q: String, conversationId: String?, limit: Int): List<MessageEntity>

    @Query("SELECT COUNT(*) FROM messages WHERE conversationId = :conversationId AND createdAt >= :at AND threadRootId IS NULL")
    suspend fun countSince(conversationId: String, at: Long): Int

    // Effects

    /** Whether we ever wrote there. */
    @Query("SELECT EXISTS(SELECT 1 FROM messages WHERE conversationId = :conversationId AND mine = 1 AND kind != 'SYSTEM')")
    suspend fun wroteTo(conversationId: String): Boolean

    @Query("SELECT DISTINCT m.* FROM messages m LEFT JOIN reactions r ON r.messageId = m.id WHERE m.conversationId LIKE :inside AND m.fx = 'event' AND m.deleted = 0 AND m.fxAt > :after ORDER BY m.fxAt")
    fun observeEvents(inside: String, after: Long): Flow<List<MessageEntity>>

    @Query("SELECT DISTINCT m.* FROM messages m JOIN reactions r ON r.messageId = m.id WHERE m.fx = 'event' AND m.deleted = 0 AND m.fxAt > :after AND r.senderId IN (:me) AND r.emoji IN (:answers) ORDER BY m.fxAt")
    fun observeAnswered(after: Long, me: List<String>, answers: List<String>): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND fx = 'move' AND deleted = 0")
    fun observeMoves(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId AND fx = 'move' AND fxRef = :game AND deleted = 0")
    suspend fun moves(conversationId: String, game: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE fx IN (:kinds) AND deleted = 0")
    suspend fun ofKinds(kinds: Collection<String>): List<MessageEntity>

    @Update
    suspend fun update(all: List<MessageEntity>)

    /** Messages in a server's rooms whose time is over. */
    @Query("SELECT * FROM messages WHERE conversationId LIKE 'srv:' || :serverId || ':%' AND expiresAt IS NOT NULL AND expiresAt <= :now")
    suspend fun endedIn(serverId: String, now: Long): List<MessageEntity>

    @Query("SELECT MIN(expiresAt) FROM messages WHERE conversationId LIKE 'srv:' || :serverId || ':%' AND expiresAt IS NOT NULL")
    suspend fun nextEndIn(serverId: String): Long?

    @Query("UPDATE messages SET body = '', deleted = 1, attachmentJson = NULL, extraJson = NULL, pinnedAt = NULL, expiresAt = NULL WHERE id = :id")
    suspend fun end(id: String)

    /** Events to come, soonest first. [serverId] limits them to one server. */
    @Query("SELECT * FROM messages WHERE fx = 'event' AND deleted = 0 AND fxAt > :now AND (:serverId IS NULL OR conversationId LIKE 'srv:' || :serverId || ':%') ORDER BY fxAt")
    fun observeEvents(now: Long, serverId: String?): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE fx = 'event' AND deleted = 0 AND fxAt > :now ORDER BY fxAt")
    suspend fun events(now: Long): List<MessageEntity>

    @Query("UPDATE messages SET attachmentJson = :json WHERE id = :id")
    suspend fun setAttachment(id: String, json: String)

    /** Every message that carries the file or picture [hash] stands for. */
    @Query("SELECT * FROM messages WHERE fxRef = :hash AND deleted = 0")
    suspend fun withFile(hash: String): List<MessageEntity>
}

data class ThreadCount(val rootId: String, val count: Int)

data class ThreadActivity(val rootId: String, val count: Int, val lastAt: Long)

data class RoomRow(val id: String, val serverId: String?, val muted: Boolean, val lastMessageAt: Long, val unread: Int)

@Dao
interface ReactionDao {
    @Query("SELECT r.* FROM reactions r JOIN messages m ON m.id = r.messageId WHERE m.conversationId = :conversationId")
    fun observeForConversation(conversationId: String): Flow<List<ReactionEntity>>

    @Upsert
    suspend fun upsert(reaction: ReactionEntity)

    @Query("SELECT * FROM reactions WHERE messageId = :messageId")
    suspend fun of(messageId: String): List<ReactionEntity>

    @Query("DELETE FROM reactions WHERE messageId = :messageId AND senderId = :senderId AND emoji = :emoji")
    suspend fun delete(messageId: String, senderId: String, emoji: String)

    @Query("SELECT COUNT(*) FROM reactions WHERE messageId = :messageId AND senderId = :senderId AND emoji = :emoji")
    suspend fun count(messageId: String, senderId: String, emoji: String): Int

    @Query("DELETE FROM reactions WHERE messageId IN (:ids)")
    suspend fun deleteFor(ids: List<String>)
}

@Dao
interface ServerDao {
    @Query("SELECT * FROM servers ORDER BY position, joinedAt")
    fun observeAll(): Flow<List<ServerEntity>>

    @Query("SELECT * FROM servers WHERE id = :id")
    fun observe(id: String): Flow<ServerEntity?>

    @Query("SELECT * FROM servers")
    suspend fun all(): List<ServerEntity>

    @Query("SELECT * FROM servers WHERE id = :id")
    suspend fun get(id: String): ServerEntity?

    @Upsert
    suspend fun upsert(server: ServerEntity)

    @Query("UPDATE servers SET lastBeat = :at, activeHost = :host, term = :term WHERE id = :id")
    suspend fun beat(id: String, at: Long, host: String, term: Long)

    @Query("UPDATE servers SET syncedAt = :at WHERE id = :id")
    suspend fun synced(id: String, at: Long)

    @Query("UPDATE servers SET notify = :notify WHERE id = :id")
    suspend fun setNotify(id: String, notify: String)

    @Query("SELECT * FROM server_assets WHERE serverId = :serverId AND assetKey = :key")
    suspend fun asset(serverId: String, key: String): ServerAssetEntity?

    @Query("DELETE FROM servers WHERE id = :id")
    suspend fun delete(id: String)

    // Keys

    @Upsert
    suspend fun putKeys(keys: List<ServerKeyEntity>)

    @Query("SELECT * FROM server_keys WHERE serverId = :serverId")
    suspend fun keys(serverId: String): List<ServerKeyEntity>

    @Query("DELETE FROM server_keys WHERE serverId = :serverId AND epoch < :epoch")
    suspend fun dropKeysBefore(serverId: String, epoch: Long)

    @Query("DELETE FROM server_keys WHERE serverId = :serverId")
    suspend fun dropKeys(serverId: String)

    // Log

    @Upsert
    suspend fun putLog(entry: ServerLogEntity)

    @Query("SELECT * FROM server_log WHERE serverId = :serverId AND roomId = :roomId AND seq = :seq")
    suspend fun logAt(serverId: String, roomId: String, seq: Long): ServerLogEntity?

    @Query("SELECT * FROM server_log WHERE serverId = :serverId AND opId = :opId LIMIT 1")
    suspend fun logByOp(serverId: String, opId: String): ServerLogEntity?

    @Query("SELECT * FROM server_log WHERE serverId = :serverId AND roomId = :roomId AND seq BETWEEN :from AND :to ORDER BY seq LIMIT :limit")
    suspend fun logRange(serverId: String, roomId: String, from: Long, to: Long, limit: Int): List<ServerLogEntity>

    @Query("SELECT * FROM server_log WHERE serverId = :serverId AND roomId = :roomId AND target = :target ORDER BY seq")
    suspend fun logTargeting(serverId: String, roomId: String, target: String): List<ServerLogEntity>

    @Query("SELECT COALESCE(MAX(seq), 0) FROM server_log WHERE serverId = :serverId AND roomId = :roomId")
    suspend fun head(serverId: String, roomId: String): Long

    @Query("SELECT COUNT(*) FROM server_log WHERE serverId = :serverId AND roomId = :roomId AND seq <= :head")
    suspend fun countUpTo(serverId: String, roomId: String, head: Long): Long

    @Query("SELECT seq FROM server_log WHERE serverId = :serverId AND roomId = :roomId ORDER BY seq")
    suspend fun seqs(serverId: String, roomId: String): List<Long>

    @Query("SELECT hash FROM server_log WHERE serverId = :serverId AND roomId = :roomId AND seq <= :head ORDER BY seq")
    suspend fun hashes(serverId: String, roomId: String, head: Long): List<String>

    @Query("SELECT MAX(at) FROM server_log WHERE serverId = :serverId AND roomId = :roomId AND author = :author AND target IS NULL")
    suspend fun lastPostAt(serverId: String, roomId: String, author: String): Long?

    @Query("DELETE FROM server_log WHERE serverId = :serverId AND roomId = :roomId AND seq = :seq")
    suspend fun dropLogAt(serverId: String, roomId: String, seq: Long)

    @Query("DELETE FROM server_log WHERE serverId = :serverId AND roomId = :roomId")
    suspend fun dropRoomLog(serverId: String, roomId: String)

    @Query("DELETE FROM server_log WHERE serverId = :serverId")
    suspend fun dropLog(serverId: String)

    @Query("SELECT DISTINCT roomId FROM server_log WHERE serverId = :serverId")
    suspend fun loggedRooms(serverId: String): List<String>

    // Written while no host was there

    @Upsert
    suspend fun putWaiting(post: ServerWaitingEntity)

    @Query("SELECT * FROM server_waiting WHERE serverId = :serverId ORDER BY at")
    suspend fun waiting(serverId: String): List<ServerWaitingEntity>

    @Query("SELECT * FROM server_waiting WHERE serverId = :serverId AND opId = :opId")
    suspend fun waitingByOp(serverId: String, opId: String): ServerWaitingEntity?

    @Query("SELECT * FROM server_waiting WHERE serverId = :serverId AND roomId = :roomId AND about = :about ORDER BY at")
    suspend fun waitingAbout(serverId: String, roomId: String, about: String): List<ServerWaitingEntity>

    @Query("SELECT MAX(at) FROM server_waiting WHERE serverId = :serverId AND roomId = :roomId AND author = :author AND target IS NULL AND at < :before")
    suspend fun lastWaitingAt(serverId: String, roomId: String, author: String, before: Long): Long?

    @Query("UPDATE server_waiting SET said = 1 WHERE serverId = :serverId AND opId IN (:opIds)")
    suspend fun said(serverId: String, opIds: List<String>)

    @Query("DELETE FROM server_waiting WHERE serverId = :serverId AND opId = :opId")
    suspend fun dropWaiting(serverId: String, opId: String)

    @Query("DELETE FROM server_waiting WHERE serverId = :serverId AND roomId = :roomId")
    suspend fun dropRoomWaiting(serverId: String, roomId: String)

    @Query("DELETE FROM server_waiting WHERE serverId = :serverId")
    suspend fun dropAllWaiting(serverId: String)

    // Pictures

    @Upsert
    suspend fun putAsset(asset: ServerAssetEntity)

    @Query("DELETE FROM server_assets WHERE serverId = :serverId AND assetKey = :key")
    suspend fun dropAsset(serverId: String, key: String)

    @Query("DELETE FROM server_assets WHERE serverId = :serverId")
    suspend fun dropAssets(serverId: String)

    @Query("SELECT * FROM server_assets WHERE serverId = :serverId")
    fun observeAssets(serverId: String): Flow<List<ServerAssetEntity>>

    @Query("SELECT * FROM server_assets WHERE assetKey = 'icon'")
    fun observeIcons(): Flow<List<ServerAssetEntity>>

    // Invite codes made here

    @Upsert
    suspend fun putCode(code: InviteCodeEntity)

    @Query("SELECT * FROM server_invite_codes WHERE serverId = :serverId")
    fun observeCodes(serverId: String): Flow<List<InviteCodeEntity>>

    @Query("DELETE FROM server_invite_codes WHERE serverId = :serverId")
    suspend fun dropCodes(serverId: String)

    // Votes

    @Query("DELETE FROM poll_votes WHERE messageId = :messageId AND senderId = :senderId")
    suspend fun clearVote(messageId: String, senderId: String)

    @Query("DELETE FROM poll_votes WHERE messageId = :messageId")
    suspend fun clearVotes(messageId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putVotes(votes: List<PollVoteEntity>)

    @Query("SELECT v.* FROM poll_votes v JOIN messages m ON m.id = v.messageId WHERE m.conversationId = :conversationId")
    fun observeVotes(conversationId: String): Flow<List<PollVoteEntity>>
}

@Dao
interface OutboxDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: OutboxEntity)

    @Query("SELECT * FROM outbox WHERE acked = 0 AND nextAttemptAt <= :now AND createdAt > :cutoff ORDER BY createdAt LIMIT 100")
    suspend fun due(now: Long, cutoff: Long): List<OutboxEntity>

    @Query("SELECT * FROM outbox WHERE acked = 0 AND relayAccepted = 0 AND createdAt > :cutoff ORDER BY createdAt")
    suspend fun unsent(cutoff: Long): List<OutboxEntity>

    @Query("UPDATE outbox SET attempts = attempts + 1, nextAttemptAt = :next, relayAccepted = relayAccepted + :accepted WHERE eventId = :eventId")
    suspend fun attempted(eventId: String, next: Long, accepted: Int)

    @Query("UPDATE outbox SET acked = 1 WHERE messageId IN (:messageIds) AND recipientId = :recipientId")
    suspend fun ack(messageIds: List<String>, recipientId: String)

    @Query("SELECT messageId FROM outbox WHERE acked = 0 AND createdAt <= :cutoff AND messageId IS NOT NULL")
    suspend fun expiredUnacked(cutoff: Long): List<String>

    @Query("DELETE FROM outbox WHERE messageId IN (:messageIds)")
    suspend fun deleteForMessages(messageIds: List<String>)

    @Query("DELETE FROM outbox WHERE (acked = 1 AND createdAt < :ackedBefore) OR createdAt < :hardCutoff")
    suspend fun prune(ackedBefore: Long, hardCutoff: Long)
}

@Dao
interface SequenceDao {
    @Query("SELECT * FROM sequences WHERE conversationId = :conversationId AND senderId = :senderId")
    suspend fun get(conversationId: String, senderId: String): SequenceEntity?

    @Query("SELECT * FROM sequences WHERE gapState LIKE '%:%' AND senderId != 'me'")
    suspend fun withGaps(): List<SequenceEntity>

    @Upsert
    suspend fun upsert(seq: SequenceEntity)
}

@Dao
interface GroupDao {
    @Query("SELECT * FROM sender_chains WHERE groupId = :groupId AND senderId = :senderId")
    suspend fun chain(groupId: String, senderId: String): SenderChainEntity?

    @Upsert
    suspend fun upsertChain(chain: SenderChainEntity)

    @Query("DELETE FROM sender_chains WHERE groupId = :groupId")
    suspend fun deleteChains(groupId: String)

    @Query("DELETE FROM sender_chains WHERE groupId = :groupId AND senderId = :senderId")
    suspend fun deleteChain(groupId: String, senderId: String)

    @Query("SELECT * FROM group_members WHERE groupId = :groupId ORDER BY role, displayName")
    fun observeMembers(groupId: String): Flow<List<GroupMemberEntity>>

    @Query("SELECT * FROM group_members WHERE groupId = :groupId")
    suspend fun members(groupId: String): List<GroupMemberEntity>

    @Query("DELETE FROM group_members WHERE groupId = :groupId")
    suspend fun clearMembers(groupId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMembers(members: List<GroupMemberEntity>)
}

@Dao
interface EventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun markProcessed(e: ProcessedEventEntity): Long

    @Query("DELETE FROM processed_events WHERE at < :before")
    suspend fun prune(before: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun park(frame: PendingFrameEntity)

    @Query("SELECT * FROM pending_frames WHERE waitingFor = :key ORDER BY receivedAt")
    suspend fun parked(key: String): List<PendingFrameEntity>

    @Query("DELETE FROM pending_frames WHERE eventId = :eventId")
    suspend fun unpark(eventId: String)
}

@Dao
interface CallDao {
    @Query("SELECT * FROM calls ORDER BY startedAt DESC LIMIT 200")
    fun observeAll(): Flow<List<CallEntity>>

    @Query("SELECT COUNT(*) FROM calls WHERE seen = 0")
    fun observeUnseen(): Flow<Int>

    /** The first record of a call wins: a ring that arrives twice is still one missed call. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(call: CallEntity): Long

    @Query("SELECT EXISTS(SELECT 1 FROM calls WHERE id = :id)")
    suspend fun exists(id: String): Boolean

    @Query("UPDATE calls SET seen = 1 WHERE seen = 0")
    suspend fun markSeen()

    @Query("DELETE FROM calls WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM calls")
    suspend fun clear()
}

/** Stickers and sounds. */
@Dao
interface LibraryDao {
    @Query("SELECT * FROM stickers ORDER BY usedAt DESC, addedAt DESC")
    fun observeStickers(): Flow<List<StickerEntity>>

    @Query("SELECT * FROM stickers WHERE id = :id")
    suspend fun sticker(id: String): StickerEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun keepSticker(s: StickerEntity): Long

    @Query("UPDATE stickers SET favourite = :on WHERE id = :id")
    suspend fun setFavourite(id: String, on: Boolean)

    @Query("UPDATE stickers SET usedAt = :at WHERE id = :id")
    suspend fun used(id: String, at: Long)

    @Query("DELETE FROM stickers WHERE id = :id")
    suspend fun dropSticker(id: String)

    @Query("SELECT * FROM clips ORDER BY favourite DESC, name COLLATE NOCASE")
    fun observeClips(): Flow<List<ClipEntity>>

    @Query("SELECT * FROM clips WHERE id = :id")
    suspend fun clip(id: String): ClipEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun keepClip(c: ClipEntity): Long

    @Query("UPDATE clips SET name = :name WHERE id = :id")
    suspend fun renameClip(id: String, name: String)

    @Query("DELETE FROM clips WHERE id = :id")
    suspend fun dropClip(id: String)
}

@Dao
interface StoryDao {
    @Query("SELECT * FROM stories WHERE gone = 0 ORDER BY at")
    fun observe(): Flow<List<StoryEntity>>

    @Query("SELECT * FROM story_views ORDER BY at")
    fun observeViews(): Flow<List<StoryViewEntity>>

    @Query("SELECT MIN(until) FROM stories")
    fun observeNextEnd(): Flow<Long?>

    @Query("SELECT * FROM stories WHERE id = :id")
    suspend fun get(id: String): StoryEntity?

    @Query("SELECT * FROM stories WHERE mine = 1 AND gone = 0 AND until > :now ORDER BY at")
    suspend fun mine(now: Long): List<StoryEntity>

    @Query("SELECT * FROM stories WHERE gone = 0 AND until > :now")
    suspend fun live(now: Long): List<StoryEntity>

    @Query("SELECT id FROM stories WHERE gone = 0")
    suspend fun ids(): List<String>

    @Query("SELECT COUNT(*) FROM stories WHERE authorId = :author AND until > :now")
    suspend fun count(author: String, now: Long): Int

    @Query("SELECT id FROM stories WHERE until <= :now")
    suspend fun over(now: Long): List<String>

    @Upsert
    suspend fun put(s: StoryEntity)

    @Query("UPDATE stories SET seen = 1 WHERE id = :id AND seen = 0")
    suspend fun saw(id: String): Int

    @Query("DELETE FROM stories WHERE id IN (:ids)")
    suspend fun delete(ids: List<String>)

    @Query("DELETE FROM stories WHERE authorId = :author")
    suspend fun deleteOf(author: String)

    @Query("SELECT * FROM stories WHERE authorId = :author AND gone = 0 AND until > :now ORDER BY at")
    suspend fun of(author: String, now: Long): List<StoryEntity>

    @Query("UPDATE stories SET liked = :on WHERE id = :id AND COALESCE(liked, 0) != :on")
    suspend fun like(id: String, on: Boolean): Int

    @Query("UPDATE story_views SET liked = :on WHERE storyId = :id AND viewerId = :who AND COALESCE(liked, 0) != :on")
    suspend fun liked(id: String, who: String, on: Boolean): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun view(v: StoryViewEntity): Long

    @Query("DELETE FROM story_views WHERE storyId IN (:ids)")
    suspend fun deleteViews(ids: List<String>)

    // comments

    @Query("SELECT * FROM story_notes WHERE gone = 0 ORDER BY at, id")
    fun observeNotes(): Flow<List<StoryNoteEntity>>

    @Query("SELECT * FROM story_notes WHERE id = :id")
    suspend fun note(id: String): StoryNoteEntity?

    @Query("SELECT * FROM story_notes WHERE storyId = :story ORDER BY at, id")
    suspend fun notes(story: String): List<StoryNoteEntity>

    @Upsert
    suspend fun put(n: StoryNoteEntity)

    @Query("DELETE FROM story_notes WHERE storyId IN (:ids)")
    suspend fun deleteNotes(ids: List<String>)

    @Query("DELETE FROM story_notes WHERE authorId = :author")
    suspend fun deleteNotesOf(author: String)

    /** Comments can arrive before their story, and stay behind when it never comes. Those in the archive stay with their photo. */
    @Query("DELETE FROM story_notes WHERE at < :before AND storyId NOT IN (SELECT id FROM stories) AND storyId NOT IN (SELECT id FROM kept_photos)")
    suspend fun deleteStrayNotes(before: Long)

    // our own photos of the day, for good

    @Query("SELECT * FROM kept_photos ORDER BY day, at")
    fun observeKept(): Flow<List<KeptPhotoEntity>>

    @Query("SELECT * FROM kept_photos WHERE id = :id")
    suspend fun kept(id: String): KeptPhotoEntity?

    @Query("SELECT id FROM kept_photos WHERE day >= :since")
    suspend fun keptIds(since: Long = 0): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun keep(p: KeptPhotoEntity): Long

    @Query("SELECT * FROM kept_photos ORDER BY day DESC, at DESC")
    suspend fun allKept(): List<KeptPhotoEntity>

    @Query("UPDATE kept_photos SET day = :day, body = :body WHERE id = :id")
    suspend fun refile(id: String, day: Long, body: String)

    @Query("DELETE FROM kept_photos WHERE id = :id")
    suspend fun dropKept(id: String)

    @Query("SELECT id FROM kept_photos WHERE day = :day")
    suspend fun keptOf(day: Long): List<String>

    @Query("DELETE FROM kept_photos WHERE day = :day")
    suspend fun dropKeptOf(day: Long)

    @Query("SELECT * FROM stories WHERE mine = 1 AND gone = 0")
    suspend fun ours(): List<StoryEntity>

    // days with a photo

    @Query("SELECT * FROM streaks")
    fun observeStreaks(): Flow<List<StreakEntity>>

    @Query("SELECT * FROM streaks WHERE id = :id")
    suspend fun streak(id: String): StreakEntity?

    @Upsert
    suspend fun put(s: StreakEntity)

    @Query("DELETE FROM streaks WHERE id = :id")
    suspend fun deleteStreak(id: String)
}

@Dao
interface FileDao {
    @Query("SELECT * FROM files")
    fun observeAll(): Flow<List<FileEntity>>

    @Query("SELECT * FROM files WHERE hash = :hash")
    suspend fun get(hash: String): FileEntity?

    @Query("SELECT * FROM files WHERE state IN ('WAITING', 'LOADING')")
    suspend fun wanted(): List<FileEntity>

    @Upsert
    suspend fun upsert(file: FileEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun offer(file: FileEntity): Long

    @Query("DELETE FROM files WHERE hash = :hash")
    suspend fun delete(hash: String)

    @Query("SELECT * FROM files")
    suspend fun all(): List<FileEntity>

    @Query("UPDATE files SET state = :state, updatedAt = :at WHERE hash = :hash")
    suspend fun setState(hash: String, state: String, at: Long)

    @Query("UPDATE files SET done = :done, state = 'LOADING', updatedAt = :at WHERE hash = :hash")
    suspend fun progress(hash: String, done: Long, at: Long)
}

@Dao
interface ScheduledDao {
    @Query("SELECT * FROM scheduled WHERE conversationId = :conversationId ORDER BY at")
    fun observe(conversationId: String): Flow<List<ScheduledEntity>>

    @Query("SELECT * FROM scheduled WHERE at <= :now ORDER BY at")
    suspend fun due(now: Long): List<ScheduledEntity>

    @Query("SELECT MIN(at) FROM scheduled")
    fun observeNext(): Flow<Long?>

    @Upsert
    suspend fun put(s: ScheduledEntity)

    @Query("DELETE FROM scheduled WHERE id = :id")
    suspend fun drop(id: String): Int
}

@Dao
interface LinkDao {
    // phone
    @Query("SELECT * FROM linked_computers WHERE removedAt IS NULL ORDER BY addedAt")
    fun observeComputers(): Flow<List<LinkedComputerEntity>>

    @Query("SELECT * FROM linked_computers")
    suspend fun computers(): List<LinkedComputerEntity>

    @Upsert
    suspend fun put(c: LinkedComputerEntity)

    @Query("UPDATE linked_computers SET lastSeen = :at, version = :version WHERE id = :id")
    suspend fun seen(id: String, at: Long, version: String)

    @Query("UPDATE linked_computers SET removedAt = :at WHERE id = :id AND removedAt IS NULL")
    suspend fun remove(id: String, at: Long): Int

    @Query("UPDATE linked_computers SET removedAt = :at WHERE removedAt IS NULL")
    suspend fun removeAll(at: Long)

    @Query("SELECT COALESCE(MAX(seq), 0) FROM link_changes")
    fun observeLast(): Flow<Long>

    /** The highest number ever given, also when its row is gone. */
    @Query("SELECT COALESCE((SELECT seq FROM sqlite_sequence WHERE name = 'link_changes'), 0)")
    suspend fun last(): Long

    @Query("SELECT * FROM link_changes WHERE seq > :after ORDER BY seq LIMIT :limit")
    suspend fun changes(after: Long, limit: Int): List<LinkChangeEntity>

    @Query("DELETE FROM link_changes")
    suspend fun dropChanges()

    @Query("SELECT * FROM link_done WHERE id = :id")
    suspend fun done(id: String): LinkDoneEntity?

    @Upsert
    suspend fun putDone(d: LinkDoneEntity)

    @Query("DELETE FROM link_done WHERE at < :before")
    suspend fun pruneDone(before: Long)

    // computer
    @Insert
    suspend fun wait(w: LinkWaitingEntity): Long

    @Query("SELECT * FROM link_waiting ORDER BY n")
    suspend fun waiting(): List<LinkWaitingEntity>

    @Query("SELECT * FROM link_waiting ORDER BY n")
    fun observeWaiting(): Flow<List<LinkWaitingEntity>>

    @Query("DELETE FROM link_waiting WHERE id = :id")
    suspend fun dropWaiting(id: String)

    @Query("SELECT value FROM link_state WHERE name = :name")
    suspend fun state(name: String): String?

    @Query("INSERT OR REPLACE INTO link_state(name, value) VALUES(:name, :value)")
    suspend fun setState(name: String, value: String)
}
