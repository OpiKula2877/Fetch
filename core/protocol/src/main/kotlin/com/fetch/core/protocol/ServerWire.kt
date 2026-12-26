package com.fetch.core.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Discord-style permission bits. The owner always has all of them. */
object Perm {
    const val VIEW = 1L shl 0
    const val SEND = 1L shl 1
    const val ATTACH = 1L shl 2
    const val REACT = 1L shl 3
    const val POLLS = 1L shl 4
    const val MENTION_ALL = 1L shl 5
    const val SPEAK = 1L shl 6
    const val INVITE = 1L shl 10
    const val APPROVE = 1L shl 11
    const val MANAGE_MESSAGES = 1L shl 12
    const val MANAGE_ROOMS = 1L shl 13
    const val MANAGE_ROLES = 1L shl 14
    const val MANAGE_EMOJI = 1L shl 15
    const val MANAGE_SERVER = 1L shl 16
    const val KICK = 1L shl 17
    const val BAN = 1L shl 18
    const val MANAGE_BOTS = 1L shl 19

    /** Up to 1.3.2 there were nukes. Older members still look at this right, so nothing else may take its place. */
    const val NUKE = 1L shl 20
    /** Colours, banner, background and picture, without the right to rename the server. */
    const val CHANGE_LOOK = 1L shl 21
    const val EVENTS = 1L shl 22
    const val MANAGE_SOUNDS = 1L shl 23

    const val ALL = (1L shl 24) - 1
    const val DEFAULT = VIEW or SEND or ATTACH or REACT or POLLS or SPEAK
    /** Bits a room may override per role. Everything else is server-wide. */
    const val ROOM_SCOPED = VIEW or SEND or ATTACH or REACT or POLLS or MENTION_ALL or SPEAK or MANAGE_MESSAGES
    /** Bits that can be set for a single person. Who sees a room decides who holds its key, so that stays with roles. */
    const val PERSONAL = ALL and VIEW.inv()
}

@Serializable
data class RoleW(
    val id: String,
    @SerialName("n") val name: String,
    /** ARGB, or 0 for "no colour". */
    @SerialName("c") val color: Long = 0,
    /** Higher outranks lower. The everyone role is always 0. */
    @SerialName("p") val position: Int = 0,
    @SerialName("a") val permissions: Long = 0,
    /** Second colour: names run from [color] to this one. 0 for a plain name. */
    @SerialName("c2") val color2: Long = 0,
) {
    companion object { const val EVERYONE = "everyone" }
}

@Serializable
data class OverrideW(@SerialName("a") val allow: Long = 0, @SerialName("d") val deny: Long = 0)

@Serializable
enum class RoomKind { TEXT, VOICE, FORUM }

@Serializable
data class RoomW(
    val id: String,
    @SerialName("n") val name: String,
    @SerialName("k") val kind: RoomKind = RoomKind.TEXT,
    @SerialName("t") val topic: String = "",
    @SerialName("c") val category: String = "",
    @SerialName("p") val position: Int = 0,
    /** Minimum seconds between two messages of one member; 0 = off. */
    @SerialName("s") val slowmode: Int = 0,
    @SerialName("o") val overrides: Map<String, OverrideW> = emptyMap(),
)

@Serializable
data class MemberW(
    @SerialName("i") val identity: IdentityW,
    @SerialName("n") val name: String,
    @SerialName("r") val roles: List<String> = emptyList(),
    @SerialName("j") val joinedAt: Long = 0,
    /** Set for this person alone, on top of their roles. */
    @SerialName("a") val allow: Long = 0,
    @SerialName("d") val deny: Long = 0,
    @SerialName("b") val badges: List<String> = emptyList(),
) {
    val id: String get() = identity.sign
}

/** How a server looks beyond its accent. Unknown keys are drawn as nothing. */
@Serializable
data class LookW(
    /** Second colour, or 0. */
    @SerialName("c2") val accent2: Long = 0,
    /** Behind every room: a preset's key, "image" for the `backdrop` picture, or empty. */
    @SerialName("bg") val backdrop: String = "",
    /** Drawn where a banner would be while there is none. */
    @SerialName("pt") val pattern: String = "",
)

/** A room only some members may see. Its name and settings travel under the room's own key. */
@Serializable
data class SealedRoomW(val id: String, @SerialName("d") val data: Bytes)

/**
 * Everything members need to know about a server. The host raises [version] on every change
 * and signs it by sending it inside a cast or an envelope from the server's own identity.
 */
@Serializable
data class ServerStateW(
    /** The server's public keys; `identity.sign` is the server id. */
    @SerialName("i") val identity: IdentityW,
    @SerialName("v") val version: Long,
    @SerialName("n") val name: String,
    @SerialName("a") val about: String = "",
    @SerialName("c") val accent: Long = 0,
    @SerialName("ow") val owner: String,
    /** Member whose phone may take over when the owner's is gone. */
    @SerialName("bk") val backup: String? = null,
    /** The server key's signature over [backup]: proof for anyone that this phone may host. */
    @SerialName("bc") val backupCert: Bytes? = null,
    /** Asked to be backup, not answered yet. */
    @SerialName("bi") val backupInvited: String? = null,
    @SerialName("ro") val roles: List<RoleW>,
    @SerialName("rm") val rooms: List<RoomW>,
    @SerialName("sr") val sealedRooms: List<SealedRoomW> = emptyList(),
    @SerialName("m") val members: List<MemberW>,
    @SerialName("lk") val look: LookW = LookW(),
    @SerialName("bt") val bots: List<BotW> = emptyList(),
    /** Only members: nobody can be invited and no code lets anybody in. */
    @SerialName("om") val onlyMembers: Boolean = false,
    @SerialName("lv") val levels: LevelsW = LevelsW(),
    @SerialName("bd") val badges: List<BadgeW> = emptyList(),
    /** What the hosting phone understands. A phone on 1.0.0 doesn't know this field and drops it: 0. */
    @SerialName("hf") val features: Int = 0,
) {
    val id: String get() = identity.sign
    fun member(id: String) = members.firstOrNull { it.id == id }
    fun room(id: String) = rooms.firstOrNull { it.id == id }
    fun bot(id: String) = bots.firstOrNull { it.id == id }
}

/**
 * One line of a room's append-only log. The host assigns [seq] and [at]; the author signs the
 * body, so not even the host can put words in a member's mouth.
 */
@Serializable
data class LogEntryW(
    @SerialName("q") val seq: Long,
    @SerialName("o") val opId: String,
    @SerialName("u") val author: String,
    @SerialName("n") val authorName: String,
    @SerialName("t") val at: Long,
    /** Message this entry changes, or `asset:<key>`; null for a new message. */
    @SerialName("g") val target: String? = null,
    /** True when this entry erases earlier content of the same target (delete, replaced asset). */
    @SerialName("k") val kills: Boolean = false,
    /** Serialized [Body]; empty once erased. */
    @SerialName("b") val body: String,
    @SerialName("s") val signature: Bytes? = null,
) {
    val erased: Boolean get() = body.isEmpty()
    fun erase() = copy(body = "", signature = null)
}

@Serializable
data class InviteW(
    val id: String,
    /** sha256 of the code's secret. The secret itself never leaves the creator and the guest. */
    @SerialName("h") val tokenHash: String,
    @SerialName("by") val createdBy: String,
    @SerialName("at") val createdAt: Long,
    @SerialName("ex") val expiresAt: Long = 0,
    @SerialName("mx") val maxUses: Int = 1,
    @SerialName("us") val uses: Int = 0,
    @SerialName("rv") val revoked: Boolean = false,
) {
    fun usable(now: Long) = !revoked && (expiresAt == 0L || now < expiresAt) && (maxUses == 0 || uses < maxUses)
}

@Serializable
data class JoinRequestW(
    @SerialName("i") val identity: IdentityW,
    @SerialName("n") val name: String,
    @SerialName("v") val inviteId: String,
    @SerialName("at") val at: Long,
) {
    val id: String get() = identity.sign
}

@Serializable
data class BanW(val id: String, @SerialName("n") val name: String, @SerialName("at") val at: Long)

/** What only the hosting phones know. */
@Serializable
data class HostPrivateW(
    @SerialName("b") val bans: List<BanW> = emptyList(),
    @SerialName("i") val invites: List<InviteW> = emptyList(),
    @SerialName("r") val requests: List<JoinRequestW> = emptyList(),
    /** Recently handled requests, so a phone taking over doesn't carry them out a second time. */
    @SerialName("h") val handled: List<String> = emptyList(),
    /** Whose access was revoked and when: codes made before that don't let them back in. */
    @SerialName("o") val revoked: Map<String, Long> = emptyMap(),
    @SerialName("bt") val bots: List<BotKitW> = emptyList(),
)

/** One epoch of keys. Kicking someone, or taking a room away from them, starts a new epoch. */
@Serializable
data class KeysW(
    @SerialName("e") val epoch: Long,
    @SerialName("k") val serverKey: Bytes,
    /** Room id -> key, only for rooms that not everyone can see. */
    @SerialName("r") val roomKeys: Map<String, Bytes> = emptyMap(),
)

@Serializable
data class HeadW(@SerialName("q") val seq: Long, @SerialName("h") val root: String? = null)

// ───────────────────────── member -> host ─────────────────────────

@Serializable
data class UpW(val id: String, val op: ServerOp)

@Serializable
sealed class ServerOp {
    @Serializable @SerialName("join")
    data class Join(val name: String, val token: Bytes) : ServerOp()

    @Serializable @SerialName("post")
    data class Post(@SerialName("r") val room: String, @SerialName("b") val body: String, @SerialName("s") val signature: Bytes) : ServerOp()

    @Serializable @SerialName("edit_server")
    data class EditServer(val name: String, val about: String, val accent: Long, val look: LookW? = null) : ServerOp()

    @Serializable @SerialName("put_room")
    data class PutRoom(val room: RoomW) : ServerOp()

    @Serializable @SerialName("del_room")
    data class DeleteRoom(val id: String) : ServerOp()

    @Serializable @SerialName("put_role")
    data class PutRole(val role: RoleW) : ServerOp()

    @Serializable @SerialName("del_role")
    data class DeleteRole(val id: String) : ServerOp()

    @Serializable @SerialName("set_roles")
    data class SetRoles(val member: String, val roles: List<String>) : ServerOp()

    /** What one person may and may not do, whatever their roles say. */
    @Serializable @SerialName("set_perms")
    data class SetPerms(val member: String, @SerialName("a") val allow: Long, @SerialName("d") val deny: Long) : ServerOp()

    @Serializable @SerialName("only_members")
    data class OnlyMembers(val on: Boolean) : ServerOp()

    @Serializable @SerialName("levels")
    data class SetLevels(val levels: LevelsW) : ServerOp()

    @Serializable @SerialName("put_badge")
    data class PutBadge(val badge: BadgeW) : ServerOp()

    @Serializable @SerialName("del_badge")
    data class DeleteBadge(val id: String) : ServerOp()

    @Serializable @SerialName("set_badges")
    data class SetBadges(val member: String, val badges: List<String>) : ServerOp()

    @Serializable @SerialName("kick")
    data class Kick(val member: String, val ban: Boolean = false) : ServerOp()

    @Serializable @SerialName("unban")
    data class Unban(val member: String) : ServerOp()

    @Serializable @SerialName("leave")
    data object Leave : ServerOp()

    @Serializable @SerialName("rename")
    data class Rename(val name: String) : ServerOp()

    @Serializable @SerialName("invite")
    data class PutInvite(val invite: InviteW) : ServerOp()

    @Serializable @SerialName("uninvite")
    data class RevokeInvite(val id: String) : ServerOp()

    @Serializable @SerialName("decide")
    data class Decide(val member: String, val approve: Boolean) : ServerOp()

    @Serializable @SerialName("backup")
    data class SetBackup(val member: String?) : ServerOp()

    @Serializable @SerialName("backup_ok")
    data class AnswerBackup(val accept: Boolean) : ServerOp()

    @Serializable @SerialName("close")
    data object Close : ServerOp()

    /** Creates or replaces a bot. [key] is its private key, sent once when it is new. */
    @Serializable @SerialName("put_bot")
    data class PutBot(val bot: BotW, val rules: List<BotRuleW>, val key: Bytes? = null) : ServerOp()

    @Serializable @SerialName("del_bot")
    data class DeleteBot(val id: String) : ServerOp()

    /** Runs what a saved rule says right now, to see how it looks. */
    @Serializable @SerialName("try_bot")
    data class TryRule(val bot: String, val rule: String) : ServerOp()

    // Sync
    @Serializable @SerialName("sync")
    data class Sync(@SerialName("h") val heads: Map<String, Long>, @SerialName("v") val stateVersion: Long, @SerialName("e") val epoch: Long) : ServerOp()

    @Serializable @SerialName("fetch")
    data class Fetch(@SerialName("r") val room: String, val from: Long, val to: Long) : ServerOp()

    @Serializable @SerialName("buckets")
    data class Buckets(@SerialName("r") val room: String) : ServerOp()

    /** The owner's phone is back, holds everything up to [heads] and wants to host again. */
    @Serializable @SerialName("takeback")
    data class TakeBack(@SerialName("h") val heads: Map<String, Long>) : ServerOp()
}

// ───────────────────────── host -> one member ─────────────────────────

@Serializable
sealed class ServerDown {
    @Serializable @SerialName("welcome")
    data class Welcome(val state: ServerStateW, val keys: KeysW, val term: Long, val host: String) : ServerDown()

    @Serializable @SerialName("denied")
    data class JoinDenied(val reason: String, /** Proof that a stand-in may say so: whoever knocks doesn't know the server yet. */ @SerialName("c") val cert: Bytes? = null) : ServerDown()

    @Serializable @SerialName("keys")
    data class Keys(val keys: KeysW, val state: ServerStateW, val term: Long, val host: String) : ServerDown()

    @Serializable @SerialName("log")
    data class Log(@SerialName("r") val room: String, @SerialName("e") val entries: List<LogEntryW>) : ServerDown()

    @Serializable @SerialName("done")
    data class SyncDone(@SerialName("h") val heads: Map<String, HeadW>, @SerialName("v") val stateVersion: Long) : ServerDown()

    @Serializable @SerialName("hashes")
    data class BucketHashes(@SerialName("r") val room: String, @SerialName("h") val hashes: List<String>, val head: Long) : ServerDown()

    @Serializable @SerialName("rejected")
    data class Rejected(val op: String, val reason: String) : ServerDown()

    @Serializable @SerialName("removed")
    data class Removed(val reason: String) : ServerDown()

    /** Open invites and join requests, for members who may handle them. */
    @Serializable @SerialName("admin")
    data class Admin(val data: HostPrivateW) : ServerDown()

    /** Since 1.4.2, from a member to the stand-in: send me what I lack. [heads]: up to where nothing is missing, per room. */
    @Serializable @SerialName("want")
    data class Want(@SerialName("h") val heads: Map<String, Long>) : ServerDown()

    /** Since 1.4.2, the stand-in's answer next to [Log]: posts no host has seen yet. */
    @Serializable @SerialName("loose")
    data class Loose(@SerialName("r") val room: String, @SerialName("e") val entries: List<LogEntryW>) : ServerDown()

    /** Everything needed to host: sent to the backup, and back to the owner on hand-over. */
    @Serializable @SerialName("kit")
    data class Kit(
        val secrets: ServerSecretsW,
        val private: HostPrivateW,
        val keys: KeysW,
        val state: ServerStateW,
        val term: Long,
        /** Set on hand-over: the receiver hosts from now on, starting with these last entries. */
        val handover: Boolean = false,
        val tail: Map<String, List<LogEntryW>> = emptyMap(),
        /** Orders kits: only the newest one counts. */
        val at: Long = 0,
    ) : ServerDown()
}

/** Private halves of a server's receiving keys. */
@Serializable
data class InboxKeysW(val dh: Bytes, val inbox: Bytes)

/**
 * Private keys of a server. [sign] is the root of trust and never leaves the owner's phone; a
 * backup gets the receiving keys only and signs with its own identity plus the owner's certificate.
 * Dropping a backup replaces [current], so it can't read what members send from then on.
 */
@Serializable
data class ServerSecretsW(
    val sign: Bytes? = null,
    val current: InboxKeysW,
    val previous: List<InboxKeysW> = emptyList(),
)

// ───────────────────────── to everyone ─────────────────────────

@Serializable
sealed class ServerCast {
    @Serializable @SerialName("log")
    data class Log(@SerialName("r") val room: String, @SerialName("e") val entries: List<LogEntryW>) : ServerCast()

    /** Log entries of a private room, encrypted again with that room's key. */
    @Serializable @SerialName("slog")
    data class SealedLog(@SerialName("r") val room: String, @SerialName("d") val data: Bytes) : ServerCast()

    @Serializable @SerialName("state")
    data class State(val state: ServerStateW) : ServerCast()

    @Serializable @SerialName("beat")
    data class Beat(val host: String, @SerialName("h") val heads: Map<String, Long>, @SerialName("v") val stateVersion: Long, /** Since 1.4.0: the last one, the owner turned the server off. */ val off: Boolean = false) : ServerCast()

    // From members, not stored by relays:
    @Serializable @SerialName("typing")
    data class Typing(@SerialName("r") val room: String, val active: Boolean) : ServerCast()

    @Serializable @SerialName("here")
    data class Here(val online: Boolean) : ServerCast()

    /** Sitting in a voice room, or just left it. Repeated while there, so a phone that vanished drops out. */
    @Serializable @SerialName("voice")
    data class Voice(@SerialName("r") val room: String, @SerialName("g") val tag: String, @SerialName("on") val inside: Boolean) : ServerCast()

    /** "Who is hosting?" The active host answers with a beat. */
    @Serializable @SerialName("probe")
    data object Probe : ServerCast()

    // Since 1.4.2, for the time no host is there. A stand-in decides nothing: members show each other what they write, each
    // by their own copy of the rules, and the host files it all once it is back.

    /** A member keeps the server going, or stops. Repeated like a beat. [fresh]: just started, so others hear of it. */
    @Serializable @SerialName("stand")
    data class Stand(val on: Boolean, @SerialName("h") val heads: Map<String, Long> = emptyMap(), val fresh: Boolean = false) : ServerCast()

    /** Posts no host has seen yet, signed by their authors and without a place in the log. Kept by relays. */
    @Serializable @SerialName("loose")
    data class Loose(@SerialName("r") val room: String, @SerialName("e") val entries: List<LogEntryW>) : ServerCast()

    /** The same for a private room, encrypted again with that room's key. */
    @Serializable @SerialName("sloose")
    data class SealedLoose(@SerialName("r") val room: String, @SerialName("d") val data: Bytes) : ServerCast()

    /** The stand-in has these posts. */
    @Serializable @SerialName("took")
    data class Took(@SerialName("o") val ops: List<String>) : ServerCast()
}

@Serializable
data class CastFrame(
    /** Ed25519 key of the sender: the server itself, or a member for typing and presence. */
    @SerialName("f") val from: String,
    @SerialName("m") val term: Long,
    @SerialName("t") val at: Long,
    @SerialName("b") val body: String,
    @SerialName("s") val signature: Bytes,
)
