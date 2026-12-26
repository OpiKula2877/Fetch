package com.fetch.feature.conversation

import androidx.compose.foundation.layout.wrapContentSize
import com.fetch.core.designsystem.OnPlate
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.QUICK_REACTIONS
import com.fetch.core.designsystem.tintOrNull
import com.fetch.core.designsystem.Place
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.layout.onSizeChanged
import com.fetch.core.designsystem.SHARED_PICTURE
import com.fetch.core.designsystem.ChatBackground
import com.fetch.core.designsystem.AccentScope
import com.fetch.core.data.ChatDress
import com.fetch.core.protocol.ChatLook
import androidx.compose.foundation.layout.width
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.fetch.core.model.ConversationType
import com.fetch.core.protocol.Fx
import kotlinx.coroutines.flow.first
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchSnackbarHost
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.SectionLabel
import com.fetch.core.designsystem.Time
import com.fetch.core.designsystem.nowish
import com.fetch.core.model.AppSettings
import com.fetch.core.model.ContactState
import com.fetch.core.model.Message
import com.fetch.core.model.MessageKind
import com.fetch.core.model.PresenceStatus
import com.fetch.core.protocol.Perm
import kotlinx.coroutines.launch
import java.io.File


@Composable
fun ConversationScreen(
    onBack: () -> Unit,
    onOpenThread: (conversationId: String, rootId: String) -> Unit,
    onOpenInfo: (isGroup: Boolean, id: String) -> Unit,
    onCall: (conversationId: String, video: Boolean) -> Unit = { _, _ -> },
    vm: ConversationViewModel = hiltViewModel(),
) {
    // A room wears its server's colours, unless whoever reads it would rather not.
    val room by vm.room.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val state = room?.server?.state?.takeIf { settings.serverLooks }
    val d by vm.detail.collectAsStateWithLifecycle()
    AccentScope(state?.accent ?: 0, state?.look?.accent2 ?: 0) { ChatColours(ChatDress(d?.background, d?.look ?: ChatLook())) { Conversation(onBack, onOpenThread, onOpenInfo, onCall, vm) } }
}

@Composable
private fun Conversation(
    onBack: () -> Unit,
    onOpenThread: (conversationId: String, rootId: String) -> Unit,
    onOpenInfo: (isGroup: Boolean, id: String) -> Unit,
    onCall: (conversationId: String, video: Boolean) -> Unit,
    vm: ConversationViewModel,
) {
    val detail by vm.detail.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val composer by vm.composer.collectAsStateWithLifecycle()
    val card by vm.card.collectAsStateWithLifecycle()
    val looking by vm.looking.collectAsStateWithLifecycle()
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val snackbar = remember { SnackbarHostState() }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val recorder = remember { VoiceRecorder(context, scope) }
    val player = remember { VoicePlayer(scope) }
    val playing by player.playing.collectAsState()
    val progress by player.progress.collectAsState()
    val listState = rememberLazyListState()
    var actionsFor by remember { mutableStateOf<Piece?>(null) }
    var confirmDelete by remember { mutableStateOf<Piece?>(null) }
    var showTimer by remember { mutableStateOf(false) }
    var showLook by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var viewer by remember { mutableStateOf<Pair<List<Leaf>, Int>?>(null) }
    /** Photos sent at once that are looked at all together. */
    var album by remember { mutableStateOf<Set<String>?>(null) }
    var highlight by remember { mutableStateOf<String?>(null) }

    val bursts = remember { Bursts() }
    val stickers by vm.stickers.collectAsStateWithLifecycle()
    val waiting by vm.scheduled.collectAsStateWithLifecycle()
    var panel by remember { mutableStateOf(false) }
    var growing by remember { mutableStateOf<Growing?>(null) }
    var making by remember { mutableStateOf<android.net.Uri?>(null) }
    var forwarding by remember { mutableStateOf<List<Message>?>(null) }
    var later by remember { mutableStateOf(false) }
    var showWaiting by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    val shown = remember(messages) { messages?.let(::pieces) }
    val visible by androidx.compose.runtime.rememberUpdatedState(shown)
    fun piece(m: Message) = visible?.firstOrNull { m.id in it } ?: Piece(listOf(m))
    suspend fun jump(id: String) {
        if (visible?.any { id in it } != true) { vm.reach(id); androidx.compose.runtime.withFrameNanos { } }
        val idx = visible?.indexOfFirst { id in it } ?: -1
        if (idx < 0) return
        listState.scrollToItem(idx, -300)
        highlight = id
        kotlinx.coroutines.delay(1400)
        highlight = null
    }

    LaunchedEffect(Unit) { vm.errors.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.startAt?.let { id -> androidx.compose.runtime.snapshotFlow { visible != null }.first { it }; jump(id) } }
    // Older messages load before the end comes into view.
    LaunchedEffect(listState) {
        // Many photos may take a single place, so the messages themselves are counted.
        androidx.compose.runtime.snapshotFlow { val n = visible?.sumOf { it.all.size } ?: 0; listState.layoutInfo.let { (it.visibleItemsInfo.lastOrNull()?.index ?: 0) >= it.totalItemsCount - 25 && n > 100 } to n }.collect { (near, _) -> if (near) vm.older() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onVisible(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vm.onVisible(false); player.stop() }
    DisposableEffect(Unit) { onDispose { player.stop(); recorder.cancel() } }
    ScreenshotWatcher(enabled = settings.screenshotNotice && !vm.isRoom, onScreenshot = vm::screenshot)

    // Keep the newest message in view when I send something or I'm already at the bottom.
    val newestId = messages?.firstOrNull()?.id
    LaunchedEffect(newestId) {
        if (newestId != null && highlight == null && (listState.firstVisibleItemIndex <= 2 || messages?.firstOrNull()?.mine == true)) listState.animateScrollToItem(0)
    }
    BackHandler(composer.editing != null || composer.replyTo != null) { vm.cancelContext() }
    BackHandler(panel) { panel = false }
    BackHandler(searching) { searching = false }

    val room by vm.room.collectAsStateWithLifecycle()
    val ongoing by vm.ongoing.collectAsStateWithLifecycle()
    val pinned by vm.pinned.collectAsStateWithLifecycle()
    var plus by remember { mutableStateOf(false) }
    var polling by remember { mutableStateOf(false) }
    var showPinned by remember { mutableStateOf(false) }
    val tray by vm.tray.collectAsStateWithLifecycle()
    var discarding by remember { mutableStateOf(false) }
    var filming by remember { mutableStateOf(false) }
    var speaking by remember { mutableStateOf(false) }
    var planning by remember { mutableStateOf(false) }
    var gaming by remember { mutableStateOf(false) }
    var sounding by remember { mutableStateOf(false) }
    var film by remember { mutableStateOf<Pair<File, String>?>(null) }
    var copying by remember { mutableStateOf<File?>(null) }
    val copyTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> copying?.let { f -> if (uri != null) vm.saveCopy(f, uri) }; copying = null }
    suspend fun keep(f: File, name: String?): String? = vm.keep(f, name).also { if (it == null) { copying = f; copyTo.launch(name ?: keptName(kindOf(f))) } }
    val files by vm.files.collectAsStateWithLifecycle()
    val preparing by vm.preparing.collectAsStateWithLifecycle()
    val server = room?.server
    val look = remember(server?.assets, server?.state) {
        server?.let { s -> RoomLook(s.emoji, s.stickers, s.members.map { it.name }, s::avatar, s::colors, { id -> s.state?.bot(id) != null }, { id -> s.badges(id) to s.level(id) }) }
    }
    val moderator = room?.can(Perm.MANAGE_MESSAGES) == true
    // In slow mode a second photo would only be turned away.
    val most = if ((room?.room?.slowmode ?: 0) > 0 && !moderator) 1 else SnapTray.MOST
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) vm.pick(listOf(uri), most) }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(SnapTray.MOST)) { vm.pick(it, most) }
    fun gallery() = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo).let { if (most == 1) photo.launch(it) else photos.launch(it) }
    val oneFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.sendFile(uri) }
    val anyFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.sendFiles(uris.take(most))
        if (uris.size > most) scope.launch { snackbar.showSnackbar("$most files are the most at once") }
    }

    val d = detail
    val self = d?.conversation?.type == ConversationType.SELF
    val isThread = vm.threadRootId != null
    val post = if (isThread) messages?.firstOrNull { it.id == vm.threadRootId } else null
    val title = when {
        isThread -> post?.title ?: "Thread"
        else -> d?.conversation?.title ?: ""
    }
    // Only some members may read it, so it has a key the rest of the server never gets.
    val sealed = vm.isRoom && server?.rooms?.firstOrNull { it.conversationId == d?.conversation?.id }?.private == true
    val subtitle = when {
        isThread -> listOfNotNull(server?.name, d?.conversation?.title).joinToString(" · ").ifEmpty { null }
        d == null -> null
        vm.isRoom && d.conversation.typing.isNotEmpty() -> "${d.conversation.typing.joinToString(", ")} typing…"
        sealed && server?.up == true -> "encrypted with its own key"
        vm.isRoom -> server?.let { s -> s.name + if (s.up) " · ${s.online.count { id -> s.state?.member(id) != null }} online" else if (s.paused) " · turned off" else " · host offline" }
        d.conversation.type == ConversationType.SELF -> "only on this ${Device.NAME}"
        d.conversation.typing.isNotEmpty() -> if (d.isGroup) "${d.conversation.typing.joinToString(", ")} typing…" else "typing…"
        d.isGroup -> if (d.left) "you left" else "group · end-to-end"
        d.peer?.state != ContactState.ACCEPTED -> "not connected"
        d.peer?.presence == PresenceStatus.ONLINE -> "online"
        else -> Time.lastSeen(d.peer?.lastSeen, nowish())
    }?.let { s -> if ((d?.conversation?.disappearingSeconds ?: 0) > 0 && !isThread) "$s · ⏱ ${Time.timer(d!!.conversation.disappearingSeconds)}" else s }

    val callbacks = remember {
        object : BubbleCallbacks {
            override fun onLongPress(m: Message) { actionsFor = piece(m) }
            override fun onSwipeReply(m: Message) = vm.reply(m)
            override fun onReaction(m: Message, emoji: String) = vm.react(piece(m).all, emoji)
            override fun onOpenThread(m: Message) = onOpenThread(vm.conversationId, (piece(m).all.firstOrNull { it.threadCount > 0 } ?: m).id)
            override fun onRetry(m: Message) = vm.retry(piece(m).all)
            override fun onOpenImage(file: File) { viewer = listOf(Leaf(file.path) { file }) to 0 }
            override fun onOpenPack(m: Message, at: Int?) {
                val all = piece(m).all
                if (at == null) album = all.map { it.id }.toSet() else viewer = all.map { p -> Leaf(p.id) { vm.attachment(p) } } to at
            }
            override fun onJumpTo(id: String) {
                scope.launch { jump(id) }
            }
            override fun onToggleVoice(m: Message, file: File) = player.toggle(m.id, file)
            override fun onVote(m: Message, options: List<Int>) = vm.vote(m, options).let {}
            override fun onKeepSound(m: Message) { vm.keepClip(m) }
            override fun onOpenFile(m: Message, file: File) {
                val mime = m.attachment?.mime.orEmpty()
                when {
                    mime.startsWith("video") -> film = file to file.name
                    mime.startsWith("image") -> viewer = listOf(Leaf(file.path, file.name) { file }) to 0
                    !openElsewhere(context, file, mime) -> scope.launch { snackbar.showSnackbar("No app on this ${Device.NAME} opens that. You can save a copy instead.") }
                }
            }
            override suspend fun load(m: Message): File? = vm.attachment(m)
        }
    }

    CompositionLocalProvider(LocalRoomLook provides look, LocalChat provides vm, LocalBursts provides bursts.takeIf { settings.reactionScenes }) {
    // From the clipboard or dragged in. Pictures can still be drawn on first, like those from the gallery.
    val mayGive = d != null && !d.left && if (vm.isRoom) room?.can(Perm.SEND) == true && room?.can(Perm.ATTACH) == true else self || d.isGroup || d.peer?.state == ContactState.ACCEPTED
    val give = { uri: android.net.Uri ->
        when {
            !mayGive -> scope.launch { snackbar.showSnackbar("You can't send files here") }.let {}
            context.contentResolver.getType(uri)?.startsWith("image") == true -> vm.pick(listOf(uri), most)
            else -> vm.sendFile(uri).let {}
        }
    }
    var frame by remember { mutableFloatStateOf(0.5f) }
    Box(Modifier.fillMaxSize().onSizeChanged { if (it.height > 0) frame = it.width / it.height.toFloat() }.takesFiles(give)) {
        val shared = server?.state?.look?.backdrop?.takeIf { settings.serverLooks && it.isNotEmpty() }?.let { if (it == SHARED_PICTURE) it else "preset:$it" }
        val own = d?.background
        ChatBackground(own ?: shared ?: settings.globalChatBackground, picture = server?.backdrop, tint = if (own == null && shared != null) server?.state?.accent?.tintOrNull() else null, dim = d?.look?.dim?.takeIf { own != null }, place = d?.look?.takeIf { own != null }?.place() ?: Place())
        Column(Modifier.fillMaxSize()) {
            FetchTopBar(
                title = title,
                subtitle = subtitle,
                onBack = onBack,
                leading = if (!isThread && vm.isRoom) ({
                    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { Icon(if (sealed) FetchIcons.Lock else FetchIcons.Hash, null, tint = c.textSecondary, modifier = Modifier.size(18.dp)) }
                }) else if (!isThread && d != null) ({
                    if (d.conversation.type == ConversationType.SELF) Box(Modifier.size(32.dp).clip(CircleShape).background(c.surfaceHighest), contentAlignment = Alignment.Center) { Icon(FetchIcons.Bookmark, null, tint = c.text, modifier = Modifier.size(15.dp)) }
                    else Avatar(d.conversation.title, d.conversation.avatar, size = 32.dp, square = d.isGroup, presence = d.peer?.presence)
                }) else null,
                onTitleClick = if (vm.isRoom && !isThread) ({ onOpenInfo(true, vm.conversationId) }) else if (d != null && !isThread && d.conversation.type != ConversationType.SELF) ({ onOpenInfo(d.isGroup, if (d.isGroup) d.conversation.id else d.peer?.id ?: "") }) else null,
                actions = {
                    if (!isThread && pinned.isNotEmpty()) IconBtn(FetchIcons.Pin, "Pinned messages", { showPinned = true }, iconSize = 17.dp)
                    if (!isThread && !vm.isRoom && d != null && !d.left && (d.isGroup || d.peer?.state == ContactState.ACCEPTED)) {
                        IconBtn(FetchIcons.Phone, "Voice call", { onCall(vm.conversationId, false) }, iconSize = 18.dp)
                        IconBtn(FetchIcons.Video, "Video call", { onCall(vm.conversationId, true) }, iconSize = 19.dp)
                    }
                    if (!isThread) IconBtn(FetchIcons.More, "Conversation options", { showMenu = true })
                },
            )
            if (!isThread) ongoing?.let { (people, video) ->
                Row(
                    Modifier.fillMaxWidth().background(c.surfaceHighest).padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (video) FetchIcons.Video else FetchIcons.Phone, null, tint = c.text, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Call on now · " + if (people == 1) "1 person" else "$people people", style = Fetch.type.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
                    Text(
                        "Join", style = Fetch.type.bodyStrong, color = c.onAccent,
                        modifier = Modifier.clip(CircleShape).background(c.accent).clickable { onCall(vm.conversationId, false) }.padding(horizontal = 16.dp, vertical = 7.dp),
                    )
                }
            }
            Box(Modifier.weight(1f)) {
                val list = shown
                if (list != null && list.isEmpty()) {
                    EmptyConversation(d?.conversation?.title ?: "", isThread, server?.name, room?.room?.topic)
                }
                if (list != null) {
                    LazyColumn(
                        state = listState,
                        reverseLayout = true,
                        modifier = Modifier.fillMaxSize().testTag("timeline"),
                        contentPadding = PaddingValues(vertical = 8.dp),
                    ) {
                        itemsIndexed(list, key = { _, p -> p.m.id }, contentType = { _, p -> p.m.kind }) { i, p ->
                            val m = p.m
                            // reverseLayout: index 0 is newest. "previous" is older (i + 1), "next" is newer (i - 1).
                            val older = list.getOrNull(i + 1)?.m
                            val newer = list.getOrNull(i - 1)?.m
                            val newDay = older == null || Time.startOfDay(older.createdAt) != Time.startOfDay(m.createdAt)
                            Column(Modifier.animateItem()) {
                                if (newDay) DaySeparator(m.createdAt)
                                if (m.kind == MessageKind.SYSTEM) {
                                    SystemLine(m)
                                } else {
                                    val first = newDay || older == null || older.senderId != m.senderId || older.kind == MessageKind.SYSTEM || m.createdAt - older.createdAt > 180_000
                                    val last = newer == null || newer.senderId != m.senderId || newer.kind == MessageKind.SYSTEM || newer.createdAt - m.createdAt > 180_000 ||
                                        Time.startOfDay(newer.createdAt) != Time.startOfDay(m.createdAt)
                                    MessageItem(
                                        m = m,
                                        pos = RunPosition(first, last),
                                        isGroup = vm.isRoom || d?.isGroup == true,
                                        style = settings.bubbleStyle,
                                        playing = playing == m.id,
                                        progress = if (playing == m.id) progress else 0f,
                                        highlighted = highlight?.let { it in p } == true,
                                        cb = callbacks,
                                        all = p.all,
                                    )
                                    if (m.id == vm.threadRootId) {
                                        OnPlate { SectionLabel(when (val n = messages.orEmpty().size - 1) { 0 -> "no replies yet"; 1 -> "1 reply"; else -> "$n replies" }, Modifier.padding(top = 8.dp).grounded()) }
                                    }
                                }
                            }
                        }
                    }
                }
                BurstLayer(bursts, Modifier.fillMaxSize())
                FetchSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
            val canSend = if (vm.isRoom) d != null && !d.left && room?.can(Perm.SEND) == true else d != null && !d.left && (self || d.isGroup || d.peer?.state == ContactState.ACCEPTED)
            Composer(
                state = composer,
                enabled = canSend,
                recorder = recorder,
                onText = vm::setText,
                onSend = vm::send,
                onCancelContext = vm::cancelContext,
                newFile = vm::newRecordingFile,
                onVoice = vm::sendVoice,
                onError = { scope.launch { snackbar.showSnackbar(it) } },
                onPlus = { plus = true },
                card = card,
                onDropCard = vm::dropCard,
                looking = looking,
                onLater = { later = true },
                waiting = waiting.size,
                preparing = preparing,
                leaving = tray.leaving,
                onWaiting = { showWaiting = true },
                stickersOpen = panel,
                onStickers = { panel = it },
                onFile = give,
                canAttach = !vm.isRoom || room?.can(Perm.ATTACH) == true,
                hint = room?.room?.slowmode?.takeIf { it > 0 && !moderator }?.let { "Message · one every ${if (it < 60) "$it s" else if (it < 3600) "${it / 60} min" else "${it / 3600} h"}" } ?: "Message",
                suggest = { suggest(it, look, room?.can(Perm.MENTION_ALL) == true) },
            )
            if (panel) StickerPanel(
                stickers = stickers,
                look = look,
                canSend = canSend && (!vm.isRoom || room?.can(Perm.ATTACH) == true),
                onSend = { s, size -> vm.sendSticker(s, size) },
                onServerSticker = { vm.sticker(it) },
                onEmoji = { vm.insert(":$it: ") },
                onKeepServer = { name, bytes -> vm.keepServerPicture(name, bytes) },
                onSendServer = { name, bytes, size -> vm.sendServerPicture(name, bytes, size) },
                onFavourite = { vm.favourite(it) },
                onDrop = { vm.dropSticker(it) },
                onCreate = { making = it },
                onGrow = { growing = it },
            )
        }
        growing?.let { GrowingSticker(it) }
        if (searching) SearchOverlay(vm::search, onOpen = { f ->
            searching = false
            if (f.threadRootId != null && !isThread) onOpenThread(vm.conversationId, f.threadRootId!!) else scope.launch { jump(f.id) }
        }, onClose = { searching = false })
    }
    if (plus) PlusSheet(buildList {
        if (!vm.isRoom || room?.can(Perm.ATTACH) == true) {
            add(PlusItem("Camera", FetchIcons.Camera) { plus = false; if (vm.cameraTaken()) scope.launch { snackbar.showSnackbar("The call is using the camera") } else vm.openCamera() })
            add(PlusItem(if (Device.PC) "Photos or videos" else "Gallery", FetchIcons.Image) { plus = false; gallery() })
            add(PlusItem("File", FetchIcons.File) { plus = false; arrayOf("*/*").let { if (most == 1) oneFile.launch(it) else anyFiles.launch(it) } })
            add(PlusItem("Video note", FetchIcons.Record) { plus = false; filming = true })
            add(PlusItem("Voice", FetchIcons.Mic) { plus = false; speaking = true })
            add(PlusItem("Sound", FetchIcons.Volume) { plus = false; sounding = true })
        }
        if (vm.isRoom && room?.can(Perm.POLLS) == true && !isThread) add(PlusItem("Poll", FetchIcons.Poll) { plus = false; polling = true })
        if (!vm.isRoom || room?.can(Perm.EVENTS) == true) add(PlusItem("Event", FetchIcons.Calendar) { plus = false; planning = true })
        add(PlusItem("Game", FetchIcons.Game) { plus = false; gaming = true })
        add(PlusItem("My look", FetchIcons.Palette) { plus = false; vm.sendLook() })
        add(PlusItem("Sticker", FetchIcons.Smile) { plus = false; panel = true })
    }, onDismiss = { plus = false })
    when (tray.view) {
        Tray.View.CAMERA -> SnapScreen(tray.shots, vm::newSnap, vm::snapped, vm::closeCamera, onProblem = { scope.launch { snackbar.showSnackbar(it) } }, onDismiss = vm::closeCamera)
        Tray.View.REVIEW -> PhotoPreview(
            shots = tray.shots, caption = tray.caption ?: composer.text, onCaption = vm::captionSnaps, onDrawn = vm::redraw, onSend = vm::sendSnaps,
            onProblem = { why -> scope.launch { snackbar.showSnackbar(why) } }, onDismiss = { if (tray.shots.all { it.picked }) vm.dropSnaps() else discarding = true },
            onMore = if (tray.shots.size >= most) null else if (tray.shots.lastOrNull()?.picked == true) ::gallery else vm::openCamera, onRemove = vm::dropSnap, problem = tray.problem,
        )
        Tray.View.NONE -> Unit
    }
    if (discarding) ConfirmDialog(
        if (tray.shots.size == 1) "Throw this photo away?" else "Throw away ${tray.shots.size} photos?", "They haven't been sent and aren't saved anywhere else.".let { if (tray.shots.size == 1) "It hasn't been sent and isn't saved anywhere else." else it },
        "Throw away", vm::dropSnaps, { discarding = false }, destructive = true,
    )
    if (filming) RoundCameraScreen(vm::newRoundFile, vm::sendRound, { scope.launch { snackbar.showSnackbar(it) } }, { filming = false })
    if (speaking) VoiceSheet(recorder, vm::newRecordingFile, vm::sendVoice, { scope.launch { snackbar.showSnackbar(it) } }, { speaking = false })
    if (planning) EventSheet({ vm.plan(it); planning = false }, { planning = false })
    if (gaming) GameSheet({ kind, word -> vm.startGame(kind, word); gaming = false }, { gaming = false })
    if (sounding) SoundSheet(vm, room?.server, { scope.launch { snackbar.showSnackbar(it) } }, { sounding = false })
    film?.let { (f, name) -> FilmViewer(f, name, { keep(f, name) }) { film = null } }
    making?.let { uri -> StickerEditor(uri, onSave = { n, data, sheet -> vm.addSticker(n, data, sheet) }, onProblem = { scope.launch { snackbar.showSnackbar(it) } }, onDismiss = { making = null }) }
    forwarding?.let { all -> ForwardSheet(vm.targets, onSend = { vm.forward(all, it); forwarding = null }, onDismiss = { forwarding = null }) }
    if (later) ScheduleSheet(onPick = { vm.schedule(it); later = false }, onDismiss = { later = false })
    if (showWaiting) ScheduledSheet(waiting, onEdit = { vm.unschedule(it, true); showWaiting = false }, onDrop = { vm.unschedule(it, false) }, onDismiss = { showWaiting = false })
    if (polling) PollSheet(onCreate = { polling = false; vm.poll(it) }, onDismiss = { polling = false })
    if (showPinned) PinnedSheet(pinned, onJump = { m ->
        showPinned = false
        if (m.threadRootId != null) onOpenThread(vm.conversationId, m.threadRootId!!) else callbacks.onJumpTo(m.id)
    }, onDismiss = { showPinned = false })

    album?.let { ids ->
        val all = shown?.firstOrNull { p -> !p.m.deleted && ids.any { it in p } }?.all
        LaunchedEffect(all == null) { if (all == null) album = null }
        if (all != null) PackScreen(
            all, vm::attachment, { vm.keepAll(all) }, onOpen = { at -> viewer = all.map { m -> Leaf(m.id) { vm.attachment(m) } } to at },
            onLongPress = { actionsFor = Piece(listOf(it)) }, onDismiss = { album = null },
        )
    }
    viewer?.let { (leaves, at) -> ImageViewer(leaves, at, ::keep) { viewer = null } }
    actionsFor?.let { p ->
        val m = p.m
        val many = p.all.size > 1
        MessageActions(
            m = m,
            photos = p.all.size,
            canEdit = vm.canEdit(m),
            inThread = isThread,
            onDismiss = { actionsFor = null },
            onReact = { vm.react(p.all, it); actionsFor = null },
            onReply = { vm.reply(m); actionsFor = null; album = null },
            onThread = { actionsFor = null; album = null; callbacks.onOpenThread(m) },
            onCopy = { clipboard.setText(AnnotatedString(m.body)); actionsFor = null },
            onEdit = { vm.edit(m); actionsFor = null },
            onDelete = { confirmDelete = p; actionsFor = null },
            onRetry = { vm.retry(p.all); actionsFor = null },
            canDelete = !vm.isRoom || m.mine || moderator,
            onPin = if (moderator && m.kind != MessageKind.SYSTEM) ({ if (m.pinned) p.all.filter { it.pinned }.forEach { vm.pin(it, false) } else vm.pin(m, true); actionsFor = null }) else null,
            canReact = !self && (!vm.isRoom || room?.can(Perm.REACT) == true),
            onForward = if (vm.canForward(m)) ({ forwarding = p.all; actionsFor = null }) else null,
            onSave = if (vm.canForward(m) && !self) ({ vm.save(p.all); actionsFor = null }) else null,
            onCopyOut = if (many && !m.deleted) ({
                actionsFor = null
                scope.launch { snackbar.showSnackbar(try { "Saved to ${vm.keepAll(p.all)}" } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { "Couldn't save them: ${e.message}" }) }
            }) else ((m.effect as? Fx.File)?.let { files[it.hash]?.path } ?: m.attachment?.localPath?.takeIf { m.kind == MessageKind.IMAGE || m.effect is Fx.Round })?.let { path -> { copying = File(path); copyTo.launch(File(path).name); actionsFor = null } },
            onKeepSound = if (m.effect is Fx.Clip) ({ vm.keepClip(m); actionsFor = null }) else null,
            onKeepSticker = if (m.effect is Fx.Sticker) ({ vm.keepSticker(m); actionsFor = null }) else null,
            keepable = look?.let { l -> pictureNames(m).mapNotNull { n -> (l.stickers[n].takeIf { m.sticker == n } ?: l.emoji[n])?.let { n to it } } }.orEmpty(),
            onKeepPicture = { n, b -> vm.keepServerPicture(n, b); actionsFor = null },
        )
    }
    confirmDelete?.let { p ->
        DeleteDialog(
            m = p.m,
            photos = p.all.size,
            inRoom = vm.isRoom,
            onForMe = { vm.deleteForMe(p.all); confirmDelete = null },
            onForEveryone = { vm.deleteForEveryone(p.all); confirmDelete = null },
            onDismiss = { confirmDelete = null },
        )
    }
    if (showMenu && d != null) {
        FetchSheet(onDismiss = { showMenu = false }) {
            ListRow("Search", icon = FetchIcons.Search, onClick = { showMenu = false; searching = true })
            if (vm.isRoom) {
                ListRow("Pinned messages", icon = FetchIcons.Pin, onClick = { showMenu = false; showPinned = true })
            } else if (!self) ListRow(if (d.isGroup) "Group info" else "Contact info", icon = FetchIcons.Info, onClick = {
                showMenu = false; onOpenInfo(d.isGroup, if (d.isGroup) d.conversation.id else d.peer?.id ?: "")
            })
            if (!vm.isRoom && !self) ListRow("Disappearing messages", icon = FetchIcons.Timer, onClick = { showMenu = false; showTimer = true }, trailing = {
                Text(Time.timer(d.conversation.disappearingSeconds), style = Fetch.type.meta, color = c.textSecondary)
            })
            ListRow("Appearance", subtitle = "Background and colours of this chat", icon = FetchIcons.Image, onClick = { showMenu = false; showLook = true })
            if (!self) ListRow(if (d.conversation.muted) "Unmute" else "Mute", icon = if (d.conversation.muted) FetchIcons.Bell else FetchIcons.BellOff, onClick = {
                vm.setMuted(!d.conversation.muted); showMenu = false
            })
        }
    }
    if (showTimer && d != null) {
        FetchSheet(onDismiss = { showTimer = false }) {
            Text("Disappearing messages", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Text(
                "New messages vanish on both sides this long after they're read. Everyone in the chat sees the change.",
                style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            FlowRow(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppSettings.DISAPPEARING_OPTIONS.forEach { s ->
                    Pill(Time.timer(s), d.conversation.disappearingSeconds == s, { vm.setDisappearing(s); showTimer = false })
                }
            }
        }
    }
    if (showLook && d != null) {
        LookSheet(
            own = d.own, ours = d.ours.takeIf { !vm.isRoom && !self }, usesOurs = d.usesShared,
            // On a server its look decides for everyone, and that has its own page.
            canShare = !vm.isRoom && !self && !d.left, isGroup = d.isGroup, style = settings.bubbleStyle, usual = settings.globalChatBackground, frame = frame,
            onPhoto = vm::draftBackground,
            onSave = { everyone, dress -> vm.saveLook(everyone, dress); showLook = false },
            onDismiss = { showLook = false },
        )
    }
    }
}

@Composable
private fun EmptyConversation(title: String, thread: Boolean, server: String?, topic: String?) {
    val c = Fetch.colors
    Column(Modifier.fillMaxSize().padding(32.dp).wrapContentSize().grounded(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (thread) "// no replies yet" else if (server != null) "// quiet in here" else "// sealed channel open", style = Fetch.type.meta, color = c.textMuted)
        Spacer(Modifier.height(6.dp))
        Text(
            if (thread) "Replies here stay out of the main chat." else if (server != null) topic?.ifBlank { null } ?: "Say something in $title. Everyone on $server who can see this room can read it." else "Messages to $title are end-to-end encrypted and stored only on your two devices.",
            style = Fetch.type.small,
            color = c.textSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun MessageActions(
    m: Message,
    photos: Int,
    canEdit: Boolean,
    inThread: Boolean,
    onDismiss: () -> Unit,
    onReact: (String) -> Unit,
    onReply: () -> Unit,
    onThread: () -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    canDelete: Boolean = true,
    onPin: (() -> Unit)? = null,
    canReact: Boolean = true,
    onForward: (() -> Unit)? = null,
    onSave: (() -> Unit)? = null,
    onCopyOut: (() -> Unit)? = null,
    onKeepSticker: (() -> Unit)? = null,
    onKeepSound: (() -> Unit)? = null,
    keepable: List<Pair<String, ByteArray>> = emptyList(),
    onKeepPicture: (String, ByteArray) -> Unit = { _, _ -> },
) {
    val c = Fetch.colors
    val custom = LocalRoomLook.current?.emoji.orEmpty()
    FetchSheet(onDismiss = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
        if (!m.deleted && canReact) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                QUICK_REACTIONS.forEach { e ->
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).clickable { onReact(e) },
                        contentAlignment = Alignment.Center,
                    ) { Text(e, style = Fetch.type.title) }
                }
            }
            if (custom.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 12.dp)) {
                items(custom.toSortedMap().toList(), key = { it.first }) { (name, bytes) -> PictureButton(bytes, name, 28) { onReact(":$name:") } }
            }
        }
        SectionLabel("${if (m.mine) "you" else m.senderName} · ${Time.clock(m.createdAt)} · ${m.state.name.lowercase()}")
        val preview = when {
            m.deleted -> null
            photos > 1 -> "$photos photos" + if (m.body.isBlank()) "" else " · ${m.body}"
            else -> describe(m)
        }
        if (!preview.isNullOrBlank()) {
            Text(
                preview,
                style = Fetch.type.small,
                color = c.textSecondary,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
            )
        }
        if (!m.deleted) {
            ListRow("Reply", icon = FetchIcons.Reply, onClick = onReply)
            if (!inThread && m.threadRootId == null) ListRow("Reply in thread", icon = FetchIcons.Thread, onClick = onThread)
            if (onKeepSound != null) ListRow("Save sound", icon = FetchIcons.Volume, onClick = onKeepSound)
            if (onKeepSticker != null) ListRow("Save sticker", icon = FetchIcons.Smile, onClick = onKeepSticker)
            keepable.take(4).forEach { (n, b) -> ListRow("Save :$n: as a sticker", icon = FetchIcons.Smile, onClick = { onKeepPicture(n, b) }) }
            if (onCopyOut != null) ListRow(if (photos > 1) "Download all" else "Save a copy", icon = FetchIcons.Download, onClick = onCopyOut)
            if (onForward != null) ListRow("Forward", icon = FetchIcons.Forward, onClick = onForward)
            if (onSave != null) ListRow(if (photos > 1) "Save messages" else "Save message", icon = FetchIcons.Bookmark, onClick = onSave)
            if (m.body.isNotBlank() && (m.effect as? Fx)?.let { !it.secret && !Fx.onMedia(it) } != false) ListRow("Copy text", icon = FetchIcons.Copy, onClick = onCopy)
            if (onPin != null) ListRow(if (m.pinned) "Unpin" else "Pin", icon = FetchIcons.Pin, onClick = onPin)
            if (canEdit) ListRow("Edit", icon = FetchIcons.Edit, onClick = onEdit)
            if (m.state == com.fetch.core.model.DeliveryState.FAILED) ListRow("Retry sending", icon = FetchIcons.Refresh, onClick = onRetry)
        }
        if (canDelete) ListRow("Delete", icon = FetchIcons.Trash, destructive = true, onClick = onDelete)
        }
    }
}

/** Server pictures a message uses: its sticker or the emoji in its text. */
private fun pictureNames(m: Message): List<String> = (listOfNotNull(m.sticker) + Regex(":([a-z0-9_]{2,24}):").findAll(m.body).map { it.groupValues[1] }).distinct()

@Composable
private fun DeleteDialog(m: Message, photos: Int, inRoom: Boolean, onForMe: () -> Unit, onForEveryone: () -> Unit, onDismiss: () -> Unit) {
    val what = if (photos > 1) "$photos photos" else "message"
    if (inRoom && !m.deleted) {
        // Never accepted by the host, so it exists only here.
        val local = m.state == com.fetch.core.model.DeliveryState.FAILED
        ConfirmDialog(
            "Delete $what?", if (local) (if (photos > 1) "They were never sent." else "It was never sent.") else if (photos > 1) "They disappear for everyone in this room." else if (m.mine) "It disappears for everyone in this room." else "${m.senderName}'s message disappears for everyone in this room.",
            "Delete", if (local) onForMe else onForEveryone, onDismiss, destructive = true,
        )
        return
    }
    if (!m.mine || m.deleted) {
        ConfirmDialog("Delete $what?", (if (photos > 1) "They" else "It") + " will be removed from this ${Device.NAME} only.", "Delete for me", onForMe, onDismiss, destructive = true)
        return
    }
    FetchSheet(onDismiss = onDismiss) {
        Text("Delete $what", style = Fetch.type.title, color = Fetch.colors.text, modifier = Modifier.padding(16.dp))
        ListRow("Delete for everyone", subtitle = if (photos > 1) "Their devices remove them as well" else "Their devices remove it as well", icon = FetchIcons.Trash, destructive = true, onClick = onForEveryone)
        ListRow("Delete for me", icon = FetchIcons.Trash, onClick = onForMe)
    }
}
