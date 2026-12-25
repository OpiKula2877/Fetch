package com.fetch.core.data

import android.content.Context
import android.graphics.BitmapFactory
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
import com.fetch.core.protocol.Body
import com.fetch.core.protocol.MomentW
import com.fetch.core.protocol.StreakW
import com.fetch.core.protocol.Streaks
import com.fetch.core.protocol.WireJson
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
) {
    override fun equals(other: Any?) = other is Story && other.id == id && other.seen == seen && other.until == until && other.liked == liked && other.open == open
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

/** A comment under a story. */
data class StoryNote(val id: String, val name: String, val avatar: ByteArray?, val mine: Boolean, val text: String, val at: Long, /** We may take it down. */ val droppable: Boolean) {
    override fun equals(other: Any?) = other is StoryNote && other.id == id && other.name == name
    override fun hashCode() = id.hashCode()
}

/** Somebody's photos of the last 24 hours and their days in a row. [run] is null as long as there are none. */
data class MomentFriend(val ring: StoryRing, val run: StreakW?)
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
    private val dir: File get() = File(context.filesDir, "stories").apply { mkdirs() }
    private fun home(id: String, sound: Boolean) = File(dir, id + if (sound) ".m4a" else ".jpg")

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

    /** Photos of the day: ours and those of friends, who has one first. Friends who never took part aren't there. */
    val moments: Flow<Moments> = combine(shown { rows, contacts -> rows.mapNotNull(::story).filter { it.day != null }.groupBy { it.authorId } to contacts }, dao.observeStreaks(), identity.identity) { (photos, contacts), streaks, who ->
        val runs = streaks.associate { it.id to StreakW(it.fromDay, it.log, it.best, it.seen) }
        val me = who?.id.orEmpty()
        val now = engine.today()
        val friends = contacts.filter { it.state == ContactState.ACCEPTED.name }
            .map { MomentFriend(StoryRing(it.id, false, it.shownName, it.avatar, photos[it.id].orEmpty()), runs[it.id]) }
            .sortedWith(compareByDescending<MomentFriend> { it.ring.stories.isNotEmpty() }.thenByDescending { it.ring.fresh }.thenByDescending { it.ring.stories.lastOrNull()?.at ?: 0 }.thenByDescending { Streaks.current(it.run, now.number, now.hour) }.thenBy { it.ring.name.lowercase() })
        Moments(MomentFriend(StoryRing(me, true, who?.profile?.displayName.orEmpty(), who?.profile?.avatar, photos[me].orEmpty()), runs[me]), friends)
    }.distinctUntilChanged()

    /** Where a tapped notification leads: one of our stories, or MessagingEngine.MOMENTS. */
    val wanted = MutableStateFlow<String?>(null)

    fun today() = engine.today()
    fun time() = engine.time()

    /** The days of one person, us included. */
    fun run(id: String): Flow<StreakW?> = dao.observeStreaks().map { all -> all.firstOrNull { it.id == id }?.let { StreakW(it.fromDay, it.log, it.best, it.seen) } }.distinctUntilChanged()

    suspend fun spin(red: Boolean): Boolean = engine.spin(red)

    /** A story leaves the screen the moment it is over, not when its row is swept away. */
    private fun <T> shown(make: (List<StoryEntity>, List<ContactEntity>) -> T): Flow<T> =
        combine(dao.observe(), db.contacts().observeAll()) { rows, contacts -> rows to contacts }.transformLatest { (rows, contacts) ->
            while (true) {
                val now = SystemClock.now()
                val live = rows.filter { it.until > now }
                emit(make(live, contacts))
                val next = live.minOfOrNull { it.until } ?: break
                while (true) { val left = next - SystemClock.now(); if (left <= 0) break; delay(left.coerceAtMost(600_000)) }
            }
        }.distinctUntilChanged()

    private fun story(s: StoryEntity): Story? = body(s)?.let { b ->
        Story(s.id, s.mine, s.at, s.until, s.seen, b.title, b.about, b.small, b.sound?.let { b.soundName.ifEmpty { "Sound" } }, b.sound?.durationMs ?: 0, b.notes, s.liked == true, b.moment?.day, s.authorId)
    }

    private fun body(s: StoryEntity?): Body.Story? = s?.takeIf { !it.gone }?.let { runCatching { WireJson.decodeFromString(Body.serializer(), it.body) }.getOrNull() } as? Body.Story

    /** Who has looked at our story, the last one first. */
    fun viewers(id: String): Flow<List<StoryFriend>> = combine(dao.observeViews(), db.contacts().observeAll()) { views, contacts ->
        val known = contacts.associateBy { it.id }
        views.filter { it.storyId == id }.sortedByDescending { it.at }.mapNotNull { v -> known[v.viewerId]?.let { StoryFriend(it.id, it.shownName, it.avatar, at = v.at, liked = v.liked == true) } }
    }

    /** What stands under a story, the oldest first. */
    fun notes(id: String): Flow<List<StoryNote>> = combine(dao.observeNotes(), db.contacts().observeAll(), identity.identity) { all, contacts, who ->
        val known = contacts.associateBy { it.id }
        all.filter { it.storyId == id }.map { n ->
            val mine = n.byId != null && n.byId == who?.id
            val c = known[n.byId]
            StoryNote(n.id, if (mine) who?.profile?.displayName ?: "You" else c?.shownName ?: n.name.ifBlank { "Somebody" }, if (mine) who?.profile?.avatar else c?.avatar, mine, n.text, n.at, mine || n.authorId == who?.id)
        }
    }.distinctUntilChanged()

    suspend fun comment(id: String, text: String) = engine.comment(id, text)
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
    suspend fun post(jpeg: ByteArray, width: Int, height: Int, title: String, about: String, lasting: Long, hidden: List<String>, sound: Pcm? = null, soundName: String = "", moment: Boolean = false): String = withContext(Dispatchers.IO) {
        val id = Rand.bytes(16).toHex()
        busy += id
        try {
            val picture = home(id, false).apply { writeBytes(jpeg) }
            val song = sound?.let { p -> home(id, true).also { AudioFiles.encode(p, it, SOUND_BITS) } }
            val small = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.let(media::small)
            // Never inside the message: together with the small picture it could get too long for a relay.
            val shipped = media.stow(picture.readBytes(), Body.Media(mime = "image/jpeg", size = picture.length(), width = width, height = height))
            val heard = song?.let { media.stow(it.readBytes(), Body.Media(mime = "audio/mp4", size = it.length(), durationMs = sound.durationMs)) }
            val now = SystemClock.now()
            engine.postStory(Body.Story(id, now, now + if (moment) Streaks.DAY else lasting, title, about, shipped, small, heard, soundName, moment = if (moment) MomentW(0, StreakW()) else null), hidden)
            id
        } catch (e: Throwable) {
            home(id, false).delete(); home(id, true).delete()
            throw e
        } finally { busy -= id }
    }

    /** The name of a sound file and how long it takes. */
    suspend fun openSong(uri: Uri): Pair<String, Long> = withContext(Dispatchers.IO) {
        val ms = AudioFiles.length(context, uri)
        if (ms < 100) throw FetchMediaException("There is no sound in that file")
        val name = runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()
        name?.substringBeforeLast('.').orEmpty().trim().take(Body.Story.MAX_TITLE) to ms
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
    suspend fun postMoment(jpeg: ByteArray, width: Int, height: Int, title: String, about: String, sound: Pcm? = null, soundName: String = ""): String =
        post(jpeg, width, height, title, about, Streaks.DAY, friends().filter { it.hidden }.map { it.id }, sound, soundName, moment = true)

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
                val next = s?.let { Streaks.nextNotice(it, time(), zone()) }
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

    private fun zone() = java.time.ZoneId.systemDefault()

    suspend fun drop(id: String) = engine.dropStory(id)
    suspend fun seen(id: String) = engine.seenStory(id)

    /** The picture of a story, fetched if it isn't here yet. Null if it can't be had right now. */
    suspend fun picture(id: String): File? = file(id, false)
    suspend fun sound(id: String): File? = file(id, true)

    /** Gets what is missing, for instance because there was no connection when a story came. */
    suspend fun catchUp() = dao.ids().forEach { load(it) }

    private suspend fun load(id: String) { file(id, false); file(id, true) }

    private val busy: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val doors = ConcurrentHashMap<String, Mutex>()

    private suspend fun file(id: String, sound: Boolean): File? = withContext(Dispatchers.IO) {
        val here = home(id, sound)
        if (here.exists()) return@withContext here
        doors.getOrPut(here.name) { Mutex() }.withLock {
            if (here.exists()) return@withLock here
            val b = body(dao.get(id)?.takeIf { it.until > SystemClock.now() }) ?: return@withLock null
            val m = (if (sound) b.sound else b.picture) ?: return@withLock null
            val most = if (sound) Body.Story.MAX_SOUND else Body.Story.MAX_PICTURE
            var lost = false
            val plain = m.inline ?: try {
                media.download(m.url ?: return@withLock null, m.key ?: return@withLock null, m.sha256, most).also { lost = it == null }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: line.phone?.load(if (sound) SOUND else PICTURE, id)
            if (plain == null) { if (lost) engine.askStory(id); return@withLock null }
            val part = File(dir, here.name + ".part").apply { writeBytes(plain) }
            // It may have been taken down in the meantime.
            if (body(dao.get(id)) == null || !part.renameTo(here)) { part.delete(); return@withLock null }
            here
        }
    }

    private suspend fun reship(b: Body.Story): Body.Story? = withContext(Dispatchers.IO) {
        val picture = home(b.id, false).takeIf { it.exists() } ?: return@withContext null
        val song = home(b.id, true).takeIf { it.exists() }
        b.copy(picture = media.stow(picture.readBytes(), b.picture), sound = b.sound?.let { s -> song?.let { media.stow(it.readBytes(), s) } ?: s })
    }

    private suspend fun clean() = withContext(Dispatchers.IO) {
        // Listed before the rows are read: a file that comes later belongs to a row that comes later.
        val files = dir.listFiles().orEmpty()
        val live = dao.ids().toSet() + busy
        files.forEach { f -> if (f.name.substringBefore('.') !in live) f.delete() }
        doors.keys.removeAll { it.substringBefore('.') !in live }
    }

    companion object {
        /** What a linked computer asks its phone for. */
        const val PICTURE = "story"
        const val SOUND = "storysound"
        private const val NOTICE = "notice"
        private const val SOUND_BITS = 96_000
        /** The longest sound a story can have. */
        const val MAX_SOUND_MS = 30_000L
    }
}
