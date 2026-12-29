package com.fetch.feature.conversation

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.fetch.core.data.ChatRepository
import com.fetch.core.data.LinkCards
import com.fetch.core.data.MediaRepository
import com.fetch.core.data.ServerRepository
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.ContactState
import com.fetch.core.model.ConversationType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** What another app handed over. [to] is the chat if it was picked in the phone's own list already. */
data class Shared(val photos: List<Uri>, val files: List<Uri>, val text: String, val to: String? = null)

/** What there is to see of a file before it is sent. */
class Glance(val name: String, val size: Long, val mime: String, val picture: Bitmap?)

/** Takes what other apps share into Fetch, and sends it on once somebody said who gets it. */
@Singleton
class Incoming @Inject constructor(
    @ApplicationContext private val context: Context,
    private val chats: ChatRepository,
    servers: ServerRepository,
    private val engine: MessagingEngine,
    private val media: MediaRepository,
    private val snaps: SnapTray,
    private val cards: LinkCards,
    private val store: SettingsStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Files are copied one after the other. */
    private val queue = Mutex()

    private val _waiting = MutableStateFlow<Shared?>(null)
    val waiting: StateFlow<Shared?> = _waiting.asStateFlow()
    /** How far the copy of a file is, by the chat it goes to. */
    private val _copying = MutableStateFlow<Map<String, Float>>(emptyMap())
    val copying: StateFlow<Map<String, Float>> = _copying.asStateFlow()
    private val _problems = Channel<String>(Channel.BUFFERED)
    val problems: Flow<String> = _problems.receiveAsFlow()

    /** Private chats and groups, the latest first, and then everybody we never wrote to. */
    val people: Flow<List<Target>> = combine(chats.conversations(), chats.contacts()) { list, all ->
        val known = all.filter { it.state == ContactState.ACCEPTED }.associateBy { it.id }
        val open = list.filter { if (it.type == ConversationType.DIRECT) it.peerId in known else it.type == ConversationType.GROUP && !it.left }
        val met = open.mapNotNullTo(HashSet()) { it.peerId }
        open.map { Target(it.id, it.title, null, it.avatar, it.type) } +
            known.values.filter { it.id !in met }.sortedBy { it.displayName.lowercase() }.map { Target(DIRECT + it.id, it.displayName, null, it.avatar, ConversationType.DIRECT) }
    }
    val targets: Flow<List<Target>> = combine(people, servers.writable()) { all, rooms ->
        all + Target(MessagingEngine.SAVED, "Saved messages", null, null, ConversationType.SELF) + rooms.map { Target(it.conversationId, it.name, it.server, it.icon, ConversationType.ROOM) }
    }

    /** [type] is what the other app says it is, for files that don't know it themselves. */
    fun offer(uris: List<Uri>, type: String?, text: String, to: String?) {
        scope.launch {
            val (photos, files) = uris.distinct().take(SnapTray.MOST).partition { uri ->
                val mime = mime(uri) ?: type.orEmpty()
                // Made into a photo, these would stand still or not open at all.
                mime.startsWith("image/") && mime != "image/gif" && !mime.startsWith("image/svg")
            }
            if (uris.size > SnapTray.MOST) _problems.send("${SnapTray.MOST} at once are the most")
            _waiting.value = Shared(photos, files, text.trim().take(MessagingEngine.MAX_TEXT), to)
        }
    }
    fun drop() { _waiting.value = null }

    private fun mime(uri: Uri) = runCatching { context.contentResolver.getType(uri) }.getOrNull()

    /** Sends all of [s] with [words] to everybody in [to]. */
    fun send(s: Shared, to: List<Target>, words: String) {
        drop()
        val text = words.trim()
        scope.launch {
            // Under the photos if there are any and it fits there, otherwise a message of its own.
            val caption = if (s.photos.isNotEmpty() && text.length <= CAPTION) text else ""
            val card = if (caption.isEmpty() && text.isNotEmpty() && store.settings.first().linkPreviews) cards.about(text)?.let { url -> withTimeoutOrNull(PATIENCE) { cards.of(url).await() } } else null
            val open = to.filter { t ->
                attempt(t) {
                    if (t.type == ConversationType.SELF) engine.openSaved() else if (t.type == ConversationType.DIRECT) engine.openDirect(t.id.removePrefix(DIRECT))
                    if (text.isNotEmpty() && caption.isEmpty()) engine.sendText(t.id, text, fx = card)
                    snaps.share(t.id, s.photos.map { Shot(it, picked = true) }, caption)
                }
            }
            // A long film takes a while to copy, so everything else has left by then.
            queue.withLock {
                for (t in open) for (uri in s.files) attempt(t) {
                    try { media.sendFile(t.id, uri, null) { part -> _copying.update { it + (t.id to part) } } } finally { _copying.update { it - t.id } }
                }
            }
        }
    }

    private suspend fun attempt(t: Target, what: suspend () -> Unit): Boolean = try { what(); true } catch (e: CancellationException) { throw e } catch (e: Exception) {
        // The right to read it ends with the app that gave it.
        _problems.send("${t.title}: " + if (e is SecurityException) "Couldn't read that file" else e.message ?: "Couldn't send that")
        false
    }

    suspend fun glance(uri: Uri): Glance = withContext(Dispatchers.IO) {
        val (name, size) = media.describe(uri)
        val mime = mime(uri).orEmpty()
        val picture = if (!mime.startsWith("video")) null else runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                r.getFrameAtTime(0)?.let { b ->
                    val k = minOf(1f, 200f / minOf(b.width, b.height))
                    Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
                }
            } finally { r.release() }
        }.getOrNull()
        Glance(name, size, mime, picture)
    }

    private companion object {
        const val DIRECT = "dm:"
        const val CAPTION = 1_000
    }
}
