package com.fetch.core.protocol

import com.fetch.core.crypto.Ed25519
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.hexToBytes
import com.fetch.core.crypto.toHex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerTest {
    private class Person(val name: String) {
        val sign = Ed25519.generate()
        val identity = ServerCrypto.identityOf(sign.public.toHex(), ServerCrypto.newInbox())
        val id = identity.sign
    }

    private val secrets = ServerCrypto.newServer()
    private val serverId = Ed25519.publicFrom(secrets.sign!!).toHex()
    private val owner = Person("Ada")
    private val bruno = Person("Bruno")
    private val cleo = Person("Cleo")
    private var n = 0
    private val ids = { "id-%08d".format(n++) }
    private val now = 1_800_000_000_000L

    private fun fresh() = ServerRules.create(ServerCrypto.identityOf(serverId, secrets.current), "Den", 0, MemberW(owner.identity, "Ada"), ids)
    private fun ServerStateW.plus(p: Person, vararg roles: String) = copy(members = members + MemberW(p.identity, p.name, roles.toList()))
    private fun ServerStateW.modRole() = roles.first { it.name == "Moderator" }.id
    private fun ServerStateW.text() = rooms.first { it.kind == RoomKind.TEXT }
    private fun reduce(s: ServerStateW, who: Person, op: ServerOp, p: HostPrivateW = HostPrivateW()) = ServerRules.reduce(s, p, who.identity, op, now)
    private fun denied(block: () -> Unit): String = assertThrows(Denied::class.java) { block() }.message!!

    // ── crypto ──

    @Test fun cast_opensWithTheEpochKeyOnly_andProvesItsSender() {
        val key = ServerCrypto.newKey()
        val sealed = ServerCrypto.sealCast(serverId, key, secrets.sign!!, serverId, 3, now, ServerCast.Beat(owner.id, mapOf("r" to 5), 1))
        assertEquals(1, sealed.size)
        val whole = Reassembler().add("t", ServerCrypto.openCastChunk(serverId, key, sealed[0])!!)!!
        val (frame, cast) = ServerCrypto.openCast(serverId, whole)!!
        assertEquals(serverId, frame.from)
        assertEquals(3L, frame.term)
        assertEquals(5L, (cast as ServerCast.Beat).heads["r"])
        assertNull(ServerCrypto.openCastChunk(serverId, ServerCrypto.newKey(), sealed[0]))
        // A member can't pass a cast off as the server's.
        val forged = ServerCrypto.sealCast(serverId, key, bruno.sign.private, serverId, 9, now, ServerCast.Probe)
        assertNull(ServerCrypto.openCast(serverId, Reassembler().add("t", ServerCrypto.openCastChunk(serverId, key, forged[0])!!)!!))
    }

    @Test fun bigCast_isSplitBelowTheRelayLimit_andSurvivesReordering() {
        val key = ServerCrypto.newKey()
        val asset = WireJson.encodeToString(Body.serializer(), Body.Asset("banner", Rand.bytes(64 * 1024)))
        val e = LogEntryW(1, "op", bruno.id, "Bruno", now, "asset:banner", true, asset, Rand.bytes(64))
        val sealed = ServerCrypto.sealCast(serverId, key, secrets.sign!!, serverId, 1, now, ServerCast.Log("assets", listOf(e)))
        assertTrue(sealed.size > 1)
        sealed.forEach { assertTrue("event of ${it.length} bytes", it.length < 63_000) }
        val r = Reassembler()
        val done = sealed.reversed().mapNotNull { r.add("t", ServerCrypto.openCastChunk(serverId, key, it)!!) }
        assertEquals(1, done.size)
        val (_, cast) = ServerCrypto.openCast(serverId, done[0])!!
        assertEquals(e.body, (cast as ServerCast.Log).entries[0].body)
    }

    @Test fun directChunk_fitsARelayEvent() {
        val host = LocalKeys(secrets.sign!!, secrets.current.dh, secrets.current.inbox, ServerCrypto.identityOf(serverId, secrets.current))
        val c = Chunks.split(Rand.bytes(100_000), Chunks.DIRECT_SIZE)
        c.forEach {
            val sealed = Envelope.seal(host, bruno.identity.dh, Frame.ServerChunk(serverId, it.transfer, it.index, it.total, it.data), now)
            assertTrue("envelope of ${sealed.length} bytes", sealed.length < 63_000)
        }
    }

    @Test fun topic_changesWithTheEpoch_andLooksLikeAnInbox() {
        val a = ServerCrypto.newKey()
        assertEquals(ServerCrypto.topic(a), ServerCrypto.topic(a))
        assertNotEquals(ServerCrypto.topic(a), ServerCrypto.topic(ServerCrypto.newKey()))
        assertEquals(64, ServerCrypto.topic(a).length)
    }

    @Test fun entrySignature_bindsAuthorRoomAndText() {
        val body = "{}"
        val sig = ServerCrypto.signEntry(bruno.sign.private, serverId, "room", "op", body)
        val e = LogEntryW(1, "op", bruno.id, "Bruno", now, null, false, body, sig)
        assertTrue(ServerCrypto.verifyEntry(serverId, "room", e))
        assertFalse(ServerCrypto.verifyEntry(serverId, "other", e))
        assertFalse(ServerCrypto.verifyEntry(serverId, "room", e.copy(body = "{ }")))
        assertFalse(ServerCrypto.verifyEntry(serverId, "room", e.copy(author = cleo.id)))
        assertFalse(ServerCrypto.verifyEntry(serverId, "room", e.copy(signature = null)))
        assertTrue(ServerCrypto.verifyEntry(serverId, "room", e.erase()))
    }

    @Test fun inviteCode_roundTrips_andCatchesTyposAndContactCodes() {
        val token = InviteCode.newToken()
        val server = ServerCrypto.identityOf(serverId, secrets.current)
        val code = InviteCode.encode(server, token)
        val d = InviteCode.decode(" ${code.lowercase()}\n")
        assertEquals(server, d.server)
        assertArrayEquals(token, d.token)
        assertThrows(ProtocolException::class.java) { InviteCode.decode(code.dropLast(4) + "AAAA") }
        assertThrows(ProtocolException::class.java) { InviteCode.decode(ContactCode.encode(server)) }
    }

    @Test fun onlyRootAndCertifiedBackup_mayHost() {
        val s = fresh().plus(bruno)
        assertTrue(ServerCrypto.isHost(s, serverId))
        assertFalse(ServerCrypto.isHost(s.copy(backup = bruno.id), bruno.id))
        val cert = ServerCrypto.certify(secrets.sign!!, serverId, bruno.id)
        assertTrue(ServerCrypto.isHost(s.copy(backup = bruno.id, backupCert = cert), bruno.id))
        assertFalse(ServerCrypto.isHost(s.copy(backup = cleo.id, backupCert = cert), cleo.id))
        assertFalse(ServerCrypto.isHost(s.copy(backupCert = cert), bruno.id))
    }

    @Test fun droppingABackup_replacesTheReceivingKeys() {
        val next = ServerCrypto.rotateInbox(secrets)
        assertFalse(next.current.dh.contentEquals(secrets.current.dh))
        assertArrayEquals(secrets.current.dh, next.previous.first().dh)
        assertArrayEquals(secrets.sign, next.sign)
    }

    // ── integrity ──

    @Test fun logHash_findsTheBadBucketAndTheGaps() {
        val entries = (1L..600L).map { LogEntryW(it, "op$it", bruno.id, "Bruno", now + it, body = "b$it") }
        val hashes = entries.map(LogHash::entry)
        val changed = hashes.toMutableList().also { it[300] = LogHash.entry(entries[300].erase()) }
        assertNotEquals(LogHash.root(hashes), LogHash.root(changed))
        val a = LogHash.buckets(hashes)
        val b = LogHash.buckets(changed)
        assertEquals(listOf(1), a.indices.filter { a[it] != b[it] })
        assertEquals(257L..512L, LogHash.range(LogHash.bucketOf(301)))
        assertEquals(listOf(1L..1L, 3L..4L, 7L..9L), LogHash.missing(listOf(2, 5, 6), 9))
        assertEquals(emptyList<LongRange>(), LogHash.missing((1L..9L).toList(), 9))
        assertEquals(listOf(1L..3L), LogHash.missing(emptyList(), 3))
    }

    // ── joining ──

    @Test fun joining_needsAnInvite_thenApproval_andUsesTheCodeUp() {
        val s = fresh()
        val token = InviteCode.newToken()
        denied { reduce(s, bruno, ServerOp.Join("Bruno", token)) }
        val p1 = reduce(s, owner, ServerOp.PutInvite(InviteW("invite-01", InviteCode.hash(token), owner.id, now))).private
        val asked = reduce(s, bruno, ServerOp.Join("Bruno", token), p1)
        assertEquals("Bruno", asked.newRequest!!.name)
        assertNull("not in before approval", asked.state.member(bruno.id))
        denied { reduce(asked.state, bruno, ServerOp.Decide(bruno.id, true), asked.private) }
        val inside = reduce(asked.state, owner, ServerOp.Decide(bruno.id, true), asked.private)
        assertNotNull(inside.state.member(bruno.id))
        assertTrue(inside.private.invites.isEmpty() && inside.private.requests.isEmpty())
        denied { reduce(inside.state, cleo, ServerOp.Join("Cleo", token), inside.private) }
    }

    @Test fun kicked_needsANewCodeAndNewApproval_bannedStaysOut() {
        val token = InviteCode.newToken()
        val open = HostPrivateW(invites = listOf(InviteW("invite-01", InviteCode.hash(token), owner.id, now, maxUses = 5, uses = 1)))
        val s = fresh().plus(bruno)
        val out = reduce(s, owner, ServerOp.Kick(bruno.id), open)
        assertNull(out.state.member(bruno.id))
        assertTrue(ServerRules.needsRotation(s, out.state))
        assertEquals(bruno.id, out.removed.single().first.id)
        val banned = reduce(s, owner, ServerOp.Kick(bruno.id, ban = true), open)
        assertTrue(denied { reduce(banned.state, bruno, ServerOp.Join("Bruno", token), banned.private) }.contains("banned"))
        val unbanned = reduce(banned.state, owner, ServerOp.Unban(bruno.id), banned.private)
        for (o in listOf(out, unbanned)) {
            assertTrue("the old code is dead for them", denied { reduce(o.state, bruno, ServerOp.Join("Bruno", token), o.private) }.contains("revoked"))
            assertNotNull("others can still use it", reduce(o.state, cleo, ServerOp.Join("Cleo", token), o.private).newRequest)
            val fresh = InviteCode.newToken()
            val invited = o.private.copy(invites = o.private.invites + InviteW("invite-02", InviteCode.hash(fresh), owner.id, now + 1))
            val asked = reduce(o.state, bruno, ServerOp.Join("Bruno", fresh), invited)
            val back = reduce(o.state, owner, ServerOp.Decide(bruno.id, true), asked.private)
            assertNotNull(back.state.member(bruno.id))
            assertTrue(back.private.revoked.isEmpty())
        }
    }

    @Test fun expiredAndRevokedInvites_areRefused() {
        val token = InviteCode.newToken()
        val i = InviteW("invite-01", InviteCode.hash(token), owner.id, now, expiresAt = now - 1)
        denied { reduce(fresh(), bruno, ServerOp.Join("B", token), HostPrivateW(invites = listOf(i))) }
        val live = HostPrivateW(invites = listOf(i.copy(expiresAt = 0)))
        val asked = reduce(fresh(), bruno, ServerOp.Join("B", token), live)
        val revoked = reduce(asked.state, owner, ServerOp.RevokeInvite("invite-01"), asked.private)
        assertTrue("revoking also drops who was waiting on it", revoked.private.requests.isEmpty())
    }

    // ── delegation ──

    @Test fun inviteRight_canBeDelegated_withoutAnythingElse() {
        var s = fresh().plus(bruno)
        denied { reduce(s, bruno, ServerOp.PutInvite(InviteW("invite-01", "a".repeat(64), "", 0))) }
        s = reduce(s, owner, ServerOp.PutRole(RoleW("greeter-1", "Greeter", position = 5, permissions = Perm.INVITE))).state
        s = reduce(s, owner, ServerOp.SetRoles(bruno.id, listOf("greeter-1"))).state
        val p = reduce(s, bruno, ServerOp.PutInvite(InviteW("invite-01", "a".repeat(64), "someone else", 0))).private
        assertEquals("the creator can't be faked", bruno.id, p.invites.single().createdBy)
        denied { reduce(s, bruno, ServerOp.Kick(owner.id)) }
        denied { reduce(s, bruno, ServerOp.EditServer("x", "", 0)) }
    }

    @Test fun nobody_canClimbAboveTheirRole() {
        var s = fresh().plus(bruno).plus(cleo)
        s = reduce(s, owner, ServerOp.PutRole(RoleW("manager-1", "Manager", position = 20, permissions = Perm.MANAGE_ROLES or Perm.KICK or Perm.MANAGE_ROOMS))).state
        s = reduce(s, owner, ServerOp.SetRoles(bruno.id, listOf("manager-1"))).state
        denied { reduce(s, bruno, ServerOp.PutRole(RoleW("boss-0001", "Boss", position = 30, permissions = 0))) }
        denied { reduce(s, bruno, ServerOp.PutRole(RoleW("boss-0001", "Boss", position = 5, permissions = Perm.BAN))) }
        denied { reduce(s, bruno, ServerOp.SetRoles(cleo.id, listOf("manager-1"))) }
        denied { reduce(s, bruno, ServerOp.Kick(owner.id)) }
        val room = s.text()
        denied { reduce(s, bruno, ServerOp.PutRoom(room.copy(overrides = mapOf("manager-1" to OverrideW(allow = Perm.MANAGE_MESSAGES))))) }
        assertNull(reduce(s, bruno, ServerOp.Kick(cleo.id)).state.member(cleo.id))
        s = reduce(s, owner, ServerOp.SetRoles(cleo.id, listOf("manager-1"))).state
        assertTrue(denied { reduce(s, bruno, ServerOp.Kick(cleo.id)) }.contains("rank"))
    }

    // ── private rooms ──

    @Test fun privateRoom_isSealedForOutsiders_andTakingItAwayRotatesKeys() {
        var s = fresh().plus(bruno).plus(cleo)
        val mod = s.modRole()
        s = reduce(s, owner, ServerOp.SetRoles(bruno.id, listOf(mod))).state
        val secret = RoomW("room-secret", "staff", overrides = mapOf(RoleW.EVERYONE to OverrideW(deny = Perm.VIEW), mod to OverrideW(allow = Perm.VIEW or Perm.SEND)))
        s = reduce(s, owner, ServerOp.PutRoom(secret)).state
        assertFalse(ServerRules.isPublic(s, s.room("room-secret")!!))
        assertEquals(setOf("room-secret"), ServerRules.privateAccess(s, bruno.id))
        assertEquals(emptySet<String>(), ServerRules.privateAccess(s, cleo.id))

        val key = ServerCrypto.newKey()
        val wire = ServerRules.stateFor(s, mapOf("room-secret" to key))
        assertNull(wire.room("room-secret"))
        assertFalse(WireJson.encodeToString(ServerStateW.serializer(), wire).contains("staff"))
        assertNull(ServerRules.openState(wire, emptyMap()).room("room-secret"))
        assertEquals("staff", ServerRules.openState(wire, mapOf("room-secret" to key)).room("room-secret")!!.name)

        val demoted = reduce(s, owner, ServerOp.SetRoles(bruno.id, emptyList())).state
        assertTrue(ServerRules.needsRotation(s, demoted))
        val promoted = reduce(s, owner, ServerOp.SetRoles(cleo.id, listOf(mod))).state
        assertFalse(ServerRules.needsRotation(s, promoted))
    }

    // ── posting ──

    private fun post(s: ServerStateW, who: Person, b: Body, t: ServerRules.Target? = null, last: Long? = null, room: RoomW = s.text()) =
        ServerRules.checkPost(s, who.id, room.id, b, t, last, now)

    @Test fun posting_followsRoomRules() {
        val s = fresh().plus(bruno)
        post(s, bruno, Body.Text("hi"))
        denied { post(s, cleo, Body.Text("hi")) }
        denied { post(s, bruno, Body.Text("  ")) }
        val forum = s.rooms.first { it.kind == RoomKind.FORUM }
        denied { post(s, bruno, Body.Text("no title"), room = forum) }
        post(s, bruno, Body.Text("body", title = "Title"), room = forum)
        val readOnly = reduce(s, owner, ServerOp.PutRoom(s.text().copy(overrides = mapOf(RoleW.EVERYONE to OverrideW(deny = Perm.SEND))))).state
        denied { post(readOnly, bruno, Body.Text("hi")) }
        post(readOnly, owner, Body.Text("hi"))
        val slow = reduce(s, owner, ServerOp.PutRoom(s.text().copy(slowmode = 30))).state
        assertTrue(denied { post(slow, bruno, Body.Text("hi"), last = now - 10_000) }.contains("20s"))
        post(slow, bruno, Body.Text("hi"), last = now - 30_000)
        post(slow, owner, Body.Text("hi"), last = now)
    }

    @Test fun editsAndDeletes_checkTheAuthor() {
        val s = fresh().plus(bruno).plus(cleo, *arrayOf()).let { reduce(it, owner, ServerOp.SetRoles(cleo.id, listOf(it.modRole()))).state }
        val theirs = ServerRules.Target(owner.id, erased = false)
        denied { post(s, bruno, Body.Edit("m", "x"), theirs) }
        denied { post(s, bruno, Body.Delete("m"), theirs) }
        denied { post(s, cleo, Body.Edit("m", "x"), theirs) }
        post(s, cleo, Body.Delete("m"), theirs)
        post(s, bruno, Body.Delete("m"), ServerRules.Target(bruno.id, false))
        denied { post(s, bruno, Body.React("m", "🔥"), theirs.copy(erased = true)) }
        denied { post(s, bruno, Body.Pin("m", true), theirs) }
        post(s, cleo, Body.Pin("m", true), theirs)
    }

    @Test fun votes_areChecked() {
        val s = fresh().plus(bruno)
        val single = ServerRules.Target(owner.id, false, Body.Poll("Q", listOf("a", "b")))
        post(s, bruno, Body.Vote("m", listOf(1)), single)
        post(s, bruno, Body.Vote("m", emptyList()), single)
        denied { post(s, bruno, Body.Vote("m", listOf(0, 1)), single) }
        denied { post(s, bruno, Body.Vote("m", listOf(2)), single) }
        denied { post(s, bruno, Body.Vote("m", listOf(0)), ServerRules.Target(owner.id, false, Body.Poll("Q", listOf("a", "b"), closesAt = now - 1))) }
        denied { post(s, bruno, Body.Poll("Q", listOf("only one"))) }
    }

    @Test fun assets_haveOwnersAndLimits() {
        val s = fresh().plus(bruno)
        val room = RoomW(ServerRules.ASSETS, "")
        post(s, bruno, Body.Asset("avatar:${bruno.id}", Rand.bytes(100)), room = room)
        denied { post(s, bruno, Body.Asset("avatar:${owner.id}", Rand.bytes(100)), room = room) }
        denied { post(s, bruno, Body.Asset("emoji:skull", Rand.bytes(100)), room = room) }
        post(s, owner, Body.Asset("emoji:skull", Rand.bytes(100)), room = room)
        denied { post(s, owner, Body.Asset("emoji:Bad Name", Rand.bytes(100)), room = room) }
        denied { post(s, owner, Body.Asset("emoji:skull", Rand.bytes(30_000)), room = room) }
    }

    // ── backup ──

    @Test fun backup_mustAgree_andSeesEverything() {
        var s = fresh().plus(bruno).plus(cleo)
        denied { reduce(s, bruno, ServerOp.SetBackup(bruno.id)) }
        s = reduce(s, owner, ServerOp.SetBackup(bruno.id)).state
        assertNull(s.backup)
        denied { reduce(s, cleo, ServerOp.AnswerBackup(true)) }
        s = reduce(s, bruno, ServerOp.AnswerBackup(true)).state
        assertEquals(bruno.id, s.backup)
        s = reduce(s, owner, ServerOp.PutRoom(RoomW("room-secret", "staff", overrides = mapOf(RoleW.EVERYONE to OverrideW(deny = Perm.VIEW))))).state
        assertEquals(setOf("room-secret"), ServerRules.privateAccess(s, bruno.id))
        denied { post(s, bruno, Body.Text("hi"), room = s.room("room-secret")!!) }
        assertNull(reduce(s, owner, ServerOp.Kick(bruno.id)).state.backup)
    }

    @Test fun chunks_rejectJunk() {
        val r = Reassembler()
        assertNull(r.add("a", Chunk("00".repeat(8), 5, 2, ByteArray(1))))
        assertNull(r.add("a", Chunk("00".repeat(8), 0, 9999, ByteArray(1))))
        assertNull(r.add("a", Chunk("00".repeat(8), 0, 1, byteArrayOf(1, 2, 3))))
        assertEquals(32, "ab".repeat(32).hexToBytes().size)
    }

    // ── 1.1: rights of one person, only members, levels ──

    private fun ServerStateW.may(p: Person, bit: Long) = ServerRules.can(this, p.id, bit)

    @Test fun oneMember_getsRightsNobodyElseHas() {
        var s = fresh().plus(bruno).plus(cleo)
        assertFalse(s.may(bruno, Perm.CHANGE_LOOK))
        s = reduce(s, owner, ServerOp.SetPerms(bruno.id, Perm.CHANGE_LOOK or Perm.MANAGE_BOTS, Perm.SEND)).state
        assertTrue(s.may(bruno, Perm.CHANGE_LOOK))
        assertTrue(s.may(bruno, Perm.MANAGE_BOTS))
        assertFalse(s.may(cleo, Perm.CHANGE_LOOK))
        // A personal no holds in every room.
        assertFalse(ServerRules.canIn(s, bruno.id, s.text(), Perm.SEND))
        val open = s.copy(rooms = s.rooms.map { it.copy(overrides = mapOf(RoleW.EVERYONE to OverrideW(allow = Perm.SEND))) })
        assertFalse(ServerRules.canIn(open, bruno.id, open.text(), Perm.SEND))
        assertTrue(ServerRules.canIn(open, cleo.id, open.text(), Perm.SEND))
    }

    @Test fun personalRights_cantHideOrOpenRooms() {
        val s = reduce(fresh().plus(bruno), owner, ServerOp.SetPerms(bruno.id, 0, Perm.VIEW)).state
        assertEquals(0L, s.member(bruno.id)!!.deny)
        assertTrue(ServerRules.canView(s, bruno.id, s.text().id))
    }

    @Test fun personalRights_followTheRanks() {
        val base = fresh()
        val manager = RoleW("manager-1", "Manager", position = 20, permissions = Perm.DEFAULT or Perm.MANAGE_ROLES or Perm.INVITE)
        val s = reduce(base, owner, ServerOp.PutRole(manager)).state.plus(bruno, manager.id).plus(cleo)
        reduce(s, bruno, ServerOp.SetPerms(cleo.id, Perm.INVITE, 0))
        denied { reduce(s, bruno, ServerOp.SetPerms(cleo.id, Perm.BAN, 0)) }
        denied { reduce(s, bruno, ServerOp.SetPerms(bruno.id, Perm.INVITE, 0)) }
        denied { reduce(s, bruno, ServerOp.SetPerms(owner.id, 0, Perm.INVITE)) }
        denied { reduce(s, cleo, ServerOp.SetPerms(bruno.id, 0, Perm.INVITE)) }
        denied { reduce(s, owner, ServerOp.SetPerms(owner.id, 0, Perm.INVITE)) }
    }

    @Test fun lookRight_changesColours_butNotTheName() {
        val s = reduce(fresh().plus(bruno), owner, ServerOp.SetPerms(bruno.id, Perm.CHANGE_LOOK, 0)).state
        assertEquals(5L, reduce(s, bruno, ServerOp.EditServer(s.name, s.about, 5, LookW(backdrop = "grid"))).state.accent)
        denied { reduce(s, bruno, ServerOp.EditServer("Mine now", s.about, 5)) }
        ServerRules.checkPost(s, bruno.id, ServerRules.ASSETS, Body.Asset("banner", ByteArray(10)), null, null, now)
        // Whoever may change the server still may change its looks, unless told otherwise.
        val boss = reduce(s, owner, ServerOp.SetPerms(bruno.id, Perm.MANAGE_SERVER, 0)).state
        assertTrue(boss.may(bruno, Perm.CHANGE_LOOK))
    }

    @Test fun onlyMembers_stopsNewCodes_oldCodes_andTheQueue_evenForTheOwner() {
        val token = InviteCode.newToken()
        val invite = InviteW("invite-01", InviteCode.hash(token), owner.id, now, 0, 0)
        var o = reduce(fresh(), owner, ServerOp.PutInvite(invite))
        o = reduce(o.state, bruno, ServerOp.Join("Bruno", token), o.private)
        assertEquals(1, o.private.requests.size)
        val shut = reduce(o.state, owner, ServerOp.OnlyMembers(true), o.private)
        assertTrue(shut.state.onlyMembers)
        assertEquals(listOf(bruno.id), shut.refused.map { it.id })
        assertTrue(shut.private.requests.isEmpty())
        denied { reduce(shut.state, owner, ServerOp.PutInvite(invite.copy(id = "invite-02", tokenHash = InviteCode.hash(InviteCode.newToken()))), shut.private) }
        denied { reduce(shut.state, cleo, ServerOp.Join("Cleo", token), shut.private) }
        denied { reduce(shut.state, owner, ServerOp.Decide(bruno.id, true), o.private) }
        // The code itself was kept: it works again once the doors open.
        val open = reduce(shut.state, owner, ServerOp.OnlyMembers(false), shut.private)
        assertEquals(1, reduce(open.state, cleo, ServerOp.Join("Cleo", token), open.private).private.requests.size)
        denied { reduce(o.state.plus(cleo), cleo, ServerOp.OnlyMembers(false), o.private) }
    }

    @Test fun nuke_isARightOfItsOwn_andTheHostChecksIt() {
        val s = fresh().plus(bruno, fresh().modRole())
        val room = s.text().id
        val nuke = Body.Text("<NUKE>", fxw = Fx.Nuke(now + 5_000).wire())
        val sweep = Body.Text("<SWEEP_TIME>", fxw = Fx.Sweep(listOf("x")).wire())
        ServerRules.checkPost(s, owner.id, room, nuke, null, null, now)
        denied { ServerRules.checkPost(s, bruno.id, room, nuke, null, null, now) }
        denied { ServerRules.checkPost(s, bruno.id, room, sweep, null, null, now) }
        denied { ServerRules.checkPost(s, owner.id, room, Body.Text("<NUKE>", fxw = Fx.Nuke(now - 90_000).wire()), null, null, now) }
        denied { ServerRules.checkPost(s, owner.id, room, Body.Text("x", fxw = Fx.Burn("x").wire()), null, null, now) }
        val given = reduce(s, owner, ServerOp.SetPerms(bruno.id, Perm.NUKE, 0)).state
        ServerRules.checkPost(given, bruno.id, room, nuke, null, null, now)
        ServerRules.checkPost(given, bruno.id, room, sweep, null, null, now)
    }

    @Test fun badgesAndRewards_needTheRightToManageRoles() {
        var s = fresh().plus(bruno)
        val badge = BadgeW("badge-001", "Early bird", "\uD83D\uDC26")
        s = reduce(s, owner, ServerOp.PutBadge(badge)).state
        s = reduce(s, owner, ServerOp.SetBadges(bruno.id, listOf(badge.id, "nonsense"))).state
        assertEquals(listOf(badge.id), s.member(bruno.id)!!.badges)
        denied { reduce(s, bruno, ServerOp.SetBadges(bruno.id, emptyList())) }
        s = reduce(s, owner, ServerOp.SetLevels(LevelsW(rewards = mapOf(5 to s.roles.first { it.name == "Moderator" }.id, 6 to "gone", 0 to RoleW.EVERYONE)))).state
        assertEquals(setOf(5), s.levels.rewards.keys)
        assertTrue(reduce(s, owner, ServerOp.DeleteBadge(badge.id)).state.member(bruno.id)!!.badges.isEmpty())
    }

    @Test fun state_ofAnOlderHost_reads_asNothingNew() {
        val old = WireJson.encodeToString(ServerStateW.serializer(), fresh().copy(features = 0))
        val s = WireJson.decodeFromString(ServerStateW.serializer(), old)
        assertEquals(0, s.features)
        assertFalse(s.onlyMembers)
        assertEquals(0L, s.members.first().allow)
    }
}
