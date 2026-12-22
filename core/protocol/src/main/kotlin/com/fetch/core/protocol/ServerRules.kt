package com.fetch.core.protocol

/** The host said no. [message] is shown to the person who asked. */
class Denied(message: String) : Exception(message)

/** Everything the host decides about a server, as pure functions so every rule can be unit-tested. */
object ServerRules {
    /** Pseudo-room holding pictures: emoji, stickers, icon, banner, avatars. Everyone can read it. */
    const val ASSETS = "assets"
    const val MAX_MEMBERS = 500
    const val MAX_REVOKED = 500
    const val MAX_ROOMS = 100
    const val MAX_ROLES = 50
    const val MAX_NAME = 48
    const val MAX_TEXT = 8_000
    const val MAX_BADGES = 40
    /** What this version can host; see [ServerStateW.features]. */
    const val FEATURES = 1
    /** Points of all members, written by the host itself. */
    const val SCORES = "scores"

    // ───────────────────────── permissions ─────────────────────────

    fun permissions(s: ServerStateW, memberId: String): Long {
        if (memberId == s.owner) return Perm.ALL
        val m = s.member(memberId) ?: return 0
        val byRole = s.roles.filter { it.id == RoleW.EVERYONE || it.id in m.roles }.fold(0L) { acc, r -> acc or r.permissions }
        val p = (byRole and (m.deny and Perm.PERSONAL).inv()) or (m.allow and Perm.PERSONAL)
        // Whoever may change the server may change its looks.
        return if (p and Perm.MANAGE_SERVER != 0L && m.deny and Perm.CHANGE_LOOK == 0L) p or Perm.CHANGE_LOOK else p
    }

    /** Server permissions with the room's overrides applied, in Discord's order: everyone first, then roles. */
    fun permissionsIn(s: ServerStateW, memberId: String, room: RoomW): Long {
        if (memberId == s.owner) return Perm.ALL
        val m = s.member(memberId) ?: return 0
        // A personal "no" holds in every room, whatever the room allows its roles.
        val p = applyOverrides(permissions(s, memberId), room, m.roles) and (m.deny and Perm.PERSONAL).inv()
        if (p and Perm.VIEW != 0L) return p
        // The backup phone stores every room, so pretending otherwise would be a lie.
        return if (memberId == s.backup) Perm.VIEW else 0
    }

    private fun applyOverrides(base: Long, room: RoomW, roles: List<String>): Long {
        var p = base
        room.overrides[RoleW.EVERYONE]?.let { p = (p and it.deny.inv()) or it.allow }
        val mine = room.overrides.filterKeys { it != RoleW.EVERYONE && it in roles }.values
        p = p and mine.fold(0L) { a, o -> a or o.deny }.inv()
        return p or mine.fold(0L) { a, o -> a or o.allow }
    }

    fun can(s: ServerStateW, memberId: String, perm: Long) = permissions(s, memberId) and perm != 0L
    fun canIn(s: ServerStateW, memberId: String, room: RoomW, perm: Long) = permissionsIn(s, memberId, room) and perm != 0L

    /** Visible to every member there is or could be, so it needs no key of its own. */
    fun isPublic(s: ServerStateW, room: RoomW): Boolean {
        val everyone = s.roles.firstOrNull { it.id == RoleW.EVERYONE }?.permissions ?: 0
        return applyOverrides(everyone, room, emptyList()) and Perm.VIEW != 0L &&
            room.overrides.none { (role, o) -> role != RoleW.EVERYONE && o.deny and Perm.VIEW != 0L }
    }

    fun privateRooms(s: ServerStateW): List<RoomW> = s.rooms.filterNot { isPublic(s, it) }

    /** Private rooms whose keys this member must hold. */
    fun privateAccess(s: ServerStateW, memberId: String): Set<String> =
        privateRooms(s).filter { canIn(s, memberId, it, Perm.VIEW) }.map { it.id }.toSet()

    fun canView(s: ServerStateW, memberId: String, roomId: String): Boolean =
        if (roomId == ASSETS) s.member(memberId) != null else s.room(roomId)?.let { canIn(s, memberId, it, Perm.VIEW) } == true

    /** Position of the member's highest role. The owner outranks everyone. */
    fun rank(s: ServerStateW, memberId: String): Int {
        if (memberId == s.owner) return Int.MAX_VALUE
        val m = s.member(memberId) ?: return -1
        return s.roles.filter { it.id in m.roles }.maxOfOrNull { it.position } ?: 0
    }

    /** True if somebody who could read something before can't any more: the old keys must die. */
    fun needsRotation(before: ServerStateW, after: ServerStateW): Boolean = before.members.any { m ->
        after.member(m.id) == null ||
            after.rooms.any { r -> before.room(r.id) != null && canView(before, m.id, r.id) && !canView(after, m.id, r.id) }
    }

    // ───────────────────────── posts ─────────────────────────

    data class Target(val author: String, val erased: Boolean, val poll: Body.Poll? = null, val threadRoot: String? = null)

    fun targetOf(b: Body): String? = when (b) {
        is Body.Edit -> b.target
        is Body.Delete -> b.target
        is Body.React -> b.target
        is Body.Vote -> b.target
        is Body.Pin -> b.target
        is Body.Asset -> "asset:" + b.key
        else -> null
    }

    fun kills(b: Body) = b is Body.Delete || b is Body.Asset

    /** Throws [Denied] unless [actor] may add [body] to the room right now. */
    fun checkPost(s: ServerStateW, actor: String, roomId: String, body: Body, target: Target?, lastPostAt: Long?, now: Long) {
        s.member(actor) ?: throw Denied("You're not on this server")
        if (roomId == ASSETS) return checkAsset(s, actor, body as? Body.Asset ?: throw Denied("That doesn't belong here"))
        val room = s.room(roomId) ?: throw Denied("That room is gone")
        val p = permissionsIn(s, actor, room)
        fun need(bit: Long, what: String) { if (p and bit == 0L) throw Denied(what) }
        need(Perm.VIEW, "That room is gone")
        fun live(): Target = target?.takeIf { !it.erased } ?: throw Denied("That message is gone")
        fun fresh(size: Int, thread: String?) {
            need(Perm.SEND, "You can't write in #${room.name}")
            if (size > MAX_TEXT) throw Denied("That message is too long")
            if (thread != null && target == null) throw Denied("That thread is gone")
            if (room.slowmode > 0 && p and Perm.MANAGE_MESSAGES == 0L && lastPostAt != null) {
                val wait = room.slowmode - (now - lastPostAt) / 1000
                if (wait > 0) throw Denied("Slow mode: wait ${wait}s")
            }
        }
        when (body) {
            is Body.Text -> {
                fresh(body.text.length, body.threadRoot)
                if (body.text.isBlank()) throw Denied("Message is empty")
                if (room.kind == RoomKind.FORUM && body.threadRoot == null && body.title.isNullOrBlank()) throw Denied("Posts need a title")
                if ((body.title?.length ?: 0) > 120) throw Denied("That title is too long")
                when (val fx = body.fx) {
                    is Fx.Nuke -> {
                        need(Perm.NUKE, "You can't use a nuke here")
                        if (body.threadRoot != null || !Blasts.plausible(fx.at, now)) throw Denied("That nuke's clock is off")
                    }
                    is Fx.Sweep -> need(Perm.NUKE, "You can't turn back time here")
                    is Fx.Event -> need(Perm.EVENTS, "You can't plan events here")
                    is Fx.Burn -> throw Denied("Messages that burn only work in chats and groups")
                    else -> Unit
                }
                if ((body.fxw?.data?.length ?: 0) > MAX_TEXT * 4) throw Denied("That message is too long")
            }
            is Body.Media -> {
                fresh(body.caption.length, body.threadRoot)
                need(Perm.ATTACH, "You can't send files in #${room.name}")
                if (room.kind == RoomKind.FORUM && body.threadRoot == null) throw Denied("Write a post first, then add photos to it")
            }
            is Body.Sticker -> fresh(body.name.length, body.threadRoot)
            is Body.Poll -> {
                fresh(body.question.length + body.options.sumOf { it.length }, null)
                need(Perm.POLLS, "You can't start polls in #${room.name}")
                if (room.kind == RoomKind.FORUM) throw Denied("Polls go in text rooms")
                if (body.question.isBlank() || body.options.size !in 2..10 || body.options.any { it.isBlank() }) throw Denied("A poll needs a question and 2 to 10 answers")
            }
            is Body.Edit -> {
                if (live().author != actor) throw Denied("You can only edit your own messages")
                if (body.text.isBlank() || body.text.length > MAX_TEXT) throw Denied("Message is empty or too long")
            }
            is Body.Delete -> if (live().author != actor) need(Perm.MANAGE_MESSAGES, "You can only delete your own messages")
            is Body.React -> {
                live()
                if (!body.remove) need(Perm.REACT, "You can't react in #${room.name}")
                if (body.emoji.length > 40) throw Denied("That's not an emoji")
            }
            is Body.Vote -> {
                val poll = live().poll ?: throw Denied("That's not a poll")
                if (poll.closesAt in 1..now) throw Denied("That poll is closed")
                if (body.options.any { it !in poll.options.indices } || body.options.distinct().size != body.options.size) throw Denied("No such answer")
                if (!poll.multi && body.options.size > 1) throw Denied("Pick one answer")
            }
            is Body.Pin -> { live(); need(Perm.MANAGE_MESSAGES, "You can't pin messages") }
            else -> throw Denied("Rooms don't support that")
        }
    }

    private val ASSET_NAME = Regex("[a-z0-9_]{2,24}")

    private fun checkAsset(s: ServerStateW, actor: String, a: Body.Asset) {
        val name = a.key.substringAfter(':', "")
        val limit = when (a.key.substringBefore(':')) {
            "emoji", "sticker" -> {
                if (!can(s, actor, Perm.MANAGE_EMOJI)) throw Denied("You can't change emoji")
                if (!ASSET_NAME.matches(name)) throw Denied("Names use 2 to 24 of a-z, 0-9 and _")
                if (a.key.startsWith("emoji")) 24 * 1024 else 64 * 1024
            }
            "sound" -> {
                if (!can(s, actor, Perm.MANAGE_SOUNDS)) throw Denied("You can't change sounds")
                if (!ASSET_NAME.matches(name)) throw Denied("Names use 2 to 24 of a-z, 0-9 and _")
                48 * 1024
            }
            "icon", "banner", "backdrop" -> {
                if (name.isNotEmpty() || !can(s, actor, Perm.CHANGE_LOOK)) throw Denied("You can't change how the server looks")
                if (a.key == "icon") 24 * 1024 else 64 * 1024
            }
            "avatar" -> {
                if (name != actor && !(s.bot(name) != null && can(s, actor, Perm.MANAGE_BOTS))) throw Denied("That's not your picture")
                12 * 1024
            }
            // A member's moving picture, and the colours, frame and effect of their profile.
            "motion", "look" -> {
                if (name != actor) throw Denied("That's not your picture")
                if (a.key.startsWith("motion")) 24 * 1024 else 1024
            }
            else -> throw Denied("Unknown picture")
        }
        if ((a.data?.size ?: 0) > limit) throw Denied("That picture is too big")
    }

    // ───────────────────────── administration ─────────────────────────

    /** Result of an admin operation. The engine turns it into log lines, keys and messages. */
    data class Outcome(
        val state: ServerStateW,
        val private: HostPrivateW,
        val notices: List<Pair<String, String>> = emptyList(),
        /** Members who are out, with the line they get to read. */
        val removed: List<Pair<MemberW, String>> = emptyList(),
        val admitted: MemberW? = null,
        val denied: JoinRequestW? = null,
        val newRequest: JoinRequestW? = null,
        /** Everyone who was waiting when the server closed its doors. */
        val refused: List<JoinRequestW> = emptyList(),
        val closed: Boolean = false,
    )

    fun create(identity: IdentityW, name: String, accent: Long, owner: MemberW, ids: () -> String): ServerStateW = ServerStateW(
        identity = identity, version = 1, name = clean(name), accent = accent, owner = owner.id,
        roles = listOf(
            RoleW(RoleW.EVERYONE, "everyone", permissions = Perm.DEFAULT),
            RoleW(ids(), "Moderator", color = 0xFFB4B4B4, position = 10, permissions = Perm.DEFAULT or Perm.INVITE or Perm.APPROVE or Perm.MANAGE_MESSAGES or Perm.KICK or Perm.MENTION_ALL or Perm.EVENTS),
        ),
        rooms = listOf(
            RoomW(ids(), "general", RoomKind.TEXT, "Say hi", "Text", 0),
            RoomW(ids(), "ideas", RoomKind.FORUM, "One post per topic", "Text", 1),
            RoomW(ids(), "Lounge", RoomKind.VOICE, "", "Voice", 2),
        ),
        members = listOf(owner), features = FEATURES,
    )

    private const val ONLY_MEMBERS = "Only members is on: nobody can be invited until it's switched off"

    private fun clean(name: String) = name.trim().replace(Regex("\\s+"), " ").take(MAX_NAME).ifEmpty { throw Denied("It needs a name") }

    fun reduce(s: ServerStateW, p: HostPrivateW, actor: IdentityW, op: ServerOp, now: Long): Outcome {
        if (op is ServerOp.Join) return join(s, p, actor, op, now)
        val id = actor.sign
        val me = s.member(id) ?: throw Denied("You're not on this server")
        fun need(bit: Long, what: String) { if (!can(s, id, bit)) throw Denied(what) }
        fun ownerOnly() { if (id != s.owner) throw Denied("Only the owner can do that") }
        fun ServerStateW.bump() = copy(version = s.version + 1)
        return when (op) {
            is ServerOp.EditServer -> {
                val renamed = clean(op.name) != s.name || op.about.trim().take(280) != s.about
                if (renamed) need(Perm.MANAGE_SERVER, "You can't change this server's name")
                else need(Perm.CHANGE_LOOK, "You can't change how this server looks")
                Outcome(s.copy(name = clean(op.name), about = op.about.trim().take(280), accent = op.accent, look = op.look ?: s.look).bump(), p)
            }
            is ServerOp.PutRoom -> {
                need(Perm.MANAGE_ROOMS, "You can't manage rooms")
                val old = s.room(op.room.id)
                if (old == null && s.rooms.size >= MAX_ROOMS) throw Denied("A server holds up to $MAX_ROOMS rooms")
                if (op.room.id == ASSETS || op.room.id.length !in 8..64) throw Denied("Bad room")
                if (old != null && !canIn(s, id, old, Perm.VIEW)) throw Denied("That room is gone")
                val room = op.room.copy(
                    name = clean(op.room.name), topic = op.room.topic.trim().take(280), category = op.room.category.trim().take(MAX_NAME),
                    kind = old?.kind ?: op.room.kind, slowmode = op.room.slowmode.coerceIn(0, 6 * 3600),
                    overrides = op.room.overrides.filterKeys { r -> s.roles.any { it.id == r } }
                        .mapValues { (_, o) -> OverrideW(o.allow and Perm.ROOM_SCOPED and o.deny.inv(), o.deny and Perm.ROOM_SCOPED) }
                        .filterValues { it.allow != 0L || it.deny != 0L },
                )
                // Handing out more than you hold would be a way around your own role.
                if (id != s.owner && room.overrides != old?.overrides.orEmpty()) {
                    val granted = room.overrides.values.fold(0L) { a, o -> a or o.allow }
                    if (granted and permissions(s, id).inv() != 0L) throw Denied("You can't grant what you don't have")
                }
                val after = s.copy(rooms = (s.rooms.filter { it.id != room.id } + room).sortedBy { it.position }).bump()
                if (!canView(after, id, room.id)) throw Denied("You would lock yourself out")
                Outcome(after, p)
            }
            is ServerOp.DeleteRoom -> {
                need(Perm.MANAGE_ROOMS, "You can't manage rooms")
                if (!canView(s, id, op.id)) throw Denied("That room is gone")
                if (s.rooms.size == 1) throw Denied("A server needs at least one room")
                Outcome(s.copy(rooms = s.rooms.filter { it.id != op.id }).bump(), p)
            }
            is ServerOp.PutRole -> {
                need(Perm.MANAGE_ROLES, "You can't manage roles")
                val old = s.roles.firstOrNull { it.id == op.role.id }
                val mine = rank(s, id)
                if (old == null && s.roles.size >= MAX_ROLES) throw Denied("A server holds up to $MAX_ROLES roles")
                val everyone = op.role.id == RoleW.EVERYONE
                if (!everyone && ((old?.position ?: 0) >= mine || op.role.position >= mine)) throw Denied("That role is above yours")
                val changed = op.role.permissions xor (old?.permissions ?: 0)
                if (id != s.owner && changed and permissions(s, id).inv() != 0L) throw Denied("You can't grant what you don't have")
                val role = if (everyone) old!!.copy(permissions = op.role.permissions and Perm.ALL)
                else op.role.copy(name = clean(op.role.name), position = op.role.position.coerceAtLeast(1), permissions = op.role.permissions and Perm.ALL)
                Outcome(s.copy(roles = (s.roles.filter { it.id != role.id } + role).sortedByDescending { it.position }).bump(), p)
            }
            is ServerOp.DeleteRole -> {
                need(Perm.MANAGE_ROLES, "You can't manage roles")
                val old = s.roles.firstOrNull { it.id == op.id && it.id != RoleW.EVERYONE } ?: throw Denied("No such role")
                if (old.position >= rank(s, id)) throw Denied("That role is above yours")
                Outcome(
                    s.copy(
                        roles = s.roles - old,
                        members = s.members.map { it.copy(roles = it.roles - old.id) },
                        rooms = s.rooms.map { it.copy(overrides = it.overrides - old.id) },
                    ).bump(), p,
                )
            }
            is ServerOp.SetRoles -> {
                need(Perm.MANAGE_ROLES, "You can't manage roles")
                val t = s.member(op.member) ?: throw Denied("They're not on this server")
                val mine = rank(s, id)
                if (t.id != id && rank(s, t.id) >= mine) throw Denied("They rank as high as you")
                val wanted = op.roles.distinct().filter { r -> r != RoleW.EVERYONE && s.roles.any { it.id == r } }
                val touched = (wanted.toSet() - t.roles.toSet()) + (t.roles.toSet() - wanted.toSet())
                if (s.roles.any { it.id in touched && it.position >= mine }) throw Denied("That role is above yours")
                Outcome(s.copy(members = s.members.map { if (it.id == t.id) it.copy(roles = wanted) else it }).bump(), p)
            }
            is ServerOp.SetPerms -> {
                need(Perm.MANAGE_ROLES, "You can't change what people may do")
                val t = s.member(op.member) ?: throw Denied("They're not on this server")
                if (t.id == s.owner) throw Denied("The owner can do everything")
                if (rank(s, t.id) >= rank(s, id)) throw Denied(if (t.id == id) "You can't change your own rights" else "They rank as high as you")
                val allow = op.allow and Perm.PERSONAL
                val deny = op.deny and Perm.PERSONAL and allow.inv()
                val changed = (allow xor t.allow) or (deny xor t.deny)
                if (id != s.owner && changed and permissions(s, id).inv() != 0L) throw Denied("You can't grant what you don't have")
                Outcome(s.copy(members = s.members.map { if (it.id == t.id) it.copy(allow = allow, deny = deny) else it }).bump(), p)
            }
            is ServerOp.OnlyMembers -> {
                need(Perm.MANAGE_SERVER, "You can't change this server")
                val waiting = if (op.on) p.requests else emptyList()
                Outcome(s.copy(onlyMembers = op.on).bump(), if (op.on) p.copy(requests = emptyList()) else p, refused = waiting)
            }
            is ServerOp.SetLevels -> {
                need(Perm.MANAGE_SERVER, "You can't change this server")
                val rewards = op.levels.rewards.filter { (level, role) -> level in 1..Levels.MAX && s.roles.any { it.id == role && it.id != RoleW.EVERYONE } }
                val before = s.levels.rewards
                rewards.filter { (level, role) -> before[level] != role }.values.mapNotNull { r -> s.roles.firstOrNull { it.id == r } }.forEach { role ->
                    // A reward is a role handed out by a machine: the same limits as handing it out by hand.
                    need(Perm.MANAGE_ROLES, "You can't manage roles")
                    if (role.position >= rank(s, id)) throw Denied("That role is above yours")
                }
                Outcome(s.copy(levels = op.levels.copy(rewards = rewards)).bump(), p)
            }
            is ServerOp.PutBadge -> {
                need(Perm.MANAGE_ROLES, "You can't manage badges")
                if (op.badge.id.length !in 8..64) throw Denied("Bad badge")
                val old = s.badges.any { it.id == op.badge.id }
                if (!old && s.badges.size >= MAX_BADGES) throw Denied("A server holds up to $MAX_BADGES badges")
                val badge = op.badge.copy(name = clean(op.badge.name).take(24), icon = op.badge.icon.trim().take(16).ifEmpty { throw Denied("Pick a symbol") })
                Outcome(s.copy(badges = s.badges.filter { it.id != badge.id } + badge).bump(), p)
            }
            is ServerOp.DeleteBadge -> {
                need(Perm.MANAGE_ROLES, "You can't manage badges")
                Outcome(s.copy(badges = s.badges.filter { it.id != op.id }, members = s.members.map { if (op.id in it.badges) it.copy(badges = it.badges - op.id) else it }).bump(), p)
            }
            is ServerOp.SetBadges -> {
                need(Perm.MANAGE_ROLES, "You can't manage badges")
                val t = s.member(op.member) ?: throw Denied("They're not on this server")
                val wanted = op.badges.distinct().filter { b -> s.badges.any { it.id == b } }
                Outcome(s.copy(members = s.members.map { if (it.id == t.id) it.copy(badges = wanted) else it }).bump(), p)
            }
            is ServerOp.Kick -> {
                if (op.ban) need(Perm.BAN, "You can't ban people") else need(Perm.KICK, "You can't remove people")
                val t = s.member(op.member) ?: throw Denied("They're not on this server")
                if (t.id == id) throw Denied("Leave the server instead")
                if (t.id == s.owner || rank(s, t.id) >= rank(s, id)) throw Denied("They rank as high as you")
                Outcome(
                    s.without(t.id).bump(),
                    p.copy(
                        bans = if (op.ban) p.bans.filter { it.id != t.id } + BanW(t.id, t.name, now) else p.bans,
                        revoked = (p.revoked - t.id + (t.id to now)).entries.toList().takeLast(MAX_REVOKED).associate { it.key to it.value },
                    ),
                    notices = listOf((if (op.ban) "${t.name} was banned" else "${t.name} was removed") to "MEMBER_REMOVED"),
                    removed = listOf(t to if (op.ban) "You were banned from ${s.name}" else "Your access to ${s.name} was revoked"),
                )
            }
            is ServerOp.Unban -> {
                need(Perm.BAN, "You can't lift bans")
                Outcome(s, p.copy(bans = p.bans.filter { it.id != op.member }))
            }
            ServerOp.Leave -> {
                if (id == s.owner) throw Denied("The owner can't leave. Delete the server instead.")
                Outcome(s.without(id).bump(), p, notices = listOf("${me.name} left" to "MEMBER_LEFT"), removed = listOf(me to ""))
            }
            is ServerOp.Rename -> Outcome(s.copy(members = s.members.map { if (it.id == id) it.copy(name = clean(op.name)) else it }).bump(), p)
            is ServerOp.PutInvite -> {
                if (s.onlyMembers) throw Denied(ONLY_MEMBERS)
                need(Perm.INVITE, "You can't invite people")
                val i = op.invite
                if (p.invites.any { it.id == i.id } || i.tokenHash.length != 64 || i.id.length !in 8..64) throw Denied("Bad invite")
                Outcome(s, p.copy(invites = p.invites.filter { it.usable(now) }.takeLast(99) + i.copy(createdBy = id, createdAt = now, uses = 0, revoked = false)))
            }
            is ServerOp.RevokeInvite -> {
                val i = p.invites.firstOrNull { it.id == op.id } ?: throw Denied("That invite is gone")
                if (i.createdBy != id) need(Perm.APPROVE, "You can't revoke that invite")
                Outcome(s, p.copy(invites = p.invites - i, requests = p.requests.filter { it.inviteId != i.id }))
            }
            is ServerOp.Decide -> {
                need(Perm.APPROVE, "You can't let people in")
                val r = p.requests.firstOrNull { it.id == op.member } ?: throw Denied("That request was already handled")
                val rest = p.copy(requests = p.requests - r)
                if (!op.approve) return Outcome(s, rest, denied = r)
                if (s.onlyMembers) throw Denied(ONLY_MEMBERS)
                if (s.members.size >= MAX_MEMBERS) throw Denied("The server is full")
                val invite = p.invites.firstOrNull { it.id == r.inviteId }?.takeIf { it.usable(now) } ?: throw Denied("Their invite is no longer valid")
                val m = MemberW(r.identity, r.name, joinedAt = now)
                val used = invite.copy(uses = invite.uses + 1)
                val left = if (used.usable(now)) p.invites.map { if (it.id == used.id) used else it } else p.invites.filter { it.id != used.id }
                Outcome(
                    s.copy(members = s.members + m).bump(),
                    rest.copy(revoked = rest.revoked - m.id, invites = left, requests = if (used.usable(now)) rest.requests else rest.requests.filter { it.inviteId != used.id }),
                    notices = listOf("${m.name} joined" to "MEMBER_ADDED"), admitted = m,
                )
            }
            is ServerOp.PutBot -> {
                need(Perm.MANAGE_BOTS, "You can't manage bots")
                val (bots, kits) = Bots.put(s, p, id, op, clean(op.bot.name), now)
                // Changing a rule alone is nobody's business but the managers'.
                Outcome(if (bots.toSet() == s.bots.toSet()) s else s.copy(bots = bots).bump(), p.copy(bots = kits))
            }
            is ServerOp.DeleteBot -> {
                need(Perm.MANAGE_BOTS, "You can't manage bots")
                if (s.bot(op.id) == null) throw Denied("That bot is gone")
                Outcome(s.copy(bots = s.bots.filter { it.id != op.id }).bump(), p.copy(bots = p.bots.filter { it.id != op.id }))
            }
            is ServerOp.SetBackup -> {
                ownerOnly()
                if (op.member == null) return Outcome(s.copy(backup = null, backupCert = null, backupInvited = null).bump(), p)
                if (op.member == id || s.member(op.member) == null) throw Denied("Pick another member")
                Outcome(s.copy(backup = null, backupCert = null, backupInvited = op.member).bump(), p)
            }
            is ServerOp.AnswerBackup -> {
                if (s.backupInvited != id && s.backup != id) throw Denied("Nobody asked you to be the backup")
                Outcome(s.copy(backup = if (op.accept) id else null, backupCert = null, backupInvited = null).bump(), p)
            }
            ServerOp.Close -> { ownerOnly(); Outcome(s, p, removed = s.members.filter { it.id != id }.map { it to "${s.name} was deleted by its owner" }, closed = true) }
            else -> throw Denied("Unknown request")
        }
    }

    /** A bot gives or takes a role. Whether it may was settled when its rule was saved. Null if nothing changes. */
    fun withRole(s: ServerStateW, member: String, role: String, give: Boolean): ServerStateW? {
        val m = s.member(member) ?: return null
        if (s.roles.none { it.id == role && it.id != RoleW.EVERYONE } || (role in m.roles) == give) return null
        val roles = if (give) m.roles + role else m.roles - role
        return s.copy(members = s.members.map { if (it.id == member) it.copy(roles = roles) else it }, version = s.version + 1)
    }

    private fun ServerStateW.without(id: String) = copy(
        members = members.filter { it.id != id },
        backup = backup.takeIf { it != id },
        backupCert = backupCert.takeIf { backup != id },
        backupInvited = backupInvited.takeIf { it != id },
    )

    private fun join(s: ServerStateW, p: HostPrivateW, who: IdentityW, op: ServerOp.Join, now: Long): Outcome {
        if (s.member(who.sign) != null) throw Denied("You're already on this server")
        if (s.onlyMembers) throw Denied("This server isn't letting anybody in right now")
        val hash = InviteCode.hash(op.token)
        val invite = p.invites.firstOrNull { it.tokenHash == hash }
        if (invite == null || !invite.usable(now)) throw Denied("That invite was used, revoked or has expired")
        if (p.bans.any { it.id == who.sign }) throw Denied("You're banned from this server")
        p.revoked[who.sign]?.let { at -> if (invite.createdAt <= at) throw Denied("Your access was revoked. Ask for a new invite code.") }
        p.requests.firstOrNull { it.id == who.sign }?.let { return Outcome(s, p) }
        if (p.requests.size >= 100) throw Denied("Too many people are waiting. Try later.")
        val r = JoinRequestW(who, clean(op.name), invite.id, now)
        return Outcome(s, p.copy(requests = p.requests + r), newRequest = r)
    }

    /** The version of the state that [memberId] may read: rooms they can't see stay sealed. */
    fun stateFor(s: ServerStateW, roomKeys: Map<String, ByteArray>): ServerStateW {
        val hidden = privateRooms(s)
        return s.copy(
            rooms = s.rooms - hidden.toSet(),
            sealedRooms = hidden.mapNotNull { r ->
                val key = roomKeys[r.id] ?: return@mapNotNull null
                SealedRoomW(r.id, ServerCrypto.sealForRoom(key, r.id, WireJson.encodeToString(RoomW.serializer(), r).toByteArray()))
            },
        )
    }

    /** Opens the sealed rooms we hold keys for. */
    fun openState(s: ServerStateW, roomKeys: Map<String, ByteArray>): ServerStateW {
        val opened = s.sealedRooms.mapNotNull { sr ->
            val key = roomKeys[sr.id] ?: return@mapNotNull null
            ServerCrypto.openForRoom(key, sr.id, sr.data)?.let { runCatching { WireJson.decodeFromString(RoomW.serializer(), it.decodeToString()) }.getOrNull() }
        }
        return s.copy(rooms = (s.rooms + opened).distinctBy { it.id }.sortedBy { it.position })
    }
}
