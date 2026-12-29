package com.fetch.feature.stories

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import com.fetch.core.data.FetchMediaException
import com.fetch.core.data.FilmFile
import com.fetch.core.data.FilmFiles
import com.fetch.core.data.FilmPost
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.TagW
import java.io.File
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
    /** Our own photos of the day, all of them. Only we have them. */
    val archive: StateFlow<List<Story>?> = stories.archive.state(null)
    /** Where a tapped notification leads. */
    val wanted = stories.wanted
    val stickers: StateFlow<List<StickerEntity>> = library.stickers.state(emptyList())
    val clips: StateFlow<List<ClipEntity>> = library.clips.state(emptyList())

    /** Fetches what didn't come through before. */
    fun catchUp() { viewModelScope.launch { runCatching { stories.catchUp() } } }

    suspend fun picture(id: String): File? = runCatching { stories.picture(id) }.getOrNull()
    suspend fun film(id: String): File? = runCatching { stories.film(id) }.getOrNull()
    suspend fun over(id: String): File? = runCatching { stories.over(id) }.getOrNull()
    suspend fun sound(id: String): File? = runCatching { stories.sound(id) }.getOrNull()
    fun viewers(id: String) = stories.viewers(id)
    fun notes(id: String) = stories.notes(id)
    suspend fun comment(id: String, text: String, tags: List<TagW>) = stories.comment(id, text, tags)
    suspend fun taggable(id: String) = stories.taggable(id)
    fun dropComment(id: String) { viewModelScope.launch { runCatching { stories.dropComment(id) } } }
    fun like(id: String, on: Boolean, onProblem: (String) -> Unit) { viewModelScope.launch { try { stories.like(id, on) } catch (e: FetchException) { onProblem(e.message.orEmpty()) } } }
    fun reading(what: Pair<String, Boolean>?) = stories.reading(what)
    /** Its notifications go away, on all our devices. */
    fun readAbout(id: String, hearts: Boolean = false) { viewModelScope.launch { runCatching { stories.readAbout(id, hearts) } } }
    fun time() = stories.time()
    fun today() = stories.today().number
    suspend fun spin(red: Boolean) = stories.spin(red)
    suspend fun friends(): List<StoryFriend> = stories.friends()
    fun seen(id: String) { viewModelScope.launch { runCatching { stories.seen(id) } } }
    fun drop(id: String) { viewModelScope.launch { runCatching { stories.drop(id) } } }
    fun dropKept(id: String, onProblem: (String) -> Unit) { viewModelScope.launch { try { stories.dropKept(id) } catch (e: FetchException) { onProblem(e.message.orEmpty()) } } }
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
            val photo = bytes?.let { withContext(Dispatchers.IO) { runCatching { decodeUpright(it, TALL.toInt())?.picture() }.getOrNull() } }
            if (making !== m) return@launch
            if (photo == null) { making = null; onProblem("Couldn't read that image"); return@launch }
            val art = Art(photo, fonts)
            m.bench = Workbench(Draft(photo = art.start())); m.art = art
        }
    }

    /** The same with a video. */
    fun makeFilm(uri: Uri, fonts: FontFamily.Resolver, onProblem: (String) -> Unit) {
        val m = Making()
        making = m
        viewModelScope.launch {
            var file: File? = null
            try {
                val film = stories.openFilm(uri).also { file = it.file }
                val still = still(film.file, 0) ?: throw FetchMediaException("Couldn't read that video")
                if (making !== m) { film.file.delete(); return@launch }
                val art = Art(still, fonts)
                m.film = film
                m.bench = Workbench(Draft(photo = art.start(), ms = minOf(film.ms, Body.Story.MAX_FILM_MS))); m.art = art
            } catch (e: CancellationException) { file?.delete(); throw e } catch (e: Exception) { file?.delete(); if (making === m) making = null; onProblem(e.message ?: "Couldn't read that video") }
        }
    }

    fun newFilm(): File = stories.newFilm()

    private suspend fun still(file: File, ms: Long): ImageBitmap? = withContext(Dispatchers.IO) { var b: ImageBitmap? = null; FilmFiles.frames(file, listOf(ms), TALL.toInt(), quick = false) { _, p -> b = p.picture() }; b }

    /** Small pictures out of a film, one after another. */
    suspend fun frames(film: FilmFile, at: List<Long>, onFrame: (Int, ImageBitmap) -> Unit) = withContext(Dispatchers.IO) {
        val job = coroutineContext.job
        FilmFiles.frames(film.file, at, 160, quick = true) { i, b -> job.ensureActive(); onFrame(i, b.picture()) }
    }

    fun leave() { making?.film?.file?.delete(); making = null }

    fun song(m: Making, uri: Uri) {
        m.reading = true
        viewModelScope.launch {
            try {
                val f = stories.openSong(uri)
                val cover = f.cover?.let { withContext(Dispatchers.IO) { runCatching { decodeUpright(it, 480)?.picture() }.getOrNull() } }
                val s = Song(f.name.ifEmpty { "Sound" }, stories.cut(uri, 0, minOf(f.ms, FIRST_CUT)), uri, 0, f.ms, f.artist, cover).like(m.bench?.draft?.song)
                m.bench?.song(s); m.fresh = s
            } catch (e: CancellationException) { throw e } catch (e: Exception) { m.problem = e.message ?: "Couldn't read that sound" }
            m.reading = false
        }
    }

    /** Another photo on top of the story. */
    fun photo(m: Making, uri: Uri) = picture(m, uri, 1080) { p -> m.bench?.add { Stuck(it, Place(), "Photo", p, Cut.ROUND) } }
    fun cover(m: Making, uri: Uri) = picture(m, uri, 480) { p -> m.bench?.let { b -> b.draft.song?.let { b.song(it.copy(cover = p)) } } }

    private fun picture(m: Making, uri: Uri, side: Int, use: (ImageBitmap) -> Unit) {
        viewModelScope.launch {
            val p = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { decodeUpright(it, side)?.picture() } }.getOrNull() }
            if (p == null) m.problem = "Couldn't read that image" else use(p)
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
                val film = m.film
                // A story shows how it begins until its film is there, and that may be further on than where the file begins.
                val photo = if (film != null && d.from > 0) still(film.file, d.from) ?: art.photo else art.photo
                val jpeg = withContext(Dispatchers.Default) { bake(d, photo, fonts) }
                val post = film?.let { FilmPost(it.file, d.from, d.ms, d.own, withContext(Dispatchers.Default) { bakeOver(d, photo, fonts) }, art.spot(d)) }
                val moving = art.moving(d)
                if (m.moment) stories.postMoment(jpeg, WIDE.toInt(), TALL.toInt(), m.title.trim(), m.about.trim(), d.song?.pcm, d.song?.name.orEmpty(), song = moving)
                else stories.post(jpeg, WIDE.toInt(), TALL.toInt(), m.title.trim(), m.about.trim(), m.lasting, m.hidden.orEmpty().toList(), d.song?.pcm, d.song?.name.orEmpty(), song = moving, film = post) { m.done = it }
                if (making === m) leave()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { m.problem = e.message ?: "Couldn't share it" }
            m.busy = false; m.done = null
        }
    }

    private companion object { const val FIRST_CUT = 15_000L }
}
