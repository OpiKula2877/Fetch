package com.fetch.feature.conversation

import com.fetch.core.call.CallManager
import com.fetch.core.call.FileShare
import com.fetch.core.call.FileState
import kotlinx.coroutines.flow.combine
import android.content.Context
import com.fetch.core.common.SystemClock
import com.fetch.core.data.FoundMessage
import com.fetch.core.data.LibraryRepository
import com.fetch.core.data.ScheduleRepository
import com.fetch.core.database.ScheduledEntity
import com.fetch.core.database.ClipEntity
import com.fetch.core.database.StickerEntity
import com.fetch.core.model.ConversationType
import com.fetch.core.protocol.Blasts
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.Sealing
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fetch.core.data.ChatRepository
import com.fetch.core.data.ChatDress
import com.fetch.core.data.FetchMediaException
import com.fetch.core.data.LinkCards
import com.fetch.core.data.LinkCopy
import com.fetch.core.data.GameTable
import com.fetch.core.data.GameRepository
import com.fetch.core.data.EventRepository
import com.fetch.core.data.IdentityRepository
import com.fetch.core.model.LookCode
import com.fetch.core.data.ConversationDetail
import com.fetch.core.data.MediaRepository
import com.fetch.core.data.RoomView
import com.fetch.core.data.ServerRepository
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.AppSettings
import com.fetch.core.model.Message
import com.fetch.core.model.MessageKind
import com.fetch.core.protocol.Body
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import javax.inject.Inject

data class ComposerState(
    val text: String = "",
    val replyTo: Message? = null,
    val editing: Message? = null,
    /** Bumped whenever the text is set from outside the field (draft, edit, send), never by typing. */
    val textVersion: Int = 0,
    /** What the next message will do. */
    val armed: Armed? = null,
)

/** How long a sent message waits for its link preview before it goes without one. */
private const val PATIENCE = 2_500L

/** An effect picked for the message being written. */
sealed interface Armed {
    data class Sealed(val password: String, val hint: String) : Armed
    data class Bomb(val fuse: Long) : Armed
    data class Capsule(val at: Long) : Armed
    data object Burn : Armed
    data object Quake : Armed
}

/** Somewhere a message can be sent on to. */
data class Target(val id: String, val title: String, val place: String?, val avatar: ByteArray?, val type: ConversationType)

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class ConversationViewModel @Inject constructor(
    savedState: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val chats: ChatRepository,
    private val engine: MessagingEngine,
    private val media: MediaRepository,
    private val servers: ServerRepository,
    private val library: LibraryRepository,
    private val schedule: ScheduleRepository,
    private val shared: FileShare,
    private val games: GameRepository,
    private val events: EventRepository,
    private val identity: IdentityRepository,
    private val snaps: SnapTray,
    private val calls: CallManager,
    private val store: SettingsStore,
    private val cards: LinkCards,
) : ViewModel() {
    val conversationId: String = checkNotNull(savedState["conversationId"])
    /** Set when this screen shows a thread rather than the main timeline. */
    val threadRootId: String? = savedState["threadRootId"]
    /** A room on a server, as opposed to a private chat or a peer-to-peer group. */
    val isRoom: Boolean = conversationId.startsWith("srv:")

    private fun <T> Flow<T>.state(initial: T) = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    val detail: StateFlow<ConversationDetail?> = chats.conversation(conversationId).state(null)
    /** A message to go to as soon as the chat opens, from search or a notification. */
    val startAt: String? = savedState["at"]
    private val depth = MutableStateFlow(300)
    val messages: StateFlow<List<Message>?> =
        (if (threadRootId != null) chats.thread(conversationId, threadRootId) else depth.flatMapLatest { chats.timeline(conversationId, it) }).state(null)
    val stickers: StateFlow<List<StickerEntity>> = library.stickers.state(emptyList())
    val scheduled: StateFlow<List<ScheduledEntity>> = schedule.of(conversationId).map { l -> l.filter { it.threadRoot == threadRootId } }.state(emptyList())
    /** Null until known, so nothing buried shows for a moment. */
    val blasts: StateFlow<List<Blasts.Nuke>?> = chats.blasts(conversationId).state(null)
    val table: StateFlow<GameTable?> = games.table(conversationId).state(null)
    val myId: String get() = identity.identity.value?.id.orEmpty()
    val targets: Flow<List<Target>> = combine(chats.conversations(), servers.writable()) { list, rooms ->
        list.map { Target(it.id, it.title, null, it.avatar, it.type) } + rooms.map { Target(it.conversationId, it.name, it.server, it.icon, ConversationType.ROOM) }
    }

    /** Sealed messages opened with their password. Only in memory: leaving the chat locks them again. */
    private val _unsealed = MutableStateFlow<Map<String, String>>(emptyMap())
    val unsealed: StateFlow<Map<String, String>> = _unsealed.asStateFlow()

    private val _mayBlast = MutableStateFlow(false)
    val mayBlast: StateFlow<Boolean> = _mayBlast.asStateFlow()

    /** The screen should let the user pick the nuke's time. */
    private val _askFuse = Channel<Unit>(Channel.CONFLATED)
    val askFuse: Flow<Unit> = _askFuse.receiveAsFlow()
    val room: StateFlow<RoomView?> = (if (isRoom) servers.room(conversationId) else flowOf(null)).state(null)
    val pinned: StateFlow<List<Message>> = (if (isRoom) chats.pinned(conversationId) else flowOf(emptyList())).state(emptyList())
    val settings: StateFlow<AppSettings> = store.settings.state(AppSettings())
    /** A group call going on here that we aren't in: how many people, and whether it is a video call. */
    val ongoing: StateFlow<Pair<Int, Boolean>?> = combine(calls.ongoing, calls.state) { all, mine ->
        all[conversationId]?.takeIf { !isRoom && !conversationId.startsWith("dm:") && mine?.conversationId != conversationId }?.let { it.people.size to it.video }
    }.state(null)

    private val _composer = MutableStateFlow(ComposerState())
    val composer: StateFlow<ComposerState> = _composer.asStateFlow()

    private val _errors = Channel<String>(Channel.BUFFERED)
    val errors: Flow<String> = if (isRoom) merge(_errors.receiveAsFlow(), servers.errors) else _errors.receiveAsFlow()

    private var typingJob: Job? = null

    // ── link previews ──

    private val dropped = MutableStateFlow<Set<String>>(emptySet())
    private fun wants(s: ComposerState, on: Boolean, without: Set<String>): String? =
        if (!on || s.editing != null || s.armed != null) null else cards.about(s.text)?.takeIf { it !in without }

    /** The preview of the link in the message being written. */
    val card: StateFlow<Fx.Link?> = combine(_composer, store.settings, dropped) { s, on, without -> wants(s, on.linkPreviews, without) }
        .distinctUntilChanged()
        .transformLatest { url ->
            emit(null)
            // An address still being typed is somebody else's address.
            if (url != null) { delay(500); emit(cards.of(url).await()) }
        }.state(null)
    fun dropCard() { card.value?.let { c -> dropped.update { it + c.url } } }

    private val _looking = MutableStateFlow(false)
    /** A message is waiting for its preview. */
    val looking: StateFlow<Boolean> = _looking.asStateFlow()
    /** Messages leave in the order they were written, also when one of them waits for a preview. */
    private val leaving = Mutex()

    private suspend fun preview(url: String): Fx.Link? {
        val look = cards.of(url)
        if (!look.isCompleted) _looking.value = true
        return try { withTimeoutOrNull(PATIENCE) { look.await() } } finally { _looking.value = false }
    }

    init {
        viewModelScope.launch { room.collect { _mayBlast.value = engine.mayBlast(conversationId) } }
        viewModelScope.launch {
            detail.map { it?.shared }.distinctUntilChanged().collect { if (it?.startsWith(MessagingEngine.REMOTE) == true) runCatching { media.fetchBackground(conversationId) } }
        }
        // Restore and keep the draft (main timeline only).
        if (threadRootId == null) {
            viewModelScope.launch {
                val d = chats.conversation(conversationId).filterNotNull().first()
                if (_composer.value.text.isEmpty() && !d.draft.isNullOrEmpty()) _composer.update { it.copy(text = d.draft.orEmpty(), textVersion = it.textVersion + 1) }
                _composer.drop(1).debounce(600).distinctUntilChanged { a, b -> a.text == b.text }.collect { s ->
                    if (s.editing == null) chats.setDraft(conversationId, s.text)
                }
            }
        }
        // Mark as read whenever new messages land while the screen is open.
        viewModelScope.launch {
            messages.filterNotNull().distinctUntilChanged { a, b -> a.firstOrNull()?.id == b.firstOrNull()?.id }.collect {
                if (engine.activeConversation == conversationId) runCatching { engine.markRead(conversationId) }
            }
        }
    }

    fun onVisible(visible: Boolean) {
        engine.activeConversation = if (visible) conversationId else engine.activeConversation.takeIf { it != conversationId }
        if (!visible) _unsealed.value = emptyMap()
        if (visible) viewModelScope.launch { runCatching { engine.markRead(conversationId) } }
    }

    fun setText(t: String) {
        _composer.update { it.copy(text = t) }
        if (_composer.value.editing != null) return
        if (t.isNotBlank()) {
            viewModelScope.launch { runCatching { engine.setTyping(conversationId, true) } }
            typingJob?.cancel()
            typingJob = viewModelScope.launch {
                delay(4_000)
                runCatching { engine.setTyping(conversationId, false) }
            }
        }
    }

    fun arm(a: Armed?) = _composer.update { it.copy(armed = a) }
    fun reply(m: Message) = _composer.update { it.copy(replyTo = m, editing = null) }
    fun edit(m: Message) = _composer.update { it.copy(editing = m, replyTo = null, armed = null, text = m.body, textVersion = it.textVersion + 1) }
    fun cancelContext() = _composer.update {
        if (it.editing != null) ComposerState(textVersion = it.textVersion + 1) else it.copy(replyTo = null)
    }

    fun send() {
        val s = _composer.value
        val text = s.text.trim()
        if (text.isEmpty()) return
        val without = dropped.value
        clear()
        // Written and sent, so it goes out even if the chat is closed a moment later.
        viewModelScope.launch(NonCancellable) { runCatching { leaving.withLock { send(s, text, without) } }.onFailure { _errors.send(it.message ?: "Something went wrong") } }
    }

    private suspend fun send(s: ComposerState, text: String, without: Set<String>) {
        if (s.editing != null) return engine.editMessage(s.editing.id, text)
        engine.setTyping(conversationId, false)
        if (s.armed == null) when (val c = Blasts.command(text)) {
            is Blasts.Command.Nuke -> { c.fuse?.let { engine.nuke(conversationId, it) } ?: _askFuse.send(Unit); return }
            Blasts.Command.Sweep -> { engine.sweep(conversationId); return }
            null -> Unit
        }
        val fx = s.armed?.let { effect(it, text) } ?: wants(s, store.settings.first().linkPreviews, without)?.let { preview(it) }
        engine.sendText(conversationId, text, replyTo = s.replyTo?.id, threadRoot = threadRootId, fx = fx)
    }

    private fun clear() {
        dropped.value = emptySet()
        _composer.update { ComposerState(textVersion = it.textVersion + 1) }
        typingJob?.cancel()
    }

    private suspend fun effect(a: Armed, text: String): Fx = when (a) {
        // Stretching the password takes a moment, on purpose.
        is Armed.Sealed -> withContext(Dispatchers.Default) { Sealing.seal(text, a.password, a.hint) }
        is Armed.Bomb -> Fx.Bomb(text, SystemClock.now() + a.fuse)
        is Armed.Capsule -> Fx.Capsule(text, a.at)
        Armed.Burn -> Fx.Burn(text)
        Armed.Quake -> Fx.Quake
    }

    fun sweep() = launchCatching { engine.sweep(conversationId) }
    /** Messages that have shaken this chat already. */
    val shaken = HashSet<String>()
    fun nuke(fuse: Long) = launchCatching { engine.nuke(conversationId, fuse) }
    fun openBurning(m: Message) = launchCatching { engine.openBurning(m.id) }

    suspend fun unseal(m: Message, password: String): Boolean {
        val s = m.effect as? Fx.Sealed ?: return false
        val text = withContext(Dispatchers.Default) { Sealing.open(s, password) } ?: return false
        _unsealed.update { it + (m.id to text) }
        return true
    }
    fun reseal(m: Message) = _unsealed.update { it - m.id }

    /** Keeps what is written for later. An effect that counts from sending has to be sent by hand. */
    fun schedule(at: Long) {
        val s = _composer.value
        val text = s.text.trim()
        if (text.isEmpty() || s.editing != null) return
        launchCatching {
            schedule.put(conversationId, text, at, s.replyTo?.id, threadRootId, if (s.armed != null) s.armed.takeUnless { it is Armed.Bomb }?.let { effect(it, text) } else wants(s, store.settings.first().linkPreviews, dropped.value)?.let { preview(it) })
            clear()
            chats.setDraft(conversationId, null)
        }
    }
    fun unschedule(s: ScheduledEntity, edit: Boolean) = launchCatching {
        if (schedule.drop(s.id) > 0 && edit) insert(s.text)
    }

    /** Loads the chat far enough back to show message [id]. False if it's gone. */
    suspend fun reach(id: String): Boolean {
        if (threadRootId == null) depth.value = maxOf(depth.value, chats.depthOf(id) + 40)
        return withTimeoutOrNull(4_000) { messages.first { l -> l?.any { it.id == id } == true } } != null
    }
    fun older() { if ((messages.value?.size ?: 0) >= depth.value) depth.value += 300 }

    suspend fun search(text: String): List<FoundMessage> = chats.search(text, conversationId)

    fun forward(m: Message, to: List<Target>) = launchCatching {
        to.forEach { engine.forward(m.id, it.id) }
        _errors.send(if (to.size == 1) "Sent to ${to[0].title}" else "Sent to ${to.size} chats")
    }
    fun save(m: Message) = launchCatching { engine.forward(m.id, MessagingEngine.SAVED); _errors.send("Saved") }

    // ── games, events, looks ──

    fun startGame(kind: String, word: String?) = launchCatching { games.start(conversationId, kind, word, threadRootId) }
    fun play(game: String, n: Int, move: String) = launchCatching { games.move(conversationId, game, n, move) }
    fun pick(game: String, n: Int, choice: Char) = launchCatching { games.pick(conversationId, game, n, choice) }
    fun picked(game: String): Char? = games.picked(game)
    fun showPick(game: String, n: Int) = launchCatching { games.show(conversationId, game, n) }
    fun plan(e: Fx.Event) = launchCatching { events.plan(conversationId, e, threadRootId) }
    fun answer(m: Message, emoji: String) = launchCatching { events.answer(m.id, emoji) }
    fun sendLook() = launchCatching { engine.sendText(conversationId, "", threadRoot = threadRootId, fx = Fx.Theme(LookCode.of(store.current()).write())) }
    fun wear(look: LookCode) = launchCatching { store.update { look.on(it) } }

    // ── stickers ──

    fun sendSticker(s: StickerEntity, size: Int) = launchCatching {
        val (w, h) = withContext(Dispatchers.Default) { pictureSize(s.data) }
        val reply = _composer.value.replyTo?.id
        _composer.update { it.copy(replyTo = null) }
        library.sendSticker(conversationId, s, size, w, h, reply, threadRootId)
    }
    fun keepSticker(m: Message) = launchCatching { _errors.send(if (library.keepSticker(m.id, m.senderName)) "Sticker saved" else "You have this one already") }
    fun keepServerPicture(name: String, bytes: ByteArray) = launchCatching {
        val small = withContext(Dispatchers.Default) { portable(bytes) } ?: error("Couldn't read that picture")
        _errors.send(if (library.keepSticker(name, small, null, LibraryRepository.SERVER, room.value?.server?.name)) ":$name: saved to your stickers" else "You have this one already")
    }
    /** A server's picture, sent as a sticker of any size so it also works elsewhere. */
    fun sendServerPicture(name: String, bytes: ByteArray, size: Int) = launchCatching {
        val small = withContext(Dispatchers.Default) { portable(bytes) } ?: error("Couldn't read that picture")
        val (w, h) = pictureSize(small)
        media.sendSmall(conversationId, "image/webp", small, Fx.Sticker(name, size), w, h, replyTo = _composer.value.replyTo?.id, threadRoot = threadRootId)
        _composer.update { it.copy(replyTo = null) }
    }
    fun addSticker(name: String, data: ByteArray, sheet: ByteArray?) = launchCatching { if (!library.keepSticker(name, data, sheet, LibraryRepository.MINE)) _errors.send("You have this one already") }
    fun favourite(s: StickerEntity) = launchCatching { library.setFavourite(s.id, !s.favourite) }
    fun dropSticker(s: StickerEntity) = launchCatching { library.dropSticker(s.id) }

    // ── sounds ──

    val clips: StateFlow<List<ClipEntity>> = library.clips.state(emptyList())
    fun sendClip(c: ClipEntity) = launchCatching {
        val reply = _composer.value.replyTo?.id
        _composer.update { it.copy(replyTo = null) }
        library.sendClip(conversationId, c, reply, threadRootId)
    }
    fun keepClip(m: Message) = launchCatching { _errors.send("\"${library.keepClip(m.id).name}\" is in your sounds") }
    suspend fun readSound(uri: Uri) = library.readSound(uri)
    suspend fun addSound(name: String, samples: ShortArray, rate: Int) { library.keepSound(name, samples, rate) }
    suspend fun samples(data: ByteArray) = library.samples(data)
    fun sendServerSound(name: String, data: ByteArray) = launchCatching {
        val ms = library.samples(data)?.durationMs ?: 0
        media.sendSmall(conversationId, "audio/mp4", data, Fx.Clip(name), durationMs = ms, replyTo = _composer.value.replyTo?.id, threadRoot = threadRootId)
        _composer.update { it.copy(replyTo = null) }
    }

    fun sendVoice(file: File, durationMs: Long, waveform: List<Int>) {
        val reply = _composer.value.replyTo?.id
        _composer.update { it.copy(replyTo = null) }
        launchCatching { media.sendVoice(conversationId, file, durationMs, waveform, reply, threadRootId) }
    }

    fun sendImage(shot: Shot, caption: String) {
        val s = _composer.value
        _composer.update { ComposerState(textVersion = it.textVersion + 1) }
        launchCatching {
            if (shot.lines.isEmpty()) media.sendImage(conversationId, shot.uri, caption, s.replyTo?.id, threadRootId)
            else {
                val (jpeg, w, h) = withContext(Dispatchers.IO) { finished(context, shot) } ?: error("Couldn't read that image")
                media.sendJpeg(conversationId, jpeg, w, h, caption, s.replyTo?.id, threadRootId)
            }
        }
    }

    // ── camera ──

    val tray: StateFlow<Tray> = snaps.of(conversationId, threadRootId)
    /** Whether a call shows our picture. Only one of the two can have the camera. */
    fun cameraTaken() = calls.state.value?.me?.camera == true
    fun openCamera() = snaps.change(conversationId, threadRootId) { it.copy(view = Tray.View.CAMERA) }
    /** Back to the photos taken so far, if there are any. */
    fun closeCamera() = snaps.change(conversationId, threadRootId) { it.copy(view = if (it.shots.isEmpty()) Tray.View.NONE else Tray.View.REVIEW) }
    fun newSnap(): File = snaps.newFile()
    fun snapped(file: File) = snaps.change(conversationId, threadRootId) { it.copy(shots = it.shots + Shot(Uri.fromFile(file)), view = Tray.View.REVIEW) }
    fun redraw(shot: Shot) = snaps.change(conversationId, threadRootId) { t -> t.copy(shots = t.shots.map { if (it.uri == shot.uri) shot else it }) }
    fun captionSnaps(text: String) = snaps.change(conversationId, threadRootId) { it.copy(caption = text) }
    /** Without the last one there is nothing to look at, so the camera is back for another try. */
    fun dropSnap(shot: Shot) {
        snaps.drop(conversationId, threadRootId, listOf(shot))
        snaps.change(conversationId, threadRootId) { if (it.shots.isEmpty()) it.copy(view = Tray.View.CAMERA, problem = null) else it }
    }
    fun dropSnaps() {
        snaps.drop(conversationId, threadRootId, tray.value.shots)
        snaps.change(conversationId, threadRootId) { Tray(leaving = it.leaving) }
    }
    fun sendSnaps() {
        val s = _composer.value
        val caption = tray.value.caption ?: s.text
        _composer.update { ComposerState(textVersion = it.textVersion + 1) }
        snaps.send(conversationId, threadRootId, caption, s.replyTo?.id ?: tray.value.replyTo)
    }

    // ── files ──

    val files: StateFlow<Map<String, FileState>> = shared.states.state(emptyMap())
    /** How far the copy of a file about to be sent is. */
    private val _preparing = MutableStateFlow<Float?>(null)
    val preparing: StateFlow<Float?> = _preparing.asStateFlow()

    fun isVideo(uri: Uri) = context.contentResolver.getType(uri)?.startsWith("video") == true
    fun sendFile(uri: Uri) {
        if (_preparing.value != null) return launchCatching { _errors.send("One file at a time: the last one isn't ready yet") }
        val reply = _composer.value.replyTo?.id
        _composer.update { it.copy(replyTo = null) }
        _preparing.value = 0f
        launchCatching { try { media.sendFile(conversationId, uri, reply, threadRootId) { _preparing.value = it } } finally { _preparing.value = null } }
    }
    fun sendRound(file: File, durationMs: Long) {
        val reply = _composer.value.replyTo?.id
        _composer.update { it.copy(replyTo = null) }
        launchCatching { media.sendRound(conversationId, file, durationMs, reply, threadRootId) }
    }
    fun download(m: Message) = launchCatching { shared.want(m.id) }
    fun cancelDownload(hash: String) = launchCatching { shared.cancel(hash) }
    /** Copies a file out of the app, to where the user pointed. */
    fun saveCopy(file: File, to: Uri) = launchCatching {
        withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(to)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("Couldn't write there") }
        _errors.send("Saved")
    }
    fun newRoundFile(): File = media.newRecordingFile("mp4")

    fun newRecordingFile(): File = media.newRecordingFile()

    suspend fun attachment(m: Message): File? = runCatching { media.fetch(m.id) }.getOrNull()

    fun react(m: Message, emoji: String) = launchCatching { engine.toggleReaction(m.id, emoji) }
    fun retry(m: Message) = launchCatching { engine.retry(m.id) }
    fun deleteForEveryone(m: Message) = launchCatching { engine.deleteForEveryone(m.id) }
    fun deleteForMe(m: Message) = launchCatching { engine.deleteForMe(m.id) }
    fun setDisappearing(seconds: Long) = launchCatching { engine.setDisappearing(conversationId, seconds) }
    fun setMuted(muted: Boolean) = launchCatching { chats.setMuted(conversationId, muted) }
    fun screenshot() = launchCatching { engine.screenshotTaken(conversationId) }

    /** A photo ready to be tried out, or null after saying what was wrong with it. */
    suspend fun draftBackground(uri: Uri): String? = runCatching { media.draftBackground(uri) }.onFailure { _errors.send(it.message ?: "Couldn't read that image") }.getOrNull()

    fun saveLook(everyone: Boolean, dress: ChatDress) = launchCatching {
        if (!everyone) {
            if (dress.background?.startsWith(LinkCopy.ON_PHONE) == true) throw FetchMediaException("The picture is still on its way. Try again in a moment")
            chats.setBackground(conversationId, media.adoptBackground(conversationId, dress.background), dress.look)
        } else {
            if (dress != (detail.value?.ours ?: ChatDress())) media.shareLook(conversationId, dress.background, dress.look)
            chats.useShared(conversationId, true)
        }
    }

    fun insert(text: String) = _composer.update {
        val gap = if (it.text.isEmpty() || it.text.endsWith(' ')) "" else " "
        it.copy(text = it.text + gap + text, textVersion = it.textVersion + 1)
    }

    fun poll(body: Body.Poll) = launchCatching { servers.post(conversationId, body) }
    fun sticker(name: String) = launchCatching { servers.post(conversationId, Body.Sticker(name, threadRootId)) }
    fun vote(m: Message, options: List<Int>) = launchCatching { servers.post(conversationId, Body.Vote(m.id, options.sorted())) }
    fun pin(m: Message, on: Boolean) = launchCatching { servers.post(conversationId, Body.Pin(m.id, on)) }

    fun canEdit(m: Message) = m.mine && !m.deleted && m.kind == MessageKind.TEXT && (m.effect == null || m.effect == Fx.Quake || m.effect is Fx.Link)
    /** Everything but what belongs to its chat, its moment or its reader. The engine checks again. */
    fun canForward(m: Message): Boolean = !m.deleted && m.kind != MessageKind.SYSTEM && m.kind != MessageKind.POLL && (m.kind != MessageKind.STICKER) &&
        m.effect.let { f -> f !is Fx || !(f.secret || f is Fx.Nuke || f is Fx.Sweep || f is Fx.Game || f is Fx.Move) }

    private fun launchCatching(block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }.onFailure { _errors.send(it.message ?: "Something went wrong") }
        }
    }

    override fun onCleared() {
        if (engine.activeConversation == conversationId) engine.activeConversation = null
        // Nobody wants a camera that opens by itself the next time.
        if (tray.value.view == Tray.View.CAMERA) closeCamera()
    }
}
