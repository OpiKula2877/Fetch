package com.fetch.core.link

import com.fetch.core.call.CallManager
import com.fetch.core.call.FileShare
import com.fetch.core.data.ChatRepository
import com.fetch.core.data.GameRepository
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.LibraryRepository
import com.fetch.core.data.MediaRepository
import com.fetch.core.data.ScheduleRepository
import com.fetch.core.data.engine.Mask
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.data.engine.ServerEngine
import com.fetch.core.data.model
import com.fetch.core.database.ScheduledEntity
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.PresenceStatus
import com.fetch.core.model.ProfileLook
import com.fetch.core.protocol.Act
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.PrefsW
import com.fetch.core.protocol.fx
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On the phone: does what the user did on a computer, by the same ways as if it had been done here. What isn't in
 * this list can't be asked for: neither keys, nor a backup, nor the lock of this phone, nor other linked computers.
 */
@Singleton
class LinkActs @Inject constructor(
    private val engine: MessagingEngine,
    private val servers: ServerEngine,
    private val identity: IdentityRepository,
    private val settings: SettingsStore,
    private val chats: ChatRepository,
    private val games: GameRepository,
    private val later: ScheduleRepository,
    private val library: LibraryRepository,
    private val media: MediaRepository,
    private val calls: CallManager,
    private val files: FileShare,
) {
    /** What the computer is told: a chat, a server or a code that came of it, or nothing. */
    suspend fun run(a: Act): String {
        when (a) {
            is Act.AddContact -> engine.sendContactRequest(a.code, a.password)
            is Act.Accept -> engine.acceptContact(a.id)
            is Act.Decline -> engine.declineContact(a.id)
            is Act.Block -> engine.blockContact(a.id)
            is Act.Verified -> engine.setVerified(a.id, a.on)
            is Act.Nickname -> chats.setNickname(a.id, a.name)
            is Act.OpenDirect -> return engine.openDirect(a.id)
            is Act.OpenSaved -> return engine.openSaved()

            is Act.Send -> {
                engine.sendFor(a.id, a.conversation, a.body)
                if ((a.body as? Body.Media)?.fx is Fx.File) files.keepCopy(a.id)
            }
            is Act.Forward -> return engine.forward(a.message, a.to)
            is Act.Retry -> engine.retry(a.message)
            is Act.Edit -> engine.editMessage(a.message, a.text)
            is Act.DeleteForAll -> engine.deleteForEveryone(a.message)
            is Act.DeleteForMe -> engine.deleteForMe(a.message)
            is Act.React -> engine.toggleReaction(a.message, a.emoji, a.on)
            // Messages that burned are gone. A computer with an older version may still open one.
            is Act.OpenBurning -> Unit
            is Act.Read -> engine.markRead(a.conversation, a.until)
            is Act.Later -> later.put(ScheduledEntity(a.id, a.conversation, a.text, a.fx, a.replyTo, a.threadRoot, a.at, a.createdAt))
            is Act.DropLater -> later.drop(a.id)
            is Act.Pick -> games.pick(a.conversation, a.game, a.n, a.lock, a.key)
            is Act.ShowPick -> games.show(a.conversation, a.game, a.n)

            is Act.Mute -> chats.setMuted(a.conversation, a.on)
            is Act.Pin -> chats.setPinned(a.conversation, a.on)
            is Act.Background -> chats.setBackground(a.conversation, a.picture?.let { PICTURE + media.keepBackground(it) } ?: a.value?.takeIf { !it.startsWith(PICTURE) }, a.look)
            is Act.UseShared -> chats.useShared(a.conversation, a.on)
            is Act.Share -> engine.setShared(a.conversation, a.value.takeIf { !it.startsWith(PICTURE) }.orEmpty(), a.picture, a.picture?.inline?.let(media::keepBackground), a.look)
            is Act.Disappearing -> engine.setDisappearing(a.conversation, a.seconds)
            is Act.DeleteChat -> chats.deleteConversation(a.conversation)

            is Act.CreateGroup -> return engine.createGroup(a.title, a.members, a.avatar)
            is Act.AddMembers -> engine.addMembers(a.group, a.members)
            is Act.RemoveMember -> engine.removeMember(a.group, a.member)
            is Act.SetAdmin -> engine.setAdmin(a.group, a.member, a.on)
            is Act.RenameGroup -> engine.renameGroup(a.group, a.title)
            is Act.LeaveGroup -> engine.leaveGroup(a.group)

            is Act.CreateServer -> return servers.create(a.name, a.accent, a.mask?.model())
            is Act.JoinServer -> return servers.join(a.code, a.mask?.model())
            is Act.SetMask -> servers.setMask(a.server, a.mask?.model())
            is Act.Invite -> return servers.invite(a.server, a.uses, a.valid)
            is Act.Admin -> servers.admin(a.server, a.op)
            is Act.PutAsset -> servers.putAsset(a.server, a.key, a.data)
            is Act.Post -> return servers.post(a.conversation, a.body).also { if ((a.body as? Body.Media)?.fx is Fx.File) files.keepCopy(it) }
            is Act.Notify -> servers.setNotify(a.server, a.level)
            is Act.PauseServer -> servers.pause(a.server, a.off)
            is Act.StandIn -> servers.stand(a.server, a.on)
            is Act.ForgetServer -> servers.forget(a.server)
            is Act.Refresh -> servers.refresh(a.server)

            is Act.PostStory -> engine.postStory(a.story, a.hidden)
            is Act.DropStory -> engine.dropStory(a.id)
            is Act.DropKept -> engine.dropKept(a.id)
            is Act.SeenStory -> if (a.news) engine.readAbout(a.id, a.hearts) else engine.seenStory(a.id)
            is Act.LikeStory -> engine.likeStory(a.id, a.on)
            is Act.Comment -> engine.comment(a.story, a.text, a.tags, a.id)
            is Act.DropComment -> engine.dropComment(a.id)
            is Act.Spin -> return if (engine.spin(a.red)) "won" else ""

            is Act.KeepSticker -> library.keepSticker(a.name, a.data, a.sheet, a.source, a.origin)
            is Act.Favourite -> library.setFavourite(a.id, a.on)
            is Act.DropSticker -> library.dropSticker(a.id)
            is Act.UsedSticker -> library.usedSticker(a.id)
            is Act.KeepClip -> library.keepClip(a.name, a.mime, a.data, a.duration, a.source)
            is Act.RenameClip -> library.renameClip(a.id, a.name)
            is Act.DropClip -> library.dropClip(a.id)

            is Act.Called -> calls.note(a)
            is Act.CallsSeen -> calls.markSeen()
            is Act.ForgetCall -> calls.forget(a.id)
            is Act.ClearCalls -> calls.clearHistory()

            is Act.Profile -> {
                val now = identity.identity.value?.profile
                val p = a.profile
                identity.updateProfile(
                    p.name, p.about, IdentityRepository.Pictures(p.avatar, if (a.heavy) a.banner else now?.banner, if (a.heavy) a.motion else now?.motion), p.look?.model() ?: ProfileLook(),
                )
                engine.broadcastProfile(parts = a.heavy)
            }
            is Act.Status -> { identity.setStatus(PresenceStatus.valueOf(a.status)); engine.announce() }
            is Act.Password -> identity.setContactPassword(a.password)
            is Act.Prefs -> { apply(a.prefs); engine.announce() }
            // Dealt with before it gets here.
            is Act.Bye -> Unit
        }
        return ""
    }

    private suspend fun apply(p: PrefsW) {
        calls.setTurnPassword(p.turnPassword)
        settings.update { it.with(p) }
    }

    private fun Act.MaskW.model() = Mask(name, avatar, apart)

    private companion object { const val PICTURE = "image:" }
}
