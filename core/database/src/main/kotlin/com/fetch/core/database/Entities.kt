package com.fetch.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "contacts")
data class ContactEntity(
    @PrimaryKey val id: String,
    val dhKey: String,
    val inboxKey: String,
    val displayName: String,
    val about: String,
    val avatar: ByteArray?,
    val state: String,
    val verified: Boolean,
    val safetyCode: String,
    val presence: String,
    val lastSeen: Long?,
    val addedAt: Long,
    val introducedBy: String?,
    /** For an outgoing request: our ephemeral X25519 private key, hex. Cleared once the session exists. */
    val pendingEphemeral: String?,
    /** For an incoming request: their ephemeral key, hex. */
    val theirEphemeral: String?,
    val requestedAt: Long?,
    /** ProfileLookW JSON: colours, picture frame, effect. */
    val lookJson: String? = null,
    val banner: ByteArray? = null,
    val motion: ByteArray? = null,
    /** What we call them. Never leaves this phone. */
    val nickname: String? = null,
    /** They don't get our stories. Null counts as no: an older version on a linked phone doesn't know it. */
    val noStories: Boolean? = null,
    /** The Level of the Fetch they use. Null until they say so, which 1.3.3 was the first to do. */
    val speaks: Int? = null,
) {
    val shownName: String get() = nickname ?: displayName
}

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val contactId: String,
    val stateJson: String,
    val updatedAt: Long,
)

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val type: String,
    val title: String,
    val avatar: ByteArray?,
    val peerId: String?,
    val muted: Boolean = false,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val disappearingSeconds: Long = 0,
    val background: String? = null,
    val lastMessageAt: Long,
    val draft: String? = null,
    /** Signed group snapshot (GroupW JSON) for group conversations. */
    val groupJson: String? = null,
    val myRole: String? = null,
    val left: Boolean = false,
    /** Set for rooms of a server; the id is then `srv:<server>:<room>`. */
    val serverId: String? = null,
    /** The background everybody here may share, who set it and when. [background] stays our own. */
    val sharedBackground: String? = null,
    @ColumnInfo(defaultValue = "0") val sharedAt: Long = 0,
    val sharedBy: String? = null,
    /** OWN or SHARED once picked. Until then the shared one shows as long as we have none of our own. */
    val backgroundMode: String? = null,
    /** The colours and dimming that go with [background] and with [sharedBackground], as ChatLook in :core:protocol writes them. */
    val look: String? = null,
    val sharedLook: String? = null,
    /** Where the shared picture can be fetched, to tell it again to whoever joins or when only the colours change. */
    val sharedPicture: String? = null,
)

@Entity(
    tableName = "messages",
    indices = [Index("conversationId", "createdAt"), Index("threadRootId"), Index("expiresAt"), Index("conversationId", "fx")],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val senderId: String,
    val mine: Boolean,
    val kind: String,
    val body: String,
    val createdAt: Long,
    val receivedAt: Long,
    val editedAt: Long? = null,
    val deleted: Boolean = false,
    val state: String,
    val replyToId: String? = null,
    val threadRootId: String? = null,
    val expiresIn: Long = 0,
    val expiresAt: Long? = null,
    val attachmentJson: String? = null,
    val system: String? = null,
    val seq: Long = 0,
    val readAt: Long? = null,
    /** Name at the time of writing: server members aren't contacts and may have left. */
    val senderName: String? = null,
    /** Serialized Body for kinds the plain columns can't hold: polls, stickers, forum titles. */
    val extraJson: String? = null,
    val pinnedAt: Long? = null,
    /** Kind of effect, see Fx in :core:protocol. The rest of it is in [extraJson]. */
    val fx: String? = null,
    /** When an event happens. */
    val fxAt: Long? = null,
    /** The message it belongs to: the game of a move. */
    val fxRef: String? = null,
    @ColumnInfo(defaultValue = "0") val forwarded: Boolean = false,
)

@Entity(tableName = "reactions", primaryKeys = ["messageId", "senderId", "emoji"], indices = [Index("messageId")])
data class ReactionEntity(
    val messageId: String,
    val senderId: String,
    val emoji: String,
    val at: Long,
)

/**
 * Every wrapped event we've sent, kept until the recipient confirms delivery so it can be
 * re-published if relays dropped it (offline window up to 14 days).
 */
@Entity(tableName = "outbox", indices = [Index("messageId"), Index("acked", "nextAttemptAt")])
data class OutboxEntity(
    @PrimaryKey val eventId: String,
    val messageId: String?,
    val recipientId: String,
    val eventJson: String,
    val createdAt: Long,
    val attempts: Int = 0,
    val nextAttemptAt: Long,
    val acked: Boolean = false,
    val relayAccepted: Int = 0,
)

/** Receive-side gap tracking per sender per conversation, plus our own send counter (senderId = "me"). */
@Entity(tableName = "sequences", primaryKeys = ["conversationId", "senderId"])
data class SequenceEntity(
    val conversationId: String,
    val senderId: String,
    val gapState: String,
    val lastGapSeenAt: Long?,
    val nextSendSeq: Long = 1,
)

@Entity(tableName = "sender_chains", primaryKeys = ["groupId", "senderId"])
data class SenderChainEntity(
    val groupId: String,
    val senderId: String,
    val chainJson: String,
)

@Entity(tableName = "group_members", primaryKeys = ["groupId", "memberId"], indices = [Index("memberId")])
data class GroupMemberEntity(
    val groupId: String,
    val memberId: String,
    val displayName: String,
    val role: String,
    val introducedBy: String?,
)

@Entity(tableName = "processed_events")
data class ProcessedEventEntity(
    @PrimaryKey val eventId: String,
    @ColumnInfo(index = true) val at: Long,
)

/** Messages that arrived before the session or sender key needed to read them. */
@Entity(tableName = "pending_frames", indices = [Index("waitingFor")])
data class PendingFrameEntity(
    @PrimaryKey val eventId: String,
    val waitingFor: String,
    val frameJson: String,
    val fromSign: String,
    val receivedAt: Long,
)

// ───────────────────────── servers ─────────────────────────

@Entity(tableName = "servers")
data class ServerEntity(
    /** Hex of the server's Ed25519 key. */
    @PrimaryKey val id: String,
    val name: String,
    val dhKey: String,
    val inboxKey: String,
    /** PENDING, ACTIVE, DENIED, REMOVED, CLOSED. */
    val status: String,
    /** ServerStateW with every room we may see; null until we're let in. */
    val stateJson: String? = null,
    val epoch: Long = 0,
    val term: Long = 0,
    /** Member whose phone currently hosts. */
    val activeHost: String? = null,
    /** This phone is the active host. */
    val hosting: Boolean = false,
    /** Set on phones able to host: the owner's and the backup's. ServerSecretsW JSON. */
    val secretsJson: String? = null,
    val privateJson: String? = null,
    val lastBeat: Long = 0,
    val syncedAt: Long = 0,
    val note: String? = null,
    val notify: String = "ALL",
    val position: Int = 0,
    val joinedAt: Long,
    /** Invite code while we wait to be let in, so the request can be sent again. */
    val inviteCode: String? = null,
    /** On this server we go by keys of our own, made from ours and the server's, so nobody can tell it's us. */
    @ColumnInfo(defaultValue = "0") val ownKeys: Boolean = false,
    /** Our id there when it isn't our real one. */
    val myId: String? = null,
    /** Name and picture we use there instead of our profile's. */
    val myName: String? = null,
    val myAvatar: ByteArray? = null,
    /** Its owner turned it off. On their own phone it stays that way until they turn it on, elsewhere until a host is heard. Null counts as no: an older version on a linked phone doesn't know it. */
    val turnedOff: Boolean? = null,
    /** Member who keeps it going while no host is there, and when they were last heard. */
    val standIn: String? = null,
    val standBeat: Long? = null,
) {
    val paused: Boolean get() = turnedOff == true
}

/** Epoch keys. roomId is empty for the key everyone on the server holds. */
@Entity(tableName = "server_keys", primaryKeys = ["serverId", "epoch", "roomId"])
data class ServerKeyEntity(val serverId: String, val epoch: Long, val roomId: String, val keyBytes: ByteArray, val at: Long)

/** What was written while no host was there to give it a place in the log: ours, and what others showed us. Gone once it is filed. */
@Entity(tableName = "server_waiting", primaryKeys = ["serverId", "opId"], indices = [Index("serverId", "roomId", "about")])
data class ServerWaitingEntity(
    val serverId: String,
    val opId: String,
    val roomId: String,
    val author: String,
    val authorName: String,
    val at: Long,
    val target: String?,
    /** The message it can't do without: [target], or the start of its thread. */
    val about: String?,
    val body: String,
    val signature: ByteArray,
    /** Ours, and the others were shown it. */
    val said: Boolean = false,
)

/** The rooms' append-only log, the source of truth that syncs. Messages and reactions are derived from it. */
@Entity(
    tableName = "server_log",
    primaryKeys = ["serverId", "roomId", "seq"],
    indices = [Index("serverId", "opId"), Index("serverId", "roomId", "target")],
)
data class ServerLogEntity(
    val serverId: String,
    val roomId: String,
    val seq: Long,
    val opId: String,
    val author: String,
    val authorName: String,
    val at: Long,
    val target: String?,
    val kills: Boolean,
    val body: String,
    val signature: ByteArray?,
    val hash: String,
)

@Entity(tableName = "server_assets", primaryKeys = ["serverId", "assetKey"])
data class ServerAssetEntity(val serverId: String, val assetKey: String, val data: ByteArray, val seq: Long)

/** Secrets of invites made on this phone, so their codes can be shown again. */
@Entity(tableName = "server_invite_codes")
data class InviteCodeEntity(@PrimaryKey val inviteId: String, val serverId: String, val code: String)

@Entity(tableName = "poll_votes", primaryKeys = ["messageId", "senderId", "choice"])
data class PollVoteEntity(val messageId: String, val senderId: String, val choice: Int)

/** One line of the call history. Stays on this phone. */
@Entity(tableName = "calls", indices = [Index("startedAt")])
data class CallEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    /** Who rang: a contact's id, or ours. */
    val callerId: String,
    val incoming: Boolean,
    val video: Boolean,
    /** ANSWERED, MISSED, DECLINED, NO_ANSWER, BUSY or FAILED. */
    val outcome: String,
    val startedAt: Long,
    /** Talking time; 0 when nobody connected. */
    val durationMs: Long,
    val seen: Boolean,
)

// ───────────────────────── things kept on this phone ─────────────────────────

/** A sticker that can be sent anywhere. [id] is the hash of its picture, so the same one is never kept twice. */
@Entity(tableName = "stickers")
data class StickerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val data: ByteArray,
    /** Frames on one sheet, if it moves. */
    val sheet: ByteArray? = null,
    /** MINE, OTHERS or SERVER. */
    val source: String,
    /** Who or where it came from. */
    val origin: String? = null,
    val favourite: Boolean = false,
    val addedAt: Long,
    val usedAt: Long = 0,
)

@Entity(tableName = "clips")
data class ClipEntity(
    @PrimaryKey val id: String,
    val name: String,
    val mime: String,
    val data: ByteArray,
    val durationMs: Long,
    val source: String,
    val favourite: Boolean = false,
    val addedAt: Long,
)

/** A file offered in a chat, and how much of it is here. */
@Entity(tableName = "files", indices = [Index("messageId")])
data class FileEntity(
    /** Fingerprint of the whole file; the same file sent twice is stored once. */
    @PrimaryKey val hash: String,
    val name: String,
    val mime: String,
    val size: Long,
    /** OFFERED, WAITING, LOADING, READY or GONE. */
    val state: String,
    val path: String? = null,
    /** Bytes already here and checked. */
    val done: Long = 0,
    val messageId: String,
    val conversationId: String,
    val updatedAt: Long,
)

/** A message that leaves at [at]. */
@Entity(tableName = "scheduled", indices = [Index("at")])
data class ScheduledEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val text: String,
    /** FxW JSON. */
    val fxJson: String? = null,
    val replyTo: String? = null,
    val threadRoot: String? = null,
    val at: Long,
    val createdAt: Long,
)

// ───────────────────────── a phone and the computers linked to it ─────────────────────────

/** On the phone: a computer that shows this account. Removed ones stay, so they can be told when they turn up again. */
@Entity(tableName = "linked_computers")
data class LinkedComputerEntity(
    @PrimaryKey val id: String,
    val dhKey: String,
    val inboxKey: String,
    val name: String,
    val system: String,
    val version: String = "",
    val addedAt: Long,
    val lastSeen: Long,
    val removedAt: Long? = null,
)

/** On the phone: a row that changed since a computer was linked, written by triggers. See [LinkTables]. */
@Entity(tableName = "link_changes", indices = [Index("part", "key", unique = true)])
data class LinkChangeEntity(@PrimaryKey(autoGenerate = true) val seq: Long = 0, val part: String, val key: String)

/** On the phone: something it did for a computer, so it isn't done a second time. */
@Entity(tableName = "link_done", indices = [Index("at")])
data class LinkDoneEntity(@PrimaryKey val id: String, val value: String, val error: String?, val at: Long)

/** On a computer: something the phone still has to do. */
@Entity(tableName = "link_waiting")
data class LinkWaitingEntity(
    @PrimaryKey(autoGenerate = true) val n: Long = 0,
    val id: String,
    val actJson: String,
    /** The message it sends, if it sends one. */
    val messageId: String? = null,
    val createdAt: Long,
)

/** On a computer: how far its copy has got, and what else it knows of the phone. */
@Entity(tableName = "link_state")
data class LinkStateEntity(@PrimaryKey val name: String, val value: String)

// ───────────────────────── stories ─────────────────────────

/** Something a friend shows, or we do, until [until]. Its files lie under its id, see StoryRepository. */
@Entity(tableName = "stories", indices = [Index("until")])
data class StoryEntity(
    @PrimaryKey val id: String,
    /** A contact's id, or ours. */
    val authorId: String,
    val mine: Boolean,
    val at: Long,
    val until: Long,
    val seen: Boolean = false,
    /** Taken down. The row stays for a while, in case the story itself arrives late. */
    val gone: Boolean = false,
    /** Of ours: who doesn't get it, one id a line. */
    val hidden: String = "",
    /** Body.Story JSON. */
    val body: String,
    /** We gave it a heart. Null counts as no, here and below: an older version on a linked phone doesn't know it. */
    val liked: Boolean? = null,
)

/** Who looked at one of ours. */
@Entity(tableName = "story_views", primaryKeys = ["storyId", "viewerId"])
data class StoryViewEntity(val storyId: String, val viewerId: String, val at: Long, val liked: Boolean? = null)

/** A comment under a story. Its author keeps them and passes them on. */
@Entity(tableName = "story_notes", indices = [Index("storyId")])
data class StoryNoteEntity(
    @PrimaryKey val id: String,
    val storyId: String,
    /** Whose story it is: only they decide what stands under it. */
    val authorId: String,
    /** A contact's id or ours. Null: somebody we don't know, who goes by [name]. */
    val byId: String?,
    val name: String,
    val at: Long,
    val text: String,
    /** Taken back. The row stays as long as the story, in case the comment itself arrives late. */
    val gone: Boolean = false,
    /** The mark of a writer we don't know, so that they can be named in a comment. */
    val byTag: String? = null,
    /** Who is named in it, as JSON of TagW. */
    val tags: String? = null,
)

/** One of our own photos of the day. It stays with us when everybody else's copy is gone, with its files under its id as for a story. */
@Entity(tableName = "kept_photos", indices = [Index("day")])
data class KeptPhotoEntity(
    @PrimaryKey val id: String,
    /** Counted as in StreakW. */
    val day: Long,
    val at: Long,
    /** Body.Story JSON. */
    val body: String,
)

/** Somebody's days with a photo, see StreakW. [id] is a contact's or ours. */
@Entity(tableName = "streaks")
data class StreakEntity(@PrimaryKey val id: String, val fromDay: Long, val log: String, val best: Int, val seen: Int)
