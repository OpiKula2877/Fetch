package com.fetch.core.data

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.fetch.core.common.SystemClock
import com.fetch.core.crypto.Rand
import com.fetch.core.crypto.toHex
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.data.engine.StoryLink
import com.fetch.core.database.ContactEntity
import com.fetch.core.database.FetchDatabase
import com.fetch.core.database.StoryEntity
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.model.ContactState
import com.fetch.core.model.Rank
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.MomentW
import com.fetch.core.protocol.SongW
import com.fetch.core.protocol.StreakW
import com.fetch.core.protocol.PlaceW
import com.fetch.core.protocol.FilmW
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlin.coroutines.coroutineContext
import com.fetch.core.protocol.Streaks
import com.fetch.core.protocol.WireJson
import kotlinx.serialization.builtins.ListSerializer
import com.fetch.core.database.StoryNoteEntity
import com.fetch.core.protocol.NoteW
import com.fetch.core.protocol.TagW
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** One photo somebody shows for a while. */
data class Story(
    val id: String,
    val mine: Boolean,
    val at: Long,
    val until: Long,
    val seen: Boolean,
    val title: String,
    val about: String,
    /** A little picture for as long as the real one is on its way. */
    val small: ByteArray?,
    val soundName: String?,
    val soundMs: Long,
    /** Its author passes on comments and hearts. */
    val open: Boolean = false,
    val liked: Boolean = false,
    /** A photo of the day, and which day. */
    val day: Long? = null,
    val authorId: String = "",
    /** How the sound shows on the picture. Null if nobody said, as before 1.5.0. */
    val song: SongW? = null,
    /** Where its author was. Null if nobody said, as before 1.5.0. */
    val place: PlaceW? = null,
    /** It moves, and this is where. [soundMs] is how long it is then. */
    val film: FilmW? = null,
) {
    override fun equals(other: Any?) = other is Story && other.id == id && other.seen == seen && other.until == until && other.liked == liked && other.open == open && other.day == day
    override fun hashCode() = id.hashCode()
}

/** Everything one person shows, oldest first. */
data class StoryRing(val authorId: String, val mine: Boolean, val name: String, val avatar: ByteArray?, val stories: List<Story>) {
    val fresh: Boolean get() = !mine && stories.any { !it.seen }
    override fun equals(other: Any?) = other is StoryRing && other.authorId == authorId && other.name == name && other.avatar.contentEquals(avatar) && other.stories == stories
    override fun hashCode() = authorId.hashCode()
}

/** Somebody who can see our stories, or has seen one. */
class StoryFriend(val id: String, val name: String, val avatar: ByteArray?, val hidden: Boolean = false, val at: Long = 0, val liked: Boolean = false)

/** What is known about a sound file. */
class SongFile(val name: String, val ms: Long, val artist: String, val cover: ByteArray?) { operator fun component1() = name; operator fun component2() = ms }

/** A film on its way into a story: [ms] of [file], from [from] on, with [own] of its own sound. [over] and [spot] are as in [FilmW]. */
class FilmPost(val file: File, val from: Long, val ms: Long, val own: Float, val over: ByteArray, val spot: Spot) {
    class Spot(val x: Float, val y: Float, val wide: Float, val tall: Float, val turn: Float, val tint: List<Float>?)
}

/** Somebody who can be named in a comment. [name] is what everybody reads, [shown] what we call them. */
class Taggable(val tag: String, val name: String, val shown: String, val avatar: ByteArray?)

/** A comment under a story. */
data class StoryNote(val id: String, val name: String, val avatar: ByteArray?, val mine: Boolean, val text: String, val at: Long, /** We may take it down. */ val droppable: Boolean, /** Where somebody is named in it. */ val names: List<Named> = emptyList()) {
    class Named(val from: Int, val to: Int, /** That is us. */ val me: Boolean)

    override fun equals(other: Any?) = other is StoryNote && other.id == id && other.name == name
    override fun hashCode() = id.hashCode()
}

/** A story or photo of the day to open at its comments, or with [hearts] at who gave it one. Or MessagingEngine.MOMENTS: all photos of the day. */
data class Wanted(val id: String, val hearts: Boolean = false)

/** Somebody's photo of today and their days in a row. [run] is null as long as there are none. [rank] is the one they show. */
data class MomentFriend(val ring: StoryRing, val run: StreakW?, val rank: Rank? = null)
data class Moments(val mine: MomentFriend, val friends: List<MomentFriend>)

/** Stories and their files: ours on their way out, those of friends on their way in. */
@Singleton
class StoryRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: FetchDatabase,
    private val engine: MessagingEngine,
    private val media: MediaRepository,
    private val line: PhoneLine,
    private val identity: IdentityRepository,
    private val settings: SettingsStore,
    private val notifier: Notifier,
) {
    private val dao = db.stories()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir: File get() = folder(context)

    /** The files of a story: what they are called here, and what a linked computer asks its phone for. */
    private enum class Part(val end: String, val kind: String, val most: Long, val of: (Body.Story) -> Body.Media?) {
        PICTURE(".jpg", StoryRepository.PICTURE, Body.Story.MAX_PICTURE, { it.picture }), SOUND(".m4a", StoryRepository.SOUND, Body.Story.MAX_SOUND, { it.sound }),
        OVER(".over", StoryRepository.OVER, Body.Story.MAX_PICTURE, { it.film?.over }), FILM(".mp4", StoryRepository.FILM, Body.Story.MAX_FILM, { it.film?.film }),
    }
    private fun home(id: String, part: Part) = File(dir, id + part.end)

    init {
        engine.storyFiles = object : StoryLink {
            override fun arrived(id: String) { scope.launch { runCatching { load(id) } } }
            override suspend fun again(story: Body.Story) = runCatching { reship(story) }.getOrNull()
            override fun tidy() { scope.launch { runCatching { clean() } } }
            override suspend fun askTime() = media.askTime()
        }
    }

    /** People who show something now. Unseen ones first, then whoever showed something last. Ours aren't among them. */
    val rings: Flow<List<StoryRing>> = shown { rows, contacts ->
        val known = contacts.associateBy { it.id }
        rows.filter { !it.mine }.groupBy { it.authorId }.mapNotNull { (id, list) ->
            val c = known[id]?.takeIf { it.state == ContactState.ACCEPTED.name } ?: return@mapNotNull null
            StoryRing(id, false, c.shownName, c.avatar, list.mapNotNull(::story).filter { it.day == null })
        }.filter { it.stories.isNotEmpty() }.sortedWith(compareByDescending<StoryRing> { it.fresh }.thenByDescending { it.stories.last().at })
    }

    val mine: Flow<List<Story>> = shown { rows, _ -> rows.filter { it.mine }.mapNotNull(::story).filter { it.day == null } }

    /** All our photos of the day, the oldest first. Once its day is over nobody else has one any more. */
    val archive: Flow<List<Story>> = dao.observeKept().map { rows -> rows.mapNotNull { k -> body(k.body)?.let { story(it, true, "", seen = true, liked = false) } } }.distinctUntilChanged()

    /** Photos of the day: ours and those of friends, who has one first. Friends who never took part aren't there. */
    val moments: Flow<Moments> = combine(shown { rows, contacts -> rows.mapNotNull(::story).filter { it.day != null }.groupBy { it.authorId } to contacts }, dao.observeStreaks(), identity.identity) { (photos, contacts), streaks, who ->
        val runs = streaks.associate { it.id to StreakW(it.fromDay, it.log, it.best, it.seen) }
        val me = who?.id.orEmpty()
        val now = engine.today()
        val friends = contacts.filter { it.state == ContactState.ACCEPTED.name }
            .map { MomentFriend(StoryRing(it.id, false, it.shownName, it.avatar, photos[it.id].orEmpty()), runs[it.id], Rank.of(runs[it.id]?.most ?: 0, it.look().rank)) }
            .sortedWith(compareByDescending<MomentFriend> { it.ring.stories.isNotEmpty() }.thenByDescending { it.ring.fresh }.thenByDescending { it.ring.stories.lastOrNull()?.at ?: 0 }.thenByDescending { Streaks.current(it.run, now.number, now.hour) }.thenBy { it.ring.name.lowercase() })
        Moments(MomentFriend(StoryRing(me, true, who?.profile?.displayName.orEmpty(), who?.profile?.avatar, photos[me].orEmpty()), runs[me], Rank.of(runs[me]?.most ?: 0, who?.profile?.look?.rank ?: Rank.HIGHEST)), friends)
    }.distinctUntilChanged()

    /** Where a tapped notification leads. */
    val wanted = MutableStateFlow<Wanted?>(null)

    fun today() = engine.today()
    fun time() = engine.time()

    /** The days of one person, us included. */
    fun run(id: String): Flow<StreakW?> = dao.observeStreaks().map { all -> all.firstOrNull { it.id == id }?.let { StreakW(it.fromDay, it.log, it.best, it.seen) } }.distinctUntilChanged()

    suspend fun spin(red: Boolean): Boolean = engine.spin(red)

    /** A story leaves the screen the moment it is over, not when its row is swept away. */
    private fun <T> shown(make: (List<StoryEntity>, List<ContactEntity>) -> T): Flow<T> =
        combine(dao.observe(), db.contacts().observeAll()) { rows, contacts -> rows to contacts }.transformLatest { (rows, contacts) ->
            while (true) {
                val live = rows.filter { left(it) > 0 }
                emit(make(live, contacts))
                val next = live.minByOrNull(::left) ?: break
                // In short steps, by the clock on the wall: devices sleep.
                while (true) { val left = left(next); if (left <= 0) break; delay(left.coerceAtMost(30_000)) }
            }
        }.distinctUntilChanged()

    /** For how long it is still shown. A photo of the day ends with its day, even if it is from a version that gave it 24 hours. */
    private fun left(s: StoryEntity): Long = minOf(s.until - SystemClock.now(), body(s)?.moment?.let { Streaks.end(it.day) - time() } ?: Long.MAX_VALUE)

    private fun story(s: StoryEntity): Story? = body(s)?.let { story(it.copy(at = s.at, until = s.until), s.mine, s.authorId, s.seen, s.liked == true) }

    private fun story(b: Body.Story, mine: Boolean, author: String, seen: Boolean, liked: Boolean): Story {
        val heard = if (b.film != null) b.soundName.ifEmpty { null } else b.sound?.let { b.soundName.ifEmpty { "Sound" } }
        return Story(b.id, mine, b.at, b.until, seen, b.title, b.about, b.small, heard, (b.film?.film ?: b.sound)?.durationMs ?: 0, b.notes, liked, b.moment?.day, author, b.song, b.place, b.film)
    }

    private fun body(s: StoryEntity?): Body.Story? = s?.takeIf { !it.gone }?.let { body(it.body) }
    private fun body(json: String): Body.Story? = runCatching { WireJson.decodeFromString(Body.serializer(), json) }.getOrNull() as? Body.Story
    private suspend fun kept(id: String): Body.Story? = dao.kept(id)?.let { body(it.body) }

    /** Who has looked at our story, the last one first. */
    fun viewers(id: String): Flow<List<StoryFriend>> = combine(dao.observeViews(), db.contacts().observeAll()) { views, contacts ->
        val known = contacts.associateBy { it.id }
        views.filter { it.storyId == id }.sortedByDescending { it.at }.mapNotNull { v -> known[v.viewerId]?.let { StoryFriend(it.id, it.shownName, it.avatar, at = v.at, liked = v.liked == true) } }
    }

    /** What stands under a story, the oldest first. */
    fun notes(id: String): Flow<List<StoryNote>> = combine(dao.observeNotes(), db.contacts().observeAll(), identity.identity) { all, contacts, who ->
        val known = contacts.associateBy { it.id }
        val own = who?.let { NoteW.tag(id, it.id) }
        all.filter { it.storyId == id }.map { n ->
            val mine = n.byId != null && n.byId == who?.id
            val c = known[n.byId]
            StoryNote(n.id, if (mine) who?.profile?.displayName ?: "You" else c?.shownName ?: n.name.ifBlank { "Somebody" }, if (mine) who?.profile?.avatar else c?.avatar, mine, n.text, n.at, mine || n.authorId == who?.id, tags(n).map { t -> StoryNote.Named(t.from, t.to, t.who == own) })
        }
    }.distinctUntilChanged()

    private fun tags(n: StoryNoteEntity): List<TagW> = n.tags?.let { runCatching { WireJson.decodeFromString(ListSerializer(TagW.serializer()), it) }.getOrNull() }?.let { TagW.clean(n.text, it) }.orEmpty()

    /** Who can be named under a story: its author and those who wrote there first, then friends. Of ours only those who see it. */
    suspend fun taggable(id: String): List<Taggable> {
        val s = dao.get(id) ?: return emptyList()
        val me = identity.identity.value?.id
        val known = db.contacts().all().associateBy { it.id }
        val hidden = if (s.mine) s.hidden.lines().toSet() else emptySet()
        // By the name they gave themselves: what we call them is nobody else's business.
        fun of(who: String) = known[who]?.let { Taggable(NoteW.tag(id, who), it.displayName, it.shownName, it.avatar) }
        val here = dao.notes(id).filter { !it.gone && it.byId != me }.sortedByDescending { it.at }.mapNotNull { n -> n.byId?.let(::of) ?: n.byTag?.let { Taggable(it, n.name, n.name, null) } }
        val friends = engine.friends().filter { it !in hidden }.mapNotNull(::of).sortedBy { it.shown.lowercase() }
        return (listOfNotNull(if (s.mine) null else of(s.authorId)) + here + friends).filter { it.name.isNotBlank() }.distinctBy { it.tag }
    }

    suspend fun comment(id: String, text: String, tags: List<TagW> = emptyList()) = engine.comment(id, text, tags)
    suspend fun dropComment(id: String) = engine.dropComment(id)
    suspend fun like(id: String, on: Boolean) = engine.likeStory(id, on)

    /** Everybody a story can be shown to, and who was left out the last time. */
    suspend fun friends(): List<StoryFriend> {
        val ids = engine.friends()
        return db.contacts().all().filter { it.id in ids }.map { StoryFriend(it.id, it.shownName, it.avatar, it.noStories == true) }.sortedBy { it.name.lowercase() }
    }

    /**
     * Shows a finished picture to friends for [lasting] milliseconds. Returns the story's id once its files are where
     * friends can get them.
     */
    suspend fun post(jpeg: ByteArray, width: Int, height: Int, title: String, about: String, lasting: Long, hidden: List<String>, sound: Pcm? = null, soundName: String = "", moment: Boolean = false, song: SongW? = null, film: FilmPost? = null, onProgress: (Float) -> Unit = {}): String = withContext(Dispatchers.IO) {
        val id = Rand.bytes(16).toHex()
        busy += id
        try {
            val picture = home(id, Part.PICTURE).apply { writeBytes(jpeg) }
            // What a film says and what plays to it become one, so that they stay together.
            val file = sound?.takeIf { film == null }?.let { p -> home(id, Part.SOUND).also { AudioFiles.encode(p, it, SOUND_BITS) } }
            val moving = film?.let { ship(id, it, sound, onProgress) }
            val small = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.let(media::small)
            // Never inside the message: together with the small picture it could get too long for a relay.
            val shipped = media.stow(picture.readBytes(), Body.Media(mime = "image/jpeg", size = picture.length(), width = width, height = height))
            val heard = file?.let { media.stow(it.readBytes(), Body.Media(mime = "audio/mp4", size = it.length(), durationMs = sound?.durationMs)) }
            val now = SystemClock.now()
            engine.postStory(Body.Story(id, now, now + if (moment) Streaks.DAY else lasting, title, about, shipped, small, heard, soundName, moment = if (moment) MomentW(0, StreakW()) else null, song = song.takeIf { sound != null }, film = moving, place = PlaceW.here(now)), hidden)
            id
        } catch (e: Throwable) {
            Part.entries.forEach { home(id, it).delete() }
            throw e
        } finally { busy -= id }
    }

    /** Cuts a film to what friends get and brings it to where they can get it. The larger part of the way is making it smaller. */
    private suspend fun ship(id: String, f: FilmPost, song: Pcm?, onProgress: (Float) -> Unit): FilmW {
        val job = coroutineContext.job
        val own = if (f.own > 0f) runCatching { AudioFiles.decode(context, Uri.fromFile(f.file), f.ms, f.from) }.getOrNull() else null
        val sound = Films.mix(own, f.own, song, f.ms)
        val to = home(id, Part.FILM)
        FilmFiles.cut(f.file, to, f.from, f.ms, sound) { job.ensureActive(); onProgress(it) }
        if (to.length() > Body.Story.MAX_FILM) throw FetchMediaException("That video is too big. Try a shorter part of it")
        val over = home(id, Part.OVER).apply { writeBytes(f.over) }
        onProgress(1f)
        return FilmW(
            media.stow(to.readBytes(), Body.Media(mime = "video/mp4", size = to.length(), durationMs = f.ms)), media.stow(over.readBytes(), Body.Media(mime = "image/webp", size = over.length())),
            f.spot.x, f.spot.y, f.spot.wide, f.spot.tall, f.spot.turn, f.spot.tint, sound != null,
        )
    }

    /** A place for a film the camera is about to take. Only one story is made at a time: what is left of others goes. */
    fun newFilm(): File = File(File(context.cacheDir, "photos/films").apply { deleteRecursively(); mkdirs() }, "film_${System.nanoTime()}.mp4")

    /** A copy of the video at [uri] to work with: what was chosen may be gone by the time it is shared. */
    suspend fun openFilm(uri: Uri): FilmFile = withContext(Dispatchers.IO) {
        val here = uri.path?.let(::File)?.takeIf { it.parentFile == File(context.cacheDir, "photos/films") && it.exists() }
        val file = here ?: newFilm().also { to ->
            val room = to.parentFile!!.usableSpace - SPARE
            val job = coroutineContext.job
            try {
                (context.contentResolver.openInputStream(uri) ?: throw FetchMediaException("Couldn't read that video")).use { from ->
                    to.outputStream().use { out ->
                        val b = ByteArray(256 * 1024); var all = 0L
                        while (true) { job.ensureActive(); val n = from.read(b); if (n < 0) break; all += n; if (all > room) throw FetchMediaException("There isn't enough free space for that video"); out.write(b, 0, n) }
                    }
                }
            } catch (e: Throwable) { to.delete(); throw e }
        }
        FilmFiles.facts(file)?.takeIf { it.ms >= Films.SHORTEST } ?: run { file.delete(); throw FetchMediaException(if (FilmFiles.facts(file) == null) "Couldn't read that video" else "That video is too short") }
    }

    /** What a sound file says about itself. Without a title of its own it goes by the name of the file. */
    suspend fun openSong(uri: Uri): SongFile = withContext(Dispatchers.IO) {
        val ms = AudioFiles.length(context, uri)
        if (ms < 100) throw FetchMediaException("There is no sound in that file")
        val name = runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()
        val r = MediaMetadataRetriever()
        try {
            runCatching { r.setDataSource(context, uri) }
            fun fact(key: Int) = runCatching { r.extractMetadata(key) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            SongFile(
                (fact(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: name?.substringBeforeLast('.').orEmpty().trim()).take(Body.Story.MAX_TITLE), ms,
                fact(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().take(Body.Story.MAX_TITLE), runCatching { r.embeddedPicture }.getOrNull(),
            )
        } finally { r.release() }
    }

    /** A part of it, soft at both ends unless it is the whole. */
    suspend fun cut(uri: Uri, fromMs: Long, ms: Long): Pcm = withContext(Dispatchers.IO) {
        val p = AudioFiles.decode(context, uri, ms.coerceAtMost(MAX_SOUND_MS), fromMs)
        val s = p.samples
        val soft = (p.rate / 25).coerceAtMost(s.size / 4)
        for (i in 0 until soft) { val k = i.toFloat() / soft; if (fromMs > 0) s[i] = (s[i] * k).toInt().toShort(); s[s.size - 1 - i] = (s[s.size - 1 - i] * k).toInt().toShort() }
        p
    }

    /** Shows [jpeg] as our photo of today, in place of the one there may be. Those left out of stories don't get it either. */
    suspend fun postMoment(jpeg: ByteArray, width: Int, height: Int, title: String, about: String, sound: Pcm? = null, soundName: String = "", song: SongW? = null): String =
        post(jpeg, width, height, title, about, Streaks.DAY, friends().filter { it.hidden }.map { it.id }, sound, soundName, moment = true, song = song)

    // ── when a run is about to end ──

    /**
     * Says once in the evening that today's photo is missing, and once the next morning that the wheel can still save the
     * run. [onNext] hears when the next one is due.
     */
    suspend fun watchRun(onNext: (Long?) -> Unit = {}) = identity.identity.map { it?.id }.distinctUntilChanged().collectLatest { me ->
        if (me == null || line.phone != null) return@collectLatest
        run(me).collectLatest { s ->
            while (true) {
                remind(s)
                val next = s?.let { Streaks.nextNotice(it, time()) }
                onNext(next)
                if (next == null) return@collectLatest
                // In short steps, by the clock on the wall: devices sleep.
                while (true) { val left = next - time(); if (left <= 0) break; delay(left.coerceAtMost(30_000)) }
            }
        }
    }

    /** An alarm has woken the phone for it. */
    suspend fun remind() { identity.identity.value?.id?.let { id -> if (line.phone == null) remind(run(id).first()) } }

    private val reminding = Mutex()
    private suspend fun remind(s: StreakW?) = reminding.withLock {
        val d = today()
        val what = Streaks.notice(s ?: return@withLock, d.number, d.hour) ?: return@withLock
        val key = "${d.number}:$what"
        if (db.link().state(NOTICE) == key) return@withLock
        db.link().setState(NOTICE, key)
        if (!settings.current().notificationsEnabled) return@withLock
        val days = if (s.count == 1) "1 day" else "${s.count} days"
        if (what == Streaks.Phase.OPEN) notifier.story(MessagingEngine.MOMENTS, "No photo today yet", "Your streak of $days ends at midnight")
        else notifier.story(MessagingEngine.MOMENTS, "You missed yesterday", "Red or black: until noon the wheel can save your streak of $days")
    }

    suspend fun drop(id: String) = engine.dropStory(id)
    suspend fun dropKept(id: String) = engine.dropKept(id)
    suspend fun seen(id: String) = engine.seenStory(id)

    /** Somebody reads the comments under a story, or with true who gave it a heart. Null: no longer. */
    fun reading(what: Pair<String, Boolean>?) { engine.reading = what }
    suspend fun readAbout(id: String, hearts: Boolean = false) = engine.readAbout(id, hearts)

    /** The picture of a story, fetched if it isn't here yet. Null if it can't be had right now. */
    suspend fun picture(id: String): File? = file(id, Part.PICTURE)
    suspend fun sound(id: String): File? = file(id, Part.SOUND)
    suspend fun film(id: String): File? = file(id, Part.FILM)
    /** What lies on top of [film]. */
    suspend fun over(id: String): File? = file(id, Part.OVER)

    /** Gets what is missing, for instance because there was no connection when a story came. */
    suspend fun catchUp() = (dao.ids() + dao.keptIds(today().number - 7)).distinct().forEach { load(it) }

    private suspend fun load(id: String) = Part.entries.forEach { file(id, it) }

    private val busy: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val doors = ConcurrentHashMap<String, Mutex>()

    private suspend fun file(id: String, part: Part): File? = withContext(Dispatchers.IO) {
        val here = home(id, part)
        if (here.exists()) return@withContext here
        doors.getOrPut(here.name) { Mutex() }.withLock {
            if (here.exists()) return@withLock here
            val b = body(dao.get(id)?.takeIf { it.until > SystemClock.now() }) ?: kept(id) ?: return@withLock null
            val m = part.of(b) ?: return@withLock null
            var lost = false
            val plain = m.inline ?: try {
                media.download(m.url ?: return@withLock null, m.key ?: return@withLock null, m.sha256, part.most).also { lost = it == null }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: line.phone?.load(part.kind, id)
            if (plain == null) { if (lost) engine.askStory(id); return@withLock null }
            val new = File(dir, here.name + ".part").apply { writeBytes(plain) }
            // It may have been taken down in the meantime.
            if (body(dao.get(id)) == null && kept(id) == null || !new.renameTo(here)) { new.delete(); return@withLock null }
            here
        }
    }

    private suspend fun reship(b: Body.Story): Body.Story? = withContext(Dispatchers.IO) {
        suspend fun again(part: Part): Body.Media? = part.of(b)?.let { m -> home(b.id, part).takeIf { it.exists() }?.let { media.stow(it.readBytes(), m) } ?: m }
        if (!home(b.id, Part.PICTURE).exists()) return@withContext null
        b.copy(picture = again(Part.PICTURE)!!, sound = again(Part.SOUND), film = b.film?.let { f -> f.copy(film = again(Part.FILM)!!, over = again(Part.OVER)!!) })
    }

    private suspend fun clean() = withContext(Dispatchers.IO) {
        // Listed before the rows are read: a file that comes later belongs to a row that comes later.
        val files = dir.listFiles().orEmpty()
        val live = dao.ids().toSet() + dao.keptIds() + busy
        files.forEach { f -> if (f.name.substringBefore('.') !in live) f.delete() }
        doors.keys.removeAll { it.substringBefore('.') !in live }
    }

    companion object {
        /** Where the files of stories and of the archive lie, each under its id. */
        internal fun folder(context: Context): File = File(context.filesDir, "stories").apply { mkdirs() }
        /** What a linked computer asks its phone for. */
        const val PICTURE = "story"
        const val SOUND = "storysound"
        const val FILM = "storyfilm"
        const val OVER = "storyover"
        /** Free space left alone, so the phone doesn't choke. */
        private const val SPARE = 200L * 1024 * 1024
        private const val NOTICE = "notice"
        private const val SOUND_BITS = 96_000
        /** The longest sound a story can have. */
        const val MAX_SOUND_MS = 30_000L
    }
}
