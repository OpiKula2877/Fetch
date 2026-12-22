package com.fetch.feature.conversation

import com.fetch.core.designsystem.QUICK_REACTIONS
import com.fetch.core.designsystem.tintOrNull
import com.fetch.core.designsystem.SHARED_PICTURE
import com.fetch.core.designsystem.Preset
import com.fetch.core.designsystem.ChatBackground
import com.fetch.core.designsystem.AccentScope
import androidx.compose.foundation.layout.width
import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
    AccentScope(state?.accent ?: 0, state?.look?.accent2 ?: 0) { Conversation(onBack, onOpenThread, onOpenInfo, onCall, vm) }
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
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val snackbar = remember { SnackbarHostState() }
    val recorder = remember { VoiceRecorder(context, scope) }
    val player = remember { VoicePlayer(scope) }
    val playing by player.playing.collectAsState()
    val progress by player.progress.collectAsState()
    val listState = rememberLazyListState()
    var actionsFor by remember { mutableStateOf<Message?>(null) }
    var confirmDelete by remember { mutableStateOf<Message?>(null) }
    var showTimer by remember { mutableStateOf(false) }
    var showBackground by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var viewer by remember { mutableStateOf<File?>(null) }
    var highlight by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { vm.errors.collect { snackbar.showSnackbar(it) } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onVisible(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vm.onVisible(false); player.stop() }
    DisposableEffect(Unit) { onDispose { player.stop(); recorder.cancel() } }
    ScreenshotWatcher(enabled = settings.screenshotNotice && !vm.isRoom, onScreenshot = vm::screenshot)

    // Keep the newest message in view when I send something or I'm already at the bottom.
    val newestId = messages?.firstOrNull()?.id
    LaunchedEffect(newestId) {
        if (newestId != null && (listState.firstVisibleItemIndex <= 2 || messages?.firstOrNull()?.mine == true)) listState.animateScrollToItem(0)
    }
    BackHandler(composer.editing != null || composer.replyTo != null) { vm.cancelContext() }

    val room by vm.room.collectAsStateWithLifecycle()
    val ongoing by vm.ongoing.collectAsStateWithLifecycle()
    val pinned by vm.pinned.collectAsStateWithLifecycle()
    var plus by remember { mutableStateOf(false) }
    var polling by remember { mutableStateOf(false) }
    var showPinned by remember { mutableStateOf(false) }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) vm.sendImage(uri) }
    val server = room?.server
    val look = remember(server?.assets, server?.state) {
        server?.let { s -> RoomLook(s.emoji, s.stickers, s.members.map { it.name }, s::avatar, s::colors) { id -> s.state?.bot(id) != null } }
    }
    val moderator = room?.can(Perm.MANAGE_MESSAGES) == true

    val d = detail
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
        sealed && server?.hostOnline == true -> "encrypted with its own key"
        vm.isRoom -> server?.let { s -> s.name + if (s.hostOnline) " · ${s.online.count { id -> s.state?.member(id) != null }} online" else " · host offline" }
        d.conversation.typing.isNotEmpty() -> if (d.isGroup) "${d.conversation.typing.joinToString(", ")} typing…" else "typing…"
        d.isGroup -> if (d.left) "you left" else "group · end-to-end"
        d.peer?.state != ContactState.ACCEPTED -> "not connected"
        d.peer?.presence == PresenceStatus.ONLINE -> "online"
        else -> Time.lastSeen(d.peer?.lastSeen)
    }?.let { s -> if ((d?.conversation?.disappearingSeconds ?: 0) > 0 && !isThread) "$s · ⏱ ${Time.timer(d!!.conversation.disappearingSeconds)}" else s }

    val callbacks = remember {
        object : BubbleCallbacks {
            override fun onLongPress(m: Message) { actionsFor = m }
            override fun onSwipeReply(m: Message) = vm.reply(m)
            override fun onReaction(m: Message, emoji: String) = vm.react(m, emoji)
            override fun onOpenThread(m: Message) = onOpenThread(vm.conversationId, m.id)
            override fun onRetry(m: Message) = vm.retry(m)
            override fun onOpenImage(file: File) { viewer = file }
            override fun onJumpTo(id: String) {
                val idx = vm.messages.value?.indexOfFirst { it.id == id } ?: -1
                if (idx >= 0) scope.launch { listState.animateScrollToItem(idx); highlight = id; kotlinx.coroutines.delay(1200); highlight = null }
            }
            override fun onToggleVoice(m: Message, file: File) = player.toggle(m.id, file)
            override fun onVote(m: Message, options: List<Int>) = vm.vote(m, options).let {}
            override suspend fun load(m: Message): File? = vm.attachment(m)
        }
    }

    CompositionLocalProvider(LocalRoomLook provides look) {
    Box(Modifier.fillMaxSize()) {
        val shared = server?.state?.look?.backdrop?.takeIf { settings.serverLooks && it.isNotEmpty() }?.let { if (it == SHARED_PICTURE) it else "preset:$it" }
        val own = d?.background
        ChatBackground(own ?: shared ?: settings.globalChatBackground, picture = server?.backdrop, tint = if (own == null && shared != null) server?.state?.accent?.tintOrNull() else null)
        Column(Modifier.fillMaxSize()) {
            FetchTopBar(
                title = title,
                subtitle = subtitle,
                onBack = onBack,
                leading = if (!isThread && vm.isRoom) ({
                    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { Icon(if (sealed) FetchIcons.Lock else FetchIcons.Hash, null, tint = c.textSecondary, modifier = Modifier.size(18.dp)) }
                }) else if (!isThread && d != null) ({
                    Avatar(d.conversation.title, d.conversation.avatar, size = 32.dp, square = d.isGroup, presence = d.peer?.presence)
                }) else null,
                onTitleClick = if (vm.isRoom && !isThread) ({ onOpenInfo(true, vm.conversationId) }) else if (d != null && !isThread) ({ onOpenInfo(d.isGroup, if (d.isGroup) d.conversation.id else d.peer?.id ?: "") }) else null,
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
                val list = messages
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
                        itemsIndexed(list, key = { _, m -> m.id }, contentType = { _, m -> m.kind }) { i, m ->
                            // reverseLayout: index 0 is newest. "previous" is older (i + 1), "next" is newer (i - 1).
                            val older = list.getOrNull(i + 1)
                            val newer = list.getOrNull(i - 1)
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
                                        highlighted = highlight == m.id,
                                        cb = callbacks,
                                    )
                                    if (m.id == vm.threadRootId) {
                                        SectionLabel(when (list.size) { 1 -> "no replies yet"; 2 -> "1 reply"; else -> "${list.size - 1} replies" }, Modifier.padding(top = 8.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                FetchSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
            val canSend = if (vm.isRoom) d != null && !d.left && room?.can(Perm.SEND) == true else d != null && !d.left && (d.isGroup || d.peer?.state == ContactState.ACCEPTED)
            Composer(
                state = composer,
                enabled = canSend,
                recorder = recorder,
                onText = vm::setText,
                onSend = vm::send,
                onCancelContext = vm::cancelContext,
                onImage = vm::sendImage,
                newFile = vm::newRecordingFile,
                onVoice = vm::sendVoice,
                onError = { scope.launch { snackbar.showSnackbar(it) } },
                onPlus = if (vm.isRoom) ({ plus = true }) else null,
                canAttach = !vm.isRoom || room?.can(Perm.ATTACH) == true,
                hint = room?.room?.slowmode?.takeIf { it > 0 && !moderator }?.let { "Message · one every ${if (it < 60) "$it s" else if (it < 3600) "${it / 60} min" else "${it / 3600} h"}" } ?: "Message",
                suggest = { suggest(it, look, room?.can(Perm.MENTION_ALL) == true) },
            )
        }
    }
    if (plus) PlusSheet(
        canAttach = room?.can(Perm.ATTACH) == true,
        canPoll = room?.can(Perm.POLLS) == true && !isThread,
        look = look,
        onPhoto = { plus = false; photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onPoll = { plus = false; polling = true },
        onSticker = { plus = false; vm.sticker(it) },
        onEmoji = { plus = false; vm.insert(":$it: ") },
        onDismiss = { plus = false },
    )
    if (polling) PollSheet(onCreate = { polling = false; vm.poll(it) }, onDismiss = { polling = false })
    if (showPinned) PinnedSheet(pinned, onJump = { m ->
        showPinned = false
        if (m.threadRootId != null) onOpenThread(vm.conversationId, m.threadRootId!!) else callbacks.onJumpTo(m.id)
    }, onDismiss = { showPinned = false })

    actionsFor?.let { m ->
        MessageActions(
            m = m,
            canEdit = vm.canEdit(m),
            inThread = isThread,
            onDismiss = { actionsFor = null },
            onReact = { vm.react(m, it); actionsFor = null },
            onReply = { vm.reply(m); actionsFor = null },
            onThread = { actionsFor = null; onOpenThread(vm.conversationId, m.id) },
            onCopy = { clipboard.setText(AnnotatedString(m.body)); actionsFor = null },
            onEdit = { vm.edit(m); actionsFor = null },
            onDelete = { confirmDelete = m; actionsFor = null },
            onRetry = { vm.retry(m); actionsFor = null },
            canDelete = !vm.isRoom || m.mine || moderator,
            onPin = if (moderator && m.kind != MessageKind.SYSTEM) ({ vm.pin(m, !m.pinned); actionsFor = null }) else null,
            canReact = !vm.isRoom || room?.can(Perm.REACT) == true,
        )
    }
    confirmDelete?.let { m ->
        DeleteDialog(
            m = m,
            inRoom = vm.isRoom,
            onForMe = { vm.deleteForMe(m); confirmDelete = null },
            onForEveryone = { vm.deleteForEveryone(m); confirmDelete = null },
            onDismiss = { confirmDelete = null },
        )
    }
    if (showMenu && d != null) {
        FetchSheet(onDismiss = { showMenu = false }) {
            if (vm.isRoom) {
                ListRow("Pinned messages", icon = FetchIcons.Pin, onClick = { showMenu = false; showPinned = true })
            } else ListRow(if (d.isGroup) "Group info" else "Contact info", icon = FetchIcons.Info, onClick = {
                showMenu = false; onOpenInfo(d.isGroup, if (d.isGroup) d.conversation.id else d.peer?.id ?: "")
            })
            if (!vm.isRoom) ListRow("Disappearing messages", icon = FetchIcons.Timer, onClick = { showMenu = false; showTimer = true }, trailing = {
                Text(Time.timer(d.conversation.disappearingSeconds), style = Fetch.type.meta, color = c.textSecondary)
            })
            ListRow("Chat background", icon = FetchIcons.Image, onClick = { showMenu = false; showBackground = true })
            ListRow(if (d.conversation.muted) "Unmute" else "Mute", icon = if (d.conversation.muted) FetchIcons.Bell else FetchIcons.BellOff, onClick = {
                vm.setMuted(!d.conversation.muted); showMenu = false
            })
        }
    }
    if (showTimer && d != null) {
        FetchSheet(onDismiss = { showTimer = false }) {
            Text("Disappearing messages", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Text(
                "New messages vanish from both phones this long after they're read. Everyone in the chat sees the change.",
                style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            FlowRow(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppSettings.DISAPPEARING_OPTIONS.forEach { s ->
                    Pill(Time.timer(s), d.conversation.disappearingSeconds == s, { vm.setDisappearing(s); showTimer = false })
                }
            }
        }
    }
    if (showBackground) {
        BackgroundSheet(
            current = d?.background,
            onPick = { vm.setBackground(it); showBackground = false },
            onImage = { vm.setBackgroundImage(it); showBackground = false },
            onDismiss = { showBackground = false },
        )
    }
    viewer?.let { f -> ImageViewer(f) { viewer = null } }
    }
}

@Composable
private fun EmptyConversation(title: String, thread: Boolean, server: String?, topic: String?) {
    val c = Fetch.colors
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(if (thread) "// no replies yet" else if (server != null) "// quiet in here" else "// sealed channel open", style = Fetch.type.meta, color = c.textMuted)
        Spacer(Modifier.height(6.dp))
        Text(
            if (thread) "Replies here stay out of the main chat." else if (server != null) topic?.ifBlank { null } ?: "Say something in $title. Everyone on $server who can see this room can read it." else "Messages to $title are end-to-end encrypted and stored only on your two phones.",
            style = Fetch.type.small,
            color = c.textSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun MessageActions(
    m: Message,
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
) {
    val c = Fetch.colors
    val custom = LocalRoomLook.current?.emoji.orEmpty()
    FetchSheet(onDismiss = onDismiss) {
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
            if (m.body.isNotBlank()) ListRow("Copy text", icon = FetchIcons.Copy, onClick = onCopy)
            if (onPin != null) ListRow(if (m.pinned) "Unpin" else "Pin", icon = FetchIcons.Pin, onClick = onPin)
            if (canEdit) ListRow("Edit", icon = FetchIcons.Edit, onClick = onEdit)
            if (m.state == com.fetch.core.model.DeliveryState.FAILED) ListRow("Retry sending", icon = FetchIcons.Refresh, onClick = onRetry)
        }
        if (canDelete) ListRow("Delete", icon = FetchIcons.Trash, destructive = true, onClick = onDelete)
    }
}

@Composable
private fun DeleteDialog(m: Message, inRoom: Boolean, onForMe: () -> Unit, onForEveryone: () -> Unit, onDismiss: () -> Unit) {
    if (inRoom && !m.deleted) {
        // Never accepted by the host, so it exists only here.
        val local = m.state == com.fetch.core.model.DeliveryState.FAILED
        ConfirmDialog(
            "Delete message?", if (local) "It was never sent." else if (m.mine) "It disappears for everyone in this room." else "${m.senderName}'s message disappears for everyone in this room.",
            "Delete", if (local) onForMe else onForEveryone, onDismiss, destructive = true,
        )
        return
    }
    if (!m.mine || m.deleted) {
        ConfirmDialog("Delete message?", "It will be removed from this phone only.", "Delete for me", onForMe, onDismiss, destructive = true)
        return
    }
    FetchSheet(onDismiss = onDismiss) {
        Text("Delete message", style = Fetch.type.title, color = Fetch.colors.text, modifier = Modifier.padding(16.dp))
        ListRow("Delete for everyone", subtitle = "Their phones remove it as well", icon = FetchIcons.Trash, destructive = true, onClick = onForEveryone)
        ListRow("Delete for me", icon = FetchIcons.Trash, onClick = onForMe)
    }
}

@Composable
private fun BackgroundSheet(current: String?, onPick: (String?) -> Unit, onImage: (android.net.Uri) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) onImage(uri) }
    FetchSheet(onDismiss = onDismiss) {
        Text("Chat background", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        Text("Text stays readable on any choice: photos get dimmed as much as needed.", style = Fetch.type.small, color = c.textSecondary, modifier = Modifier.padding(horizontal = 16.dp))
        FlowRow(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Null means "whatever is usual here": the server's background or the one from Appearance.
            (listOf<Preset?>(null) + Preset.entries).forEach { p ->
                val value = p?.let { "preset:${it.key}" }
                val selected = current == value
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(72.dp, 96.dp).clip(RoundedCornerShape(12.dp))
                            .border(if (selected) 1.5.dp else 0.5.dp, if (selected) c.text else c.stroke, RoundedCornerShape(12.dp))
                            .clickable { onPick(value) },
                        contentAlignment = Alignment.Center,
                    ) { if (p == null) Icon(FetchIcons.Refresh, null, tint = c.textSecondary, modifier = Modifier.size(18.dp)) else ChatBackground(value) }
                    Spacer(Modifier.height(4.dp))
                    Text(p?.label ?: "Default", style = Fetch.type.meta, color = if (selected) c.text else c.textMuted)
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(72.dp, 96.dp).clip(RoundedCornerShape(12.dp)).background(c.surface)
                        .border(0.5.dp, c.stroke, RoundedCornerShape(12.dp))
                        .clickable { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    contentAlignment = Alignment.Center,
                ) { Icon(FetchIcons.Image, null, tint = c.textSecondary, modifier = Modifier.size(20.dp)) }
                Spacer(Modifier.height(4.dp))
                Text("Photo", style = Fetch.type.meta, color = c.textMuted)
            }
        }
    }
}

@Composable
private fun ImageViewer(file: File, onDismiss: () -> Unit) {
    var image by remember(file) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(file) { image = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { decodeSampled(file, 2400) } }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            image?.let {
                Image(
                    it, "Photo", contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 5f)
                                offset = if (scale == 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
                            }
                        }
                        .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
                )
            }
            IconBtn(FetchIcons.Close, "Close", onDismiss, tint = Color.White, modifier = Modifier.statusBarsPadding().padding(8.dp))
        }
    }
}

/** Android 14+ tells apps when the user screenshots them; we tell the other side. */
@Composable
fun ScreenshotWatcher(enabled: Boolean, onScreenshot: () -> Unit) {
    if (Build.VERSION.SDK_INT < 34 || !enabled) return
    val activity = LocalContext.current as? Activity ?: return
    DisposableEffect(activity) {
        val cb = Activity.ScreenCaptureCallback { onScreenshot() }
        runCatching { activity.registerScreenCaptureCallback(activity.mainExecutor, cb) }
        onDispose { runCatching { activity.unregisterScreenCaptureCallback(cb) } }
    }
}

