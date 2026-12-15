package com.fetch.messenger

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private val Ink = Color(0xFF0B0A10)
private val Panel = Color(0xFF15131D)
private val PanelRaised = Color(0xFF211D2B)
private val Purple = Color(0xFFB69AFF)
private val PurpleDeep = Color(0xFF7655C8)
private val Mint = Color(0xFF80E4C0)
private val Peach = Color(0xFFFFB28C)
private val Muted = Color(0xFFAAA4B6)
private val White = Color(0xFFF7F3FF)

@Composable
fun FetchTheme(content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = Purple,
        onPrimary = Ink,
        secondary = Mint,
        onSecondary = Ink,
        tertiary = Peach,
        background = Ink,
        onBackground = White,
        surface = Panel,
        onSurface = White,
        surfaceVariant = PanelRaised,
        onSurfaceVariant = Muted,
        outline = Color(0xFF514A5F)
    )
    MaterialTheme(colorScheme = colors, content = content)
}

private enum class HomeTab { Chats, Requests, Profile }

@Composable
fun FetchApp(
    repository: IdentityRepository,
    contactStore: ContactStore,
    messageStore: MessageStore,
    relayService: NostrRelayService,
    onTakePhotoPermission: (Uri) -> Unit
) {
    var identity by remember { mutableStateOf<LocalIdentity?>(null) }
    var loadingError by remember { mutableStateOf<String?>(null) }
    var username by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    var photoBitmap by remember(photoUri) { mutableStateOf<ImageBitmap?>(null) }
    var selectedTab by remember { mutableStateOf(HomeTab.Chats) }
    var settingsOpen by remember { mutableStateOf(false) }
    var selectedContact by remember { mutableStateOf<SavedContact?>(null) }
    var showAddContact by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var saveMessage by remember { mutableStateOf<String?>(null) }
    var contactMessage by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var passwordSaving by remember { mutableStateOf(false) }
    var passwordMessage by remember { mutableStateOf<String?>(null) }
    var hasContactPassword by remember { mutableStateOf(repository.hasContactPassword()) }
    var codeToAdd by remember { mutableStateOf("") }
    var passwordToAdd by remember { mutableStateOf("") }
    var addingContact by remember { mutableStateOf(false) }
    var answeringRequest by remember { mutableStateOf<String?>(null) }
    var chatDraft by remember { mutableStateOf("") }
    var sendingChat by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    val relayStatus by relayService.status.collectAsState()
    val updateVersion by relayService.updateVersion.collectAsState()
    val contacts = remember(updateVersion) { contactStore.contacts() }
    val incomingRequests = remember(updateVersion) { contactStore.incomingRequests() }
    val outgoingRequests = remember(updateVersion) { contactStore.outgoingRequests() }

    LaunchedEffect(Unit) {
        runCatching { withContext(Dispatchers.IO) { repository.loadOrCreateIdentity() } }
            .onSuccess { loaded ->
                identity = loaded
                username = loaded.username
                bio = loaded.bio
                photoUri = loaded.photoUri?.let(Uri::parse)
            }
            .onFailure { loadingError = it.message ?: "Unable to load your identity." }
    }
    LaunchedEffect(photoUri) {
        photoBitmap = withContext(Dispatchers.IO) {
            photoUri?.let { uri -> runCatching { repository.openProfileImage(uri) }.getOrNull() }
        }
    }
    LaunchedEffect(updateVersion) {
        contactStore.takeLastResult()?.let { contactMessage = it }
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onTakePhotoPermission(uri)
            photoUri = uri
            saveMessage = null
        }
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val permissionPreferences = context.getSharedPreferences("fetch_ui", android.content.Context.MODE_PRIVATE)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            !permissionPreferences.getBoolean("notification_prompted", false) &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            permissionPreferences.edit().putBoolean("notification_prompted", true).apply()
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Surface(Modifier.fillMaxSize(), color = Ink) {
        Column(
            Modifier.fillMaxSize()
                .padding(WindowInsets.statusBars.asPaddingValues())
                .padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())
        ) {
            FetchTopBar(
                username = username,
                photo = photoBitmap,
                settingsOpen = settingsOpen,
                onSettings = { settingsOpen = !settingsOpen }
            )

            if (identity == null && loadingError == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Purple)
                        Spacer(Modifier.height(16.dp))
                        Text("Preparing your private space", color = Muted)
                    }
                }
            } else if (loadingError != null) {
                EmptyState(
                    symbol = "!",
                    title = "Your identity could not be opened",
                    subtitle = loadingError.orEmpty(),
                    action = "Try again",
                    onAction = {
                        loadingError = null
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { repository.loadOrCreateIdentity() } }
                                .onSuccess { identity = it; username = it.username; bio = it.bio }
                                .onFailure { loadingError = it.message ?: "Unable to load your identity." }
                        }
                    }
                )
            } else if (settingsOpen) {
                SettingsScreen(
                    relayStatus = relayStatus,
                    hasPassword = hasContactPassword,
                    password = password,
                    passwordMessage = passwordMessage,
                    passwordSaving = passwordSaving,
                    onPasswordChange = { password = it; passwordMessage = null },
                    onSavePassword = {
                        passwordSaving = true
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { repository.setContactPassword(password) } }
                                .onSuccess {
                                    hasContactPassword = true
                                    password = ""
                                    relayService.publishDirectoryAsync()
                                    passwordMessage = "Contact password updated."
                                }
                                .onFailure { passwordMessage = it.message ?: "Could not save your password." }
                            passwordSaving = false
                        }
                    },
                    onAddContact = { showAddContact = true }
                )
            } else {
                when (selectedTab) {
                    HomeTab.Chats -> ChatsScreen(
                        contacts = contacts,
                        messageStore = messageStore,
                        updateVersion = updateVersion,
                        search = search,
                        onSearch = { search = it },
                        onOpenContact = { selectedContact = it; chatDraft = "" },
                        onAddContact = { showAddContact = true }
                    )
                    HomeTab.Requests -> RequestsScreen(
                        incoming = incomingRequests,
                        outgoing = outgoingRequests,
                        answeringRequest = answeringRequest,
                        actionMessage = contactMessage,
                        onAccept = { request ->
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            answeringRequest = request.requestId
                            scope.launch {
                                runCatching {
                                    withContext(Dispatchers.IO) { relayService.respondToRequest(request, accepted = true) }
                                }.onSuccess { contactMessage = "You're now connected with ${request.username}." }
                                    .onFailure { contactMessage = "Could not accept request: ${it.message}" }
                                answeringRequest = null
                            }
                        },
                        onDecline = { request ->
                            answeringRequest = request.requestId
                            scope.launch {
                                runCatching {
                                    withContext(Dispatchers.IO) { relayService.respondToRequest(request, accepted = false) }
                                }.onSuccess { contactMessage = "Request declined." }
                                    .onFailure { contactMessage = "Could not decline request: ${it.message}" }
                                answeringRequest = null
                            }
                        }
                    )
                    HomeTab.Profile -> ProfileScreen(
                        identity = identity,
                        username = username,
                        bio = bio,
                        photo = photoBitmap,
                        saveMessage = saveMessage,
                        saving = saving,
                        onUsernameChange = { username = it; saveMessage = null },
                        onBioChange = { bio = it; saveMessage = null },
                        onPickPhoto = { photoPicker.launch(arrayOf("image/*")) },
                        onCopyCode = {
                            clipboard.setText(AnnotatedString(identity?.publicCode.orEmpty()))
                            saveMessage = "Public code copied."
                        },
                        onSave = {
                            saving = true
                            scope.launch {
                                runCatching {
                                    withContext(Dispatchers.IO) {
                                        repository.saveProfile(username.trim(), bio.trim(), photoUri?.toString())
                                        repository.loadOrCreateIdentity()
                                    }
                                }.onSuccess {
                                    identity = it
                                    relayService.publishDirectoryAsync()
                                    saveMessage = "Profile saved."
                                }.onFailure { saveMessage = "Could not save profile: ${it.message}" }
                                saving = false
                            }
                        }
                    )
                }
                BottomNavigation(
                    selected = selectedTab,
                    requestCount = incomingRequests.size,
                    onSelect = { selectedTab = it }
                )
            }
        }
    }

    if (showAddContact) {
        AddContactDialog(
            code = codeToAdd,
            password = passwordToAdd,
            busy = addingContact,
            message = contactMessage,
            onCode = { codeToAdd = it.uppercase(); contactMessage = null },
            onPassword = { passwordToAdd = it; contactMessage = null },
            onDismiss = { if (!addingContact) showAddContact = false },
            onSubmit = {
                addingContact = true
                contactMessage = "Looking up the public code…"
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            relayService.addContact(codeToAdd, passwordToAdd, username.trim(), bio.trim())
                        }
                    }.onSuccess {
                        contactMessage = it
                        passwordToAdd = ""
                        showAddContact = false
                        selectedTab = HomeTab.Requests
                    }.onFailure { contactMessage = it.message ?: "Contact request could not be sent." }
                    addingContact = false
                }
            }
        )
    }

    selectedContact?.let { contact ->
        ChatDialog(
            contact = contact,
            messageStore = messageStore,
            updateVersion = updateVersion,
            draft = chatDraft,
            sending = sendingChat,
            onDraft = { chatDraft = it.take(NostrRelayService.MAX_MESSAGE_LENGTH) },
            onClose = { selectedContact = null },
            onOpened = { scope.launch { withContext(Dispatchers.IO) { relayService.markConversationRead(contact) } } },
            onSend = {
                val body = chatDraft
                chatDraft = ""
                sendingChat = true
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { relayService.sendChatMessage(contact, body) } }
                        .onFailure { contactMessage = it.message ?: "Message could not be sent." }
                    sendingChat = false
                }
            }
        )
    }
}

@Composable
private fun FetchTopBar(username: String, photo: ImageBitmap?, settingsOpen: Boolean, onSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(15.dp))
                .background(Brush.linearGradient(listOf(Purple, PurpleDeep))),
            contentAlignment = Alignment.Center
        ) { Text("f", color = Ink, fontSize = 28.sp, fontWeight = FontWeight.Black) }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text("fetch", color = White, fontSize = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp)
            Text("PRIVATE MESSENGER", color = Muted, fontSize = 9.sp, letterSpacing = 1.8.sp)
        }
        if (photo != null) {
            Image(photo, contentDescription = "Your profile", Modifier.size(34.dp).clip(CircleShape), contentScale = ContentScale.Crop)
            Spacer(Modifier.width(9.dp))
        } else if (username.isNotBlank()) {
            InitialAvatar(username, Modifier.size(34.dp), color = PurpleDeep)
            Spacer(Modifier.width(9.dp))
        }
        Surface(
            onClick = onSettings,
            modifier = Modifier.height(42.dp),
            shape = RoundedCornerShape(15.dp),
            color = if (settingsOpen) Purple else PanelRaised
        ) {
            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("⚙", color = if (settingsOpen) Ink else Purple, fontSize = 17.sp)
                Spacer(Modifier.width(7.dp))
                Text(if (settingsOpen) "Done" else "Settings", color = if (settingsOpen) Ink else White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun ColumnScope.ChatsScreen(
    contacts: List<SavedContact>,
    messageStore: MessageStore,
    updateVersion: Int,
    search: String,
    onSearch: (String) -> Unit,
    onOpenContact: (SavedContact) -> Unit,
    onAddContact: () -> Unit
) {
    val filtered = remember(contacts, search) {
        contacts.filter { it.username.contains(search, true) || it.code.contains(search, true) }
    }
    Column(Modifier.weight(1f).fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("Your space", color = Muted, fontSize = 13.sp)
                Text("Messages", color = White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            }
            Surface(color = Color(0xFF10251F), shape = RoundedCornerShape(30.dp)) {
                Row(Modifier.padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Mint))
                    Spacer(Modifier.width(7.dp))
                    Text("PRIVATE", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                }
            }
        }
        OutlinedTextField(
            value = search,
            onValueChange = onSearch,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            placeholder = { Text("Search your contacts", color = Muted) },
            leadingIcon = { Text("⌕", color = Purple, fontSize = 26.sp) },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            colors = androidx.compose.material3.TextFieldDefaults.colors(
                focusedContainerColor = Panel,
                unfocusedContainerColor = Panel,
                focusedIndicatorColor = Purple,
                unfocusedIndicatorColor = Color.Transparent,
                cursorColor = Purple
            )
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 23.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("CONTACTS", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
            Spacer(Modifier.width(8.dp))
            Surface(color = PanelRaised, shape = CircleShape) {
                Text("${contacts.size}", Modifier.padding(horizontal = 8.dp, vertical = 3.dp), color = Purple, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.weight(1f))
            TextButtonLabel("＋  Add contact", onAddContact)
        }
        if (filtered.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState(
                    symbol = if (search.isBlank()) "✦" else "⌕",
                    title = if (search.isBlank()) "A quieter kind of inbox" else "No contacts found",
                    subtitle = if (search.isBlank()) "Add someone you trust to start an encrypted conversation." else "Try another name or public code.",
                    action = if (search.isBlank()) "Add your first contact" else null,
                    onAction = onAddContact
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 14.dp, end = 14.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(filtered, key = { it.code }) { contact ->
                    ContactRow(contact, messageStore, updateVersion, onOpenContact)
                }
            }
        }
        FloatingAdd(onAddContact)
    }
}

@Composable
private fun ContactRow(contact: SavedContact, messageStore: MessageStore, updateVersion: Int, onOpen: (SavedContact) -> Unit) {
    val code = contact.code.filterNot(Char::isWhitespace)
    val messages = remember(updateVersion, contact.code) { messageStore.messages(code) }
    val latest = messages.lastOrNull()
    val unread = remember(contact.code, messages) { messageStore.unreadCount(code) }
    Surface(
        onClick = { onOpen(contact) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = Color.Transparent
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                InitialAvatar(contact.username, Modifier.size(54.dp), color = AvatarColors[(contact.username.hashCode().ushr(1)) % AvatarColors.size])
                Box(Modifier.align(Alignment.BottomEnd).size(12.dp).clip(CircleShape).background(Mint).padding(2.dp)) {
                    Box(Modifier.fillMaxSize().clip(CircleShape).background(Ink))
                }
            }
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(contact.username.ifBlank { "Fetch user" }, color = White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Spacer(Modifier.height(4.dp))
                Text(
                    latest?.let { if (it.outgoing) "You: ${it.text}" else it.text } ?: contact.bio.ifBlank { contact.code },
                    color = if (unread > 0) White else Muted,
                    fontSize = 13.sp,
                    maxLines = 1
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (latest != null) Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(latest.sentAt)), color = Muted, fontSize = 10.sp)
                if (unread > 0) {
                    Surface(color = PurpleDeep, shape = RoundedCornerShape(12.dp)) {
                        Text("$unread", Modifier.padding(horizontal = 9.dp, vertical = 5.dp), color = White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Text(latest?.let { statusGlyph(it) } ?: "›", color = if (latest?.status == "Read") Mint else Purple, fontSize = 16.sp)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.RequestsScreen(
    incoming: List<ContactRequest>,
    outgoing: List<OutgoingContactRequest>,
    answeringRequest: String?,
    actionMessage: String?,
    onAccept: (ContactRequest) -> Unit,
    onDecline: (ContactRequest) -> Unit
) {
    Column(Modifier.weight(1f).fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 18.dp)) {
            Text("Connections", color = Muted, fontSize = 13.sp)
            Text("Requests", color = White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text("You choose who can join your private space.", color = Muted, fontSize = 13.sp)
        }
        if (actionMessage != null) StatusBanner(actionMessage)
        if (incoming.isEmpty() && outgoing.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState("✧", "Nothing waiting", "New friend requests will appear here with their profile details.")
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (incoming.isNotEmpty()) item { SectionEyebrow("NEW REQUESTS", incoming.size) }
                items(incoming, key = { it.requestId }) { request ->
                    AnimatedVisibility(
                        visible = true,
                        enter = fadeIn() + slideInVertically(initialOffsetY = { it / 5 }),
                        exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 5 })
                    ) {
                        RequestCard(request, answeringRequest == request.requestId, onAccept, onDecline)
                    }
                }
                if (outgoing.isNotEmpty()) item { SectionEyebrow("SENT", outgoing.size) }
                items(outgoing, key = { it.requestId }) { request ->
                    Surface(color = Panel, shape = RoundedCornerShape(18.dp)) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            InitialAvatar("?", Modifier.size(42.dp), color = PurpleDeep)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Waiting for response", color = White, fontWeight = FontWeight.SemiBold)
                                Text(request.code, color = Muted, fontSize = 12.sp)
                            }
                            Text("…", color = Purple, fontSize = 24.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RequestCard(
    request: ContactRequest,
    busy: Boolean,
    onAccept: (ContactRequest) -> Unit,
    onDecline: (ContactRequest) -> Unit
) {
    val tint by animateColorAsState(if (busy) PurpleDeep else PanelRaised, label = "requestCard")
    Surface(color = tint, shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                InitialAvatar(request.username, Modifier.size(52.dp), color = PurpleDeep)
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text(request.username.ifBlank { "Fetch user" }, color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(request.code, color = Purple, fontSize = 11.sp, letterSpacing = 1.sp)
                }
                Text("✦", color = Peach, fontSize = 22.sp)
            }
            if (request.bio.isNotBlank()) {
                Spacer(Modifier.height(13.dp))
                Text(request.bio, color = Color(0xFFD8D2E0), fontSize = 14.sp)
            }
            Spacer(Modifier.height(17.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { onAccept(request) }, enabled = !busy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                    Text(if (busy) "Connecting…" else "Accept")
                }
                OutlinedButton(onClick = { onDecline(request) }, enabled = !busy, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) {
                    Text("Decline")
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.ProfileScreen(
    identity: LocalIdentity?,
    username: String,
    bio: String,
    photo: ImageBitmap?,
    saveMessage: String?,
    saving: Boolean,
    onUsernameChange: (String) -> Unit,
    onBioChange: (String) -> Unit,
    onPickPhoto: () -> Unit,
    onCopyCode: () -> Unit,
    onSave: () -> Unit
) {
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(Modifier.padding(top = 18.dp)) {
            Text("A little about you", color = Muted, fontSize = 13.sp)
            Text("Your profile", color = White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        }
        Surface(
            color = Panel,
            shape = RoundedCornerShape(25.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (photo != null) Image(photo, "Profile photo", Modifier.size(68.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                    else InitialAvatar(username, Modifier.size(68.dp), PurpleDeep)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(username.ifBlank { "Your name" }, color = White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("YOUR FETCH IDENTITY", color = Muted, fontSize = 10.sp, letterSpacing = 1.2.sp)
                    }
                    TextButton(onClick = onPickPhoto) { Text("Edit photo", color = Purple) }
                }
                Spacer(Modifier.height(19.dp))
                OutlinedTextField(
                    value = username,
                    onValueChange = onUsernameChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Username") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp)
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = bio,
                    onValueChange = onBioChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Bio") },
                    minLines = 3,
                    shape = RoundedCornerShape(16.dp)
                )
                Spacer(Modifier.height(14.dp))
                Button(onClick = onSave, enabled = !saving && username.isNotBlank(), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp)) {
                    Text(if (saving) "Saving your profile…" else "Save changes")
                }
                saveMessage?.let { Text(it, Modifier.padding(top = 10.dp), color = Mint, fontSize = 13.sp) }
            }
        }
        Surface(
            color = Color(0xFF211A34),
            shape = RoundedCornerShape(25.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(19.dp)) {
                Text("YOUR PUBLIC CODE", color = Purple, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 1.8.sp)
                Spacer(Modifier.height(8.dp))
                Text("Share this with someone you trust.", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                SelectionContainer { Text(identity?.publicCode.orEmpty(), color = White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp) }
                Spacer(Modifier.height(13.dp))
                OutlinedButton(onClick = onCopyCode, shape = RoundedCornerShape(14.dp)) { Text("Copy code", color = White) }
            }
        }
    }
}

@Composable
private fun ColumnScope.SettingsScreen(
    relayStatus: String,
    hasPassword: Boolean,
    password: String,
    passwordMessage: String?,
    passwordSaving: Boolean,
    onPasswordChange: (String) -> Unit,
    onSavePassword: () -> Unit,
    onAddContact: () -> Unit
) {
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
        Column(Modifier.padding(top = 20.dp, bottom = 4.dp)) {
            Text("Make Fetch yours", color = Muted, fontSize = 13.sp)
            Text("Settings", color = White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        }
        Surface(color = Panel, shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp)) {
                Text("Contact access", color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Spacer(Modifier.height(4.dp))
                Text("Set a password people need before they can request to connect.", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(13.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (hasPassword) "New contact password" else "Contact password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done)
                )
                Spacer(Modifier.height(10.dp))
                Button(onClick = onSavePassword, enabled = !passwordSaving && password.isNotBlank(), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Text(if (passwordSaving) "Saving…" else if (hasPassword) "Change password" else "Set password")
                }
                passwordMessage?.let { Text(it, Modifier.padding(top = 9.dp), color = Mint, fontSize = 13.sp) }
            }
        }
        Surface(color = Panel, shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp)) {
                Text("People", color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Spacer(Modifier.height(4.dp))
                Text("Add someone by their public code and contact password.", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onAddContact, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Text("＋  Add a contact", color = White)
                }
            }
        }
        Surface(color = Panel, shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (relayStatus.contains("Connected", true)) Mint else Peach))
                Spacer(Modifier.width(11.dp))
                Column {
                    Text("Relay connection", color = White, fontWeight = FontWeight.SemiBold)
                    Text(relayStatus, color = Muted, fontSize = 12.sp)
                }
            }
        }
        Surface(color = Color(0xFF211A34), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp)) {
                Text("Private by design", color = Purple, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(5.dp))
                Text("Messages are encrypted between your devices. Your profile stays off the public relay directory.", color = Muted, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun AddContactDialog(
    code: String,
    password: String,
    busy: Boolean,
    message: String?,
    onCode: (String) -> Unit,
    onPassword: (String) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PanelRaised,
        title = { Text("Start a connection", color = White) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Enter the code and password they shared with you.", color = Muted, fontSize = 13.sp)
                OutlinedTextField(code, onCode, label = { Text("Public code") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                OutlinedTextField(password, onPassword, label = { Text("Contact password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                message?.let { Text(it, color = if (it.startsWith("Request sent")) Mint else Peach, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = onSubmit, enabled = !busy && code.isNotBlank() && password.isNotBlank(), shape = RoundedCornerShape(13.dp)) {
                Text(if (busy) "Connecting…" else "Send request")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel", color = Muted) } }
    )
}

@Composable
private fun ChatDialog(
    contact: SavedContact,
    messageStore: MessageStore,
    updateVersion: Int,
    draft: String,
    sending: Boolean,
    onDraft: (String) -> Unit,
    onClose: () -> Unit,
    onOpened: () -> Unit,
    onSend: () -> Unit
) {
    val code = contact.code.filterNot(Char::isWhitespace)
    val messages = remember(updateVersion, code) { messageStore.messages(code) }
    val listState = rememberLazyListState()
    LaunchedEffect(code) { onOpened() }
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex) }
    Dialog(onDismissRequest = { if (!sending) onClose() }) {
        Surface(
            modifier = Modifier.fillMaxWidth().heightIn(min = 420.dp, max = 690.dp).imePadding(),
            shape = RoundedCornerShape(28.dp),
            color = Panel
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                    InitialAvatar(contact.username, Modifier.size(43.dp), PurpleDeep)
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(contact.username, color = White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text("End-to-end encrypted", color = Mint, fontSize = 11.sp)
                    }
                    TextButton(onClick = onClose) { Text("Close", color = Muted) }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF302A3A)))
                if (messages.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("✦", color = Purple, fontSize = 28.sp)
                            Spacer(Modifier.height(8.dp))
                            Text("This conversation is yours alone.", color = Muted, fontSize = 13.sp)
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        items(messages, key = { it.id }) { message ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.outgoing) Arrangement.End else Arrangement.Start) {
                                Column(Modifier.fillMaxWidth(0.84f)) {
                                    Surface(
                                        color = if (message.outgoing) Color(0xFF49356F) else PanelRaised,
                                        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = if (message.outgoing) 5.dp else 18.dp, bottomStart = if (message.outgoing) 18.dp else 5.dp)
                                    ) {
                                        Column(Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
                                            Text(message.text, color = White, fontSize = 14.sp)
                                            Spacer(Modifier.height(5.dp))
                                            Text(messageStatus(message), color = if (message.status == "Read" || message.status == "Delivered") Mint else Muted, fontSize = 10.sp, modifier = Modifier.align(Alignment.End))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 8.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = onDraft,
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Write a message…", color = Muted) },
                        maxLines = 4,
                        shape = RoundedCornerShape(19.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { if (draft.isNotBlank() && !sending) onSend() })
                    )
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        onClick = onSend,
                        enabled = draft.isNotBlank() && !sending,
                        modifier = Modifier.size(50.dp).semantics { contentDescription = "Send message" },
                        shape = CircleShape,
                        color = if (draft.isNotBlank()) Purple else PanelRaised
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            AnimatedContent(sending, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "sendState") {
                                Text(if (it) "…" else "➤", color = if (draft.isNotBlank()) Ink else Muted, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomNavigation(selected: HomeTab, requestCount: Int, onSelect: (HomeTab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF111017)).padding(horizontal = 15.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        NavItem("▤", "Chats", selected == HomeTab.Chats, null) { onSelect(HomeTab.Chats) }
        NavItem("✉", "Requests", selected == HomeTab.Requests, requestCount.takeIf { it > 0 }) { onSelect(HomeTab.Requests) }
        NavItem("◉", "Profile", selected == HomeTab.Profile, null) { onSelect(HomeTab.Profile) }
    }
}

@Composable
private fun NavItem(symbol: String, title: String, selected: Boolean, badge: Int?, onClick: () -> Unit) {
    val color by animateColorAsState(if (selected) Purple else Muted, label = "navColor")
    Column(
        Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(symbol, color = color, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            if (badge != null) {
                Spacer(Modifier.width(5.dp))
                Surface(color = Peach, shape = CircleShape) { Text("$badge", Modifier.padding(horizontal = 5.dp, vertical = 1.dp), color = Ink, fontSize = 9.sp, fontWeight = FontWeight.Bold) }
            }
        }
        Text(title, color = color, fontSize = 10.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
    }
}

@Composable
private fun FloatingAdd(onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 22.dp, bottom = 5.dp), horizontalArrangement = Arrangement.End) {
        Surface(
            onClick = onClick,
            modifier = Modifier.size(56.dp).shadow(14.dp, CircleShape).semantics { contentDescription = "Add a contact" },
            shape = CircleShape,
            color = Purple
        ) { Box(contentAlignment = Alignment.Center) { Text("＋", color = Ink, fontSize = 30.sp, fontWeight = FontWeight.Light) } }
    }
}

@Composable
private fun InitialAvatar(name: String, modifier: Modifier = Modifier, color: Color = PurpleDeep) {
    val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "F"
    Box(modifier.clip(CircleShape).background(Brush.linearGradient(listOf(color, color.copy(alpha = 0.7f)))), contentAlignment = Alignment.Center) {
        Text(initial, color = White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun EmptyState(symbol: String, title: String, subtitle: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 38.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).clip(RoundedCornerShape(25.dp)).background(PanelRaised), contentAlignment = Alignment.Center) {
            Text(symbol, color = Purple, fontSize = 32.sp, fontWeight = FontWeight.Light)
        }
        Spacer(Modifier.height(17.dp))
        Text(title, color = White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(7.dp))
        Text(subtitle, color = Muted, fontSize = 13.sp, lineHeight = 19.sp)
        if (action != null) {
            Spacer(Modifier.height(17.dp))
            Button(onClick = onAction, shape = RoundedCornerShape(14.dp)) { Text(action) }
        }
    }
}

@Composable
private fun TextButtonLabel(text: String, onClick: () -> Unit) {
    Text(text, Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp), color = Purple, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun SectionEyebrow(label: String, count: Int) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        Spacer(Modifier.width(8.dp))
        Text("$count", color = Purple, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun StatusBanner(message: String) {
    Surface(color = Color(0xFF30243D), shape = RoundedCornerShape(15.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
        Text(message, Modifier.padding(13.dp), color = White, fontSize = 13.sp)
    }
}

private fun messageStatus(message: ChatMessage): String = when {
    !message.outgoing && message.status == "Read" -> "Read"
    !message.outgoing -> "Received"
    message.status == "Queued" -> "Not delivered · retrying"
    message.status == "Sent" -> "✓ Sent · waiting for delivery"
    message.status == "Delivered" -> "✓✓ Delivered"
    message.status == "Read" -> "✓✓ Read"
    else -> message.status
}

private fun statusGlyph(message: ChatMessage): String = when {
    message.outgoing && message.status == "Read" -> "✓✓"
    message.outgoing && message.status == "Delivered" -> "✓✓"
    message.outgoing && message.status == "Sent" -> "✓"
    message.outgoing && message.status == "Queued" -> "…"
    else -> "›"
}

private val AvatarColors = listOf(Color(0xFF65479E), Color(0xFF386A67), Color(0xFF8C563D), Color(0xFF554B8D), Color(0xFF3B617E))
