package com.fetch.core.model

/** Public half of somebody's Fetch identity. All keys are 32 raw bytes, hex-encoded here. */
data class PublicIdentity(
    /** Ed25519 signing key; also the stable id of a person in Fetch. */
    val signKey: String,
    /** X25519 static key for envelopes and session setup. */
    val dhKey: String,
    /** secp256k1 x-only key used as the Nostr `p` tag to reach this person. */
    val inboxKey: String,
)

enum class PresenceStatus { ONLINE, IDLE, DND, INVISIBLE, OFFLINE }

data class Profile(
    val displayName: String,
    val about: String = "",
    val avatar: ByteArray? = null,
    val status: PresenceStatus = PresenceStatus.ONLINE,
    val look: ProfileLook = ProfileLook(),
    val banner: ByteArray? = null,
    /** Moving picture: frames on one sheet, see Motion in the design system. [avatar] is its first frame. */
    val motion: ByteArray? = null,
) {
    override fun equals(other: Any?) = other is Profile && other.displayName == displayName &&
        other.about == about && other.status == status && other.avatar.contentEqualsNullable(avatar) &&
        other.look == look && other.banner.contentEqualsNullable(banner) && other.motion.contentEqualsNullable(motion)
    override fun hashCode() = displayName.hashCode() * 31 + about.hashCode()
}

/** Still or moving line around a profile picture. */
enum class PictureFrame { NONE, RING, PULSE, ORBIT, DIAL, GLITCH, CLOUDS, FLAMES, ESSENCE, LIGHTNING, PETALS, STARS }

/** Drawn over a profile's banner. */
enum class ProfileEffect { NONE, STATIC, RAIN, SWEEP, DUST, GLITCH }

/** How somebody's profile looks to others. Colours are ARGB; 0 means none. */
data class ProfileLook(
    val accent: Long = 0,
    val accent2: Long = 0,
    val frame: PictureFrame = PictureFrame.NONE,
    val effect: ProfileEffect = ProfileEffect.NONE,
    /** Key of the pattern or creature in the banner. Empty is the pattern everybody starts with. */
    val banner: String = "",
    /** Days of the [Rank] they picked, [Rank.HIGHEST] or [Rank.HIDDEN]. */
    val rank: Int = Rank.HIGHEST,
) {
    val plain: Boolean get() = this == ProfileLook()
}

enum class ContactState { INCOMING_REQUEST, OUTGOING_REQUEST, ACCEPTED, BLOCKED, ARCHIVED }

data class Contact(
    val id: String,
    val identity: PublicIdentity,
    val displayName: String,
    val about: String,
    val avatar: ByteArray?,
    val state: ContactState,
    val verified: Boolean,
    val safetyCode: String,
    val presence: PresenceStatus,
    val lastSeen: Long?,
    val addedAt: Long,
    /** Display name of the group admin who introduced this person, when they were not added directly. */
    val introducedBy: String? = null,
    val look: ProfileLook = ProfileLook(),
    val banner: ByteArray? = null,
    val motion: ByteArray? = null,
    /** The name they gave themselves; [displayName] may be a nickname of ours. */
    val realName: String = displayName,
) {
    override fun equals(other: Any?) = other is Contact && other.realName == realName && other.id == id && other.state == state &&
        other.displayName == displayName && other.verified == verified && other.presence == presence &&
        other.lastSeen == lastSeen && other.avatar.contentEqualsNullable(avatar) && other.about == about &&
        other.look == look && other.banner.contentEqualsNullable(banner) && other.motion.contentEqualsNullable(motion)
    override fun hashCode() = id.hashCode()
}

enum class ConversationType { DIRECT, GROUP, ROOM, /** Notes to ourselves, on this phone only. */ SELF }

data class Conversation(
    val id: String,
    val type: ConversationType,
    val title: String,
    val avatar: ByteArray?,
    val lastMessage: String?,
    val lastMessageAt: Long,
    val lastMessageMine: Boolean,
    val unread: Int,
    val muted: Boolean,
    val pinned: Boolean,
    val disappearingSeconds: Long,
    val peerId: String?,
    val typing: List<String> = emptyList(),
    val presence: PresenceStatus? = null,
    /** A group we are no longer in. */
    val left: Boolean = false,
) {
    override fun equals(other: Any?) = other is Conversation && other.left == left && other.id == id && other.title == title &&
        other.lastMessage == lastMessage && other.lastMessageAt == lastMessageAt && other.unread == unread &&
        other.muted == muted && other.pinned == pinned && other.typing == typing && other.presence == presence &&
        other.disappearingSeconds == disappearingSeconds && other.avatar.contentEqualsNullable(avatar)
    override fun hashCode() = id.hashCode()
}

enum class MessageKind { TEXT, VOICE, IMAGE, FILE, SYSTEM, POLL, STICKER }

enum class DeliveryState { SENDING, SENT, DELIVERED, READ, FAILED, RECEIVED }

enum class SystemEvent { SCREENSHOT, DISAPPEARING_CHANGED, MEMBER_ADDED, MEMBER_REMOVED, MEMBER_LEFT, KEY_CHANGED, GROUP_CREATED, VERIFIED, CALL, CALL_MISSED, BACKGROUND, LEVEL_UP }

data class Reaction(val emoji: String, val senderIds: List<String>)

data class Attachment(
    val mime: String,
    val size: Long,
    val durationMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    /** Local file path once available. */
    val localPath: String? = null,
    /** Blossom URL when the blob was uploaded instead of sent inline. */
    val remoteUrl: String? = null,
    val sha256: String? = null,
    val key: String? = null,
    val waveform: List<Int>? = null,
    /** The same for photos that were sent at once. */
    val pack: String? = null,
)

data class Message(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val senderName: String,
    val mine: Boolean,
    val kind: MessageKind,
    val body: String,
    val createdAt: Long,
    val editedAt: Long? = null,
    val deleted: Boolean = false,
    val state: DeliveryState,
    val replyToId: String? = null,
    val replyPreview: String? = null,
    val replyAuthor: String? = null,
    val threadRootId: String? = null,
    val threadCount: Int = 0,
    val reactions: List<Reaction> = emptyList(),
    val expiresAt: Long? = null,
    val attachment: Attachment? = null,
    val system: SystemEvent? = null,
    val title: String? = null,
    val poll: Poll? = null,
    val sticker: String? = null,
    val pinned: Boolean = false,
    val lastReplyAt: Long? = null,
    val effect: MessageEffect? = null,
    val forwarded: Boolean = false,
    /** A message that burned after everybody had read it, and when. */
)

/** What a message does beyond showing its words. The kinds are in :core:protocol, because they travel. */
interface MessageEffect

data class Poll(
    val question: String,
    val options: List<PollOption>,
    val multi: Boolean,
    val closesAt: Long,
    val voters: Int,
) {
    val myChoices: List<Int> get() = options.indices.filter { options[it].mine }
}

data class PollOption(val text: String, val votes: Int, val mine: Boolean)

data class GroupMember(
    val id: String,
    val displayName: String,
    val role: GroupRole,
    val verified: Boolean,
    val introducedBy: String?,
)

enum class GroupRole { OWNER, ADMIN, MEMBER }

enum class RelayState { CONNECTING, CONNECTED, DISCONNECTED, FAILED, /** Fine, but not needed while nobody looks. */ RESTING }

data class RelayStatus(val url: String, val state: RelayState, val latencyMs: Long?, val lastError: String? = null)

private fun ByteArray?.contentEqualsNullable(o: ByteArray?) =
    if (this == null) o == null else o != null && contentEquals(o)
