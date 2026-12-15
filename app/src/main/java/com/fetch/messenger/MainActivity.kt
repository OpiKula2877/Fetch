package com.fetch.messenger

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val identityRepository by lazy { IdentityRepository(applicationContext) }
    private val contactStore by lazy { ContactStore(applicationContext) }
    private val messageStore by lazy { MessageStore(applicationContext, identityRepository) }
    private val relayService by lazy {
        NostrRelayService(applicationContext, identityRepository, contactStore, messageStore)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MessageSyncScheduler.ensurePeriodic(applicationContext)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    IdentityScreen(
                        repository = identityRepository,
                        contactStore = contactStore,
                        messageStore = messageStore,
                        relayService = relayService,
                        onTakePhotoPermission = { uri ->
                            runCatching {
                                contentResolver.takePersistableUriPermission(
                                    uri,
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                                )
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        MessageSyncRuntime.setForeground(true)
        MessageSyncScheduler.enqueueImmediate(applicationContext)
        relayService.start()
    }

    override fun onPause() {
        MessageSyncRuntime.setForeground(false)
        relayService.stop()
        super.onPause()
    }

    override fun onDestroy() {
        relayService.close()
        super.onDestroy()
    }
}

@Composable
private fun IdentityScreen(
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
    var saveMessage by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var photoBitmap by remember(photoUri) { mutableStateOf<ImageBitmap?>(null) }
    var contactPassword by remember { mutableStateOf("") }
    var passwordSaving by remember { mutableStateOf(false) }
    var passwordMessage by remember { mutableStateOf<String?>(null) }
    var hasContactPassword by remember { mutableStateOf(repository.hasContactPassword()) }
    var codeToAdd by remember { mutableStateOf("") }
    var passwordToAdd by remember { mutableStateOf("") }
    var addingContact by remember { mutableStateOf(false) }
    var contactActionMessage by remember { mutableStateOf<String?>(null) }
    var answeringRequest by remember { mutableStateOf<String?>(null) }
    var selectedContact by remember { mutableStateOf<SavedContact?>(null) }
    var chatDraft by remember { mutableStateOf("") }
    var sendingChat by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = LocalClipboardManager.current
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

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(updateVersion) {
        contactStore.takeLastResult()?.let { contactActionMessage = it }
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onTakePhotoPermission(uri)
            photoUri = uri
            saveMessage = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start
    ) {
        Text("Fetch", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(24.dp))

        when {
            identity == null && loadingError == null -> {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text("Creating your identity…")
            }
            loadingError != null -> {
                Text("Identity could not be loaded", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(loadingError.orEmpty())
            }
            identity != null -> {
                Text("Your identity", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text("Share this public code so others can add you.")
                Spacer(Modifier.height(8.dp))
                SelectionContainer {
                    Text(identity?.publicCode.orEmpty(), style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    clipboard.setText(AnnotatedString(identity?.publicCode.orEmpty()))
                    saveMessage = "Code copied."
                }) {
                    Text("Copy code")
                }

                Spacer(Modifier.height(24.dp))
                Text("Your profile", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (photoBitmap != null) {
                        Image(
                            bitmap = photoBitmap!!,
                            contentDescription = "Profile photo",
                            modifier = Modifier.size(80.dp).clip(CircleShape),
                            contentScale = ContentScale.Crop
                        )
                    }
                    OutlinedButton(onClick = { photoPicker.launch(arrayOf("image/*")) }) {
                        Text(if (photoUri == null) "Choose profile photo" else "Change profile photo")
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it; saveMessage = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Username") },
                    singleLine = true
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = bio,
                    onValueChange = { bio = it; saveMessage = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Bio") },
                    minLines = 3
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    enabled = !saving && username.isNotBlank(),
                    onClick = {
                        saving = true
                        saveMessage = null
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    repository.saveProfile(username.trim(), bio.trim(), photoUri?.toString())
                                }
                            }.onSuccess {
                                relayService.publishDirectoryAsync()
                                saveMessage = "Profile saved."
                            }.onFailure {
                                saveMessage = "Could not save profile: ${it.message}"
                            }
                            saving = false
                        }
                    }
                ) {
                    Text(if (saving) "Saving…" else "Save profile")
                }
                saveMessage?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it)
                }

                Spacer(Modifier.height(28.dp))
                Text("Contact password", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(6.dp))
                Text("Set or replace the password people need to send you a contact request.")
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = contactPassword,
                    onValueChange = { contactPassword = it; passwordMessage = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (hasContactPassword) "New password" else "Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    enabled = !passwordSaving && contactPassword.isNotBlank(),
                    onClick = {
                        passwordSaving = true
                        passwordMessage = null
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    repository.setContactPassword(contactPassword)
                                }
                            }.onSuccess {
                                hasContactPassword = true
                                contactPassword = ""
                                relayService.publishDirectoryAsync()
                                passwordMessage = "Contact password updated."
                            }.onFailure {
                                passwordMessage = it.message ?: "Contact password could not be saved."
                            }
                            passwordSaving = false
                        }
                    }
                ) {
                    Text(if (passwordSaving) "Saving…" else if (hasContactPassword) "Change password" else "Set password")
                }
                passwordMessage?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it)
                }

                Spacer(Modifier.height(28.dp))
                Text("Contacts", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(6.dp))
                Text(relayStatus)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = codeToAdd,
                    onValueChange = { codeToAdd = it.uppercase(); contactActionMessage = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Contact code") },
                    singleLine = true
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = passwordToAdd,
                    onValueChange = { passwordToAdd = it; contactActionMessage = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Contact password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    enabled = !addingContact && codeToAdd.isNotBlank() && passwordToAdd.isNotBlank(),
                    onClick = {
                        addingContact = true
                        contactActionMessage = "Looking up the public code…"
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    relayService.addContact(codeToAdd, passwordToAdd, username.trim(), bio.trim())
                                }
                            }.onSuccess {
                                contactActionMessage = it
                                passwordToAdd = ""
                            }.onFailure {
                                contactActionMessage = it.message ?: "Contact request could not be sent."
                            }
                            addingContact = false
                        }
                    }
                ) {
                    Text(if (addingContact) "Sending…" else "Send contact request")
                }
                contactActionMessage?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it)
                }

                if (outgoingRequests.isNotEmpty()) {
                    Spacer(Modifier.height(20.dp))
                    Text("Pending requests", style = MaterialTheme.typography.titleMedium)
                    outgoingRequests.forEach {
                        Text("Waiting for ${it.code}")
                    }
                }

                if (incomingRequests.isNotEmpty()) {
                    Spacer(Modifier.height(20.dp))
                    Text("Contact requests", style = MaterialTheme.typography.titleMedium)
                    incomingRequests.forEach { request ->
                        Spacer(Modifier.height(8.dp))
                        Text(request.username, style = MaterialTheme.typography.titleSmall)
                        Text(request.code)
                        if (request.bio.isNotBlank()) Text(request.bio)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = answeringRequest == null,
                                onClick = {
                                    answeringRequest = request.requestId
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                relayService.respondToRequest(request, accepted = true)
                                            }
                                        }.onFailure {
                                            contactActionMessage = "Could not accept request: ${it.message}"
                                        }
                                        answeringRequest = null
                                    }
                                }
                            ) { Text("Accept") }
                            OutlinedButton(
                                enabled = answeringRequest == null,
                                onClick = {
                                    answeringRequest = request.requestId
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                relayService.respondToRequest(request, accepted = false)
                                            }
                                        }.onFailure {
                                            contactActionMessage = "Could not decline request: ${it.message}"
                                        }
                                        answeringRequest = null
                                    }
                                }
                            ) { Text("Decline") }
                        }
                    }
                }

                if (contacts.isNotEmpty()) {
                    Spacer(Modifier.height(20.dp))
                    Text("Your contacts", style = MaterialTheme.typography.titleMedium)
                    contacts.forEach { contact ->
                        Spacer(Modifier.height(8.dp))
                        Text(contact.username, style = MaterialTheme.typography.titleSmall)
                        Text(contact.code)
                        if (contact.bio.isNotBlank()) Text(contact.bio)
                        OutlinedButton(onClick = {
                            selectedContact = contact
                            chatDraft = ""
                        }) {
                            Text("Open chat")
                        }
                    }
                }
            }
        }
    }

    selectedContact?.let { contact ->
        val code = contact.code.filterNot(Char::isWhitespace)
        val messages = remember(updateVersion, code) { messageStore.messages(code) }
        LaunchedEffect(code) {
            runCatching { withContext(Dispatchers.IO) { relayService.markConversationRead(contact) } }
        }
        AlertDialog(
            onDismissRequest = { if (!sendingChat) selectedContact = null },
            title = { Text(contact.username) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().height(420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(contact.code, style = MaterialTheme.typography.labelMedium)
                    Column(
                        modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (messages.isEmpty()) Text("No messages yet.")
                        messages.forEach { message ->
                            Surface(color = if (message.outgoing) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
                                Column(Modifier.fillMaxWidth().padding(10.dp)) {
                                    Text(message.text)
                                    Text(
                                        if (!message.outgoing) {
                                            if (message.status == "Read") "Read" else "Received"
                                        } else {
                                            when (message.status) {
                                                "Queued" -> "Waiting for internet…"
                                                "Sent" -> "✓ Sent"
                                                "Delivered" -> "✓✓ Delivered"
                                                "Read" -> "✓✓ Read"
                                                else -> message.status
                                            }
                                        },
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = chatDraft,
                        onValueChange = { chatDraft = it.take(NostrRelayService.MAX_MESSAGE_LENGTH) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Message") },
                        maxLines = 4
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !sendingChat && chatDraft.isNotBlank(),
                    onClick = {
                        sendingChat = true
                        val text = chatDraft
                        chatDraft = ""
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) { relayService.sendChatMessage(contact, text) }
                            }.onFailure { contactActionMessage = it.message ?: "Message could not be sent." }
                            sendingChat = false
                        }
                    }
                ) { Text(if (sendingChat) "Sending…" else "Send") }
            },
            dismissButton = {
                TextButton(onClick = { selectedContact = null }) { Text("Close") }
            }
        )
    }
}
