package com.fetch.feature.stories

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.LibraryRepository
import com.fetch.core.data.LocalIdentity
import com.fetch.core.data.Moments
import com.fetch.core.data.Pcm
import com.fetch.core.data.Story
import com.fetch.core.data.StoryFriend
import com.fetch.core.data.StoryRepository
import com.fetch.core.data.StoryRing
import com.fetch.core.data.engine.FetchException
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.database.ClipEntity
import com.fetch.core.database.StickerEntity
import com.fetch.feature.conversation.decodeUpright
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class StoriesViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val stories: StoryRepository,
    private val library: LibraryRepository,
    private val engine: MessagingEngine,
    identity: IdentityRepository,
) : ViewModel() {
    private fun <T> Flow<T>.state(initial: T) = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    val me: StateFlow<LocalIdentity?> = identity.identity
    val rings: StateFlow<List<StoryRing>> = stories.rings.state(emptyList())
    val mine: StateFlow<List<Story>> = stories.mine.state(emptyList())
    val moments: StateFlow<Moments?> = stories.moments.state(null)
    /** Where a tapped notification leads: one of our stories, or MessagingEngine.MOMENTS. */
    val wanted = stories.wanted
    val stickers: StateFlow<List<StickerEntity>> = library.stickers.state(emptyList())
    val clips: StateFlow<List<ClipEntity>> = library.clips.state(emptyList())

    /** Fetches what didn't come through before. */
    fun catchUp() { viewModelScope.launch { runCatching { stories.catchUp() } } }

    suspend fun picture(id: String): File? = runCatching { stories.picture(id) }.getOrNull()
    suspend fun sound(id: String): File? = runCatching { stories.sound(id) }.getOrNull()
    fun viewers(id: String) = stories.viewers(id)
    fun notes(id: String) = stories.notes(id)
    suspend fun comment(id: String, text: String) = stories.comment(id, text)
    fun dropComment(id: String) { viewModelScope.launch { runCatching { stories.dropComment(id) } } }
    fun like(id: String, on: Boolean, onProblem: (String) -> Unit) { viewModelScope.launch { try { stories.like(id, on) } catch (e: FetchException) { onProblem(e.message.orEmpty()) } } }
    fun time() = stories.time()
    fun today() = stories.today().number
    suspend fun spin(red: Boolean) = stories.spin(red)
    suspend fun friends(): List<StoryFriend> = stories.friends()
    fun seen(id: String) { viewModelScope.launch { runCatching { stories.seen(id) } } }
    fun drop(id: String) { viewModelScope.launch { runCatching { stories.drop(id) } } }
    fun chat(id: String, open: (String) -> Unit) { viewModelScope.launch { runCatching { engine.openDirect(id) }.onSuccess(open) } }

    /** A new place for a photo the camera is about to take. */
    fun newPhoto(): File = File(File(context.cacheDir, "photos").apply { mkdirs() }, "story_${System.nanoTime()}.jpg")

    /** The story being made, if there is one. */
    var making by mutableStateOf<Making?>(null)
        private set

    /** [moment]: it will be our photo of the day. */
    fun make(uri: Uri, fonts: FontFamily.Resolver, moment: Boolean = false, onProblem: (String) -> Unit) {
        val m = Making(moment)
        making = m
        viewModelScope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() }
            val taken = if (moment) bytes?.let(::takenOn) else null
            val photo = bytes?.let { withContext(Dispatchers.IO) { runCatching { decodeUpright(it, TALL.toInt())?.picture() }.getOrNull() } }
            if (making !== m) return@launch
            if (taken != null && taken.toEpochDay() != today()) {
                making = null
                return@launch onProblem("That photo is from ${taken.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH))}. The photo of the day has to be from today")
            }
            if (photo == null) { making = null; onProblem("Couldn't read that image"); return@launch }
            val art = Art(photo, fonts)
            m.bench = Workbench(Draft(photo = art.start())); m.art = art
        }
    }

    fun leave() { making = null }

    fun song(m: Making, uri: Uri) {
        m.reading = true
        viewModelScope.launch {
            try {
                val (name, whole) = stories.openSong(uri)
                val s = Song(name.ifEmpty { "Sound" }, stories.cut(uri, 0, minOf(whole, FIRST_CUT)), uri, 0, whole)
                m.bench?.change { it.copy(song = s) }; m.fresh = s
            } catch (e: CancellationException) { throw e } catch (e: Exception) { m.problem = e.message ?: "Couldn't read that sound" }
            m.reading = false
        }
    }

    suspend fun samples(c: ClipEntity): Pcm? = library.samples(c.data)
    suspend fun cut(uri: Uri, from: Long, ms: Long): Pcm = stories.cut(uri, from, ms)

    fun share(m: Making, fonts: FontFamily.Resolver) {
        val d = m.bench?.draft ?: return; val art = m.art ?: return
        if (m.busy) return
        m.busy = true; m.problem = null
        viewModelScope.launch {
            try {
                val jpeg = withContext(Dispatchers.Default) { bake(d, art.photo, fonts) }
                if (m.moment) stories.postMoment(jpeg, WIDE.toInt(), TALL.toInt(), m.title.trim(), m.about.trim(), d.song?.pcm, d.song?.name.orEmpty())
                else stories.post(jpeg, WIDE.toInt(), TALL.toInt(), m.title.trim(), m.about.trim(), m.lasting, m.hidden.orEmpty().toList(), d.song?.pcm, d.song?.name.orEmpty())
                if (making === m) making = null
            } catch (e: CancellationException) { throw e } catch (e: Exception) { m.problem = e.message ?: "Couldn't share it" }
            m.busy = false
        }
    }

    private companion object { const val FIRST_CUT = 15_000L }
}

private val DATES = Regex("""(\d{4}):(\d{2}):(\d{2}) \d{2}:\d{2}:\d{2}""")

/** The day a camera wrote into a photo. An edit adds a later one, so the earliest counts. Null for screenshots and the like. */
fun takenOn(photo: ByteArray): LocalDate? = DATES.findAll(String(photo, 0, minOf(photo.size, 256 * 1024), Charsets.ISO_8859_1))
    .mapNotNull { m -> runCatching { m.destructured.let { (y, mo, d) -> LocalDate.of(y.toInt(), mo.toInt(), d.toInt()) } }.getOrNull() }.filter { it.year > 1990 }.minOrNull()
