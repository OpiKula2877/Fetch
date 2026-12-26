package com.fetch.feature.stories

import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.fetch.core.data.AudioFiles
import com.fetch.core.data.FilmFile
import com.fetch.core.data.Pcm

/** A story is always this large, in pixels. Everything on it is placed and measured in them. */
const val WIDE = 1080f
const val TALL = 1920f

/** Where the middle of something is, how much larger than usual, and turned by how many degrees. */
data class Place(val x: Float = WIDE / 2, val y: Float = TALL / 2, val size: Float = 1f, val turn: Float = 0f) {
    fun moved(dx: Float, dy: Float, zoom: Float = 1f, turned: Float = 0f) = copy(
        // Never so far out that it couldn't be fetched back.
        x = (x + dx).coerceIn(0f, WIDE), y = (y + dy).coerceIn(0f, TALL), size = (size * zoom).coerceIn(LEAST, MOST), turn = level(turn + turned),
    )

    /** Pulled to the middle and to straight when it is almost there. */
    fun snapped() = copy(
        x = if (kotlin.math.abs(x - WIDE / 2) < PULL) WIDE / 2 else x, y = if (kotlin.math.abs(y - TALL / 2) < PULL) TALL / 2 else y,
        turn = STRAIGHT.firstOrNull { kotlin.math.abs(turn - it) < 3f }?.let(::level) ?: turn,
    )

    companion object {
        const val LEAST = 0.2f
        const val MOST = 6f
        private const val PULL = 16f
        private val STRAIGHT = floatArrayOf(-180f, -90f, 0f, 90f, 180f)
        /** Between -180 and 180. */
        fun level(t: Float): Float = (t % 360f).let { if (it > 180f) it - 360f else if (it <= -180f) it + 360f else it }
    }
}

enum class Hand(val label: String) { PLAIN("Plain"), HEAVY("Heavy"), AIR("Air"), POSTER("Poster"), MONO("Mono"), BOOK("Book"), QUOTE("Quote"), SCRIPT("Script") }
enum class Edge(val label: String) { LEFT("Left"), MIDDLE("Middle"), RIGHT("Right") }
/** What lies behind words: nothing, their own colour, or dark glass. */
enum class Back(val label: String) { NONE("None"), FULL("Solid"), GLASS("See-through") }
enum class Shine(val label: String) { PLAIN("Plain"), GLOW("Glow"), OUTLINE("Outline") }

internal inline fun <reified T : Enum<T>> T.next(): T = enumValues<T>().let { it[(ordinal + 1) % it.size] }

/** Something that lies on the photo. */
sealed interface Thing {
    val id: Int
    val place: Place
    fun at(p: Place): Thing
    /** What a tap makes of it, or null if it only has one face. */
    fun next(): Thing? = null
}

data class Words(
    override val id: Int, override val place: Place, val text: String, val hand: Hand = Hand.PLAIN, val edge: Edge = Edge.MIDDLE,
    val colour: Long = 0xFFFFFFFF, val back: Back = Back.NONE, val shine: Shine = Shine.PLAIN,
    /** How large the letters are. Unlike the size of its place this makes lines break elsewhere. */
    val big: Float = BIG,
) : Thing {
    override fun at(p: Place) = copy(place = p)
    companion object { const val BIG = 84f; const val SMALLEST = 34f; const val LARGEST = 230f; const val LONGEST = 300 }
}

data class Emoji(override val id: Int, override val place: Place, val text: String) : Thing { override fun at(p: Place) = copy(place = p) }

/** How a photo on the story is cut. */
enum class Cut { ROUND, PRINT, CIRCLE, HEART, WHOLE }

/** A sticker, or another photo. Only photos have a [cut]. */
data class Stuck(override val id: Int, override val place: Place, val name: String, val image: ImageBitmap, val cut: Cut? = null) : Thing {
    override fun at(p: Place) = copy(place = p)
    override fun next() = cut?.let { copy(cut = it.next()) }
}

/** A small fact with a few faces. */
data class Tag(override val id: Int, override val place: Place, val kind: Kind, val text: String, val face: Int = 0) : Thing {
    enum class Kind(val faces: Int) { TIME(4), DATE(3), PERSON(4), TOPIC(4), SPOT(4) }
    override fun at(p: Place) = copy(place = p)
    override fun next() = copy(face = (face + 1) % kind.faces)
}

/** How the sound of a story shows on it. [HIDDEN]: not at all, it is only heard. */
enum class Face(val label: String) { HIDDEN("Only sound"), COVER("Cover"), VINYL("Vinyl"), LINE("Name"), WAVE("Wave") }

/**
 * The sound of a story, already cut. [from] and [whole] are there when it was cut out of a file, to cut it again.
 * [face] is how it shows on the photo.
 */
data class Song(
    val name: String, val pcm: Pcm, val file: Uri? = null, val from: Long = 0, val whole: Long = 0, val artist: String = "", val cover: ImageBitmap? = null,
    val face: Face = Face.COVER, val light: Boolean = false, val wave: List<Int> = AudioFiles.waveform(pcm, BARS),
) { companion object { const val BARS = 40 } }

/** The song as it lies on the photo. It always shows the song of its draft. */
data class Disc(override val id: Int, override val place: Place, val song: Song) : Thing { override fun at(p: Place) = copy(place = p) }

enum class Nib(val label: String) { PEN("Pen"), ARROW("Arrow"), MARKER("Marker"), NEON("Neon"), ERASER("Eraser"), FILL("Fill") }

/** One line of a drawing, as x and y after each other. */
class Line(val nib: Nib, val colour: Long, val wide: Float, val points: FloatArray) {
    val path by lazy { pathOf(points) }
    val head by lazy { headOf(points, wide) }
    fun on(x: Float, y: Float) = Line(nib, colour, wide, points + floatArrayOf(x, y))
}

/** What is behind a photo that doesn't fill everything. */
data class Ground(val kind: Kind = Kind.PHOTO, val from: Long = 0xFF000000, val to: Long = from) { enum class Kind { PHOTO, BLUR, COLOUR } }
enum class Frame(val label: String) { NONE("None"), ROUND("Rounded"), PRINT("Print") }

data class Draft(
    val photo: Place = Place(), val filter: Filter = Filter.NONE, val strength: Float = 1f, val things: List<Thing> = emptyList(), val song: Song? = null,
    /** The drawing. It lies on the photo and under everything else. */
    val ink: List<Line> = emptyList(), val ground: Ground = Ground(), val frame: Frame = Frame.NONE,
    /** Of a film: from where on, for how long, and how loud it is itself. */
    val from: Long = 0, val ms: Long = 0, val own: Float = 1f,
) {
    val tint: Tint get() = if (filter == Filter.NONE) Tint.NONE else filter.tint.part(strength)
    fun placeOf(id: Int?): Place = things.firstOrNull { it.id == id }?.place ?: photo
    /** [id] null means the photo. */
    fun put(id: Int?, p: Place): Draft = if (id == null) copy(photo = p) else copy(things = things.map { if (it.id == id) it.at(p) else it })
    fun raised(id: Int): Draft = if (things.lastOrNull()?.id == id) this else copy(things = things.filter { it.id != id } + things.filter { it.id == id })

    /** With this sound in place of the one there was, and on the photo what belongs to it. */
    fun with(s: Song?, id: Int): Draft {
        val shown = s?.takeIf { it.face != Face.HIDDEN }
        val was = things.any { it is Disc }
        return copy(song = s, things = when {
            shown == null -> things.filter { it !is Disc }
            was -> things.map { if (it is Disc) it.copy(song = shown) else it }
            else -> things + Disc(id, Place(y = TALL * 0.36f), shown) // Above the panel it was chosen in.
        })
    }
}

enum class Tool(val label: String) { TEXT("Text"), STICKERS("Stickers"), SOUND("Sound"), DRAW("Draw"), FILTERS("Filters"), FRAME("Backdrop"), /** Only for films. */ CUT("Trim") }

/** Everything about a story that isn't shared yet. It outlives a turned phone and a locked app. */
@Stable
class Making(
    /** The photo of the day, which always stays until midnight. */
    val moment: Boolean = false,
) {
    /** What the story is made of, unless it is a photo. */
    var film by mutableStateOf<FilmFile?>(null)
    /** "photo" or "video", for whoever reads about it. */
    val what: String get() = if (film == null) "photo" else "video"
    /** How much of the film is ready to be sent, while that is being done. */
    var done by mutableStateOf<Float?>(null)
    var art by mutableStateOf<Art?>(null)
    var bench by mutableStateOf<Workbench?>(null)
    var finishing by mutableStateOf(false)
    var title by mutableStateOf("")
    var about by mutableStateOf("")
    /** How long it stays; null when [days] and [hours] say so. */
    var stay by mutableStateOf<Long?>(DAY)
    var days by mutableIntStateOf(2)
    var hours by mutableIntStateOf(0)
    /** Who is left out; null until the last time is known. */
    var hidden by mutableStateOf<Set<String>?>(null)
    /** A sound file is being read. */
    var reading by mutableStateOf(false)
    /** On its way to friends. */
    var busy by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null)
    /** To be heard as soon as its panel is there. */
    var fresh by mutableStateOf<Song?>(null)
    val lasting: Long get() = stay ?: (days * DAY + hours * HOUR)
}

internal const val HOUR = 3_600_000L
internal const val DAY = 24 * HOUR

/** A story while it is being made, with every step on the way here. */
@Stable
class Workbench(start: Draft) {
    var draft by mutableStateOf(start)
        private set
    private val past = mutableStateListOf<Draft>()
    private val future = mutableStateListOf<Draft>()
    private var last: String? = null
    private var next = 1

    /** What the lower part of the screen is about. */
    var tool by mutableStateOf<Tool?>(null)
    /** Words that are being written. They belong to the draft only once they are done, and not at all if nothing was written. */
    var writing by mutableStateOf<Words?>(null)
        private set
    /** The line a finger is drawing right now. */
    var wet by mutableStateOf<Line?>(null)
    /** Waits for a colour out of the picture. */
    var picking by mutableStateOf<((Long) -> Unit)?>(null)
    /** What the next line is drawn with. */
    var nib by mutableStateOf(Nib.PEN)
    var ink by mutableStateOf(0xFFFFFFFFL)
    var wide by mutableStateOf(18f)
    /** How the last words looked: the next ones begin that way. */
    private var style = Words(0, Place(), "")

    val steps: Int get() = past.size
    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** The story as it looks right now, without the words being written: they stand in front of it. */
    val shown: Draft get() {
        val w = writing; val l = wet
        return if (w == null && l == null) draft else draft.copy(things = if (w == null) draft.things else draft.things.filter { it.id != w.id }, ink = if (l == null) draft.ink else draft.ink + l)
    }

    /** Changes that share a [step] are one to undo: a slider being pulled, a hand moving something. */
    fun change(step: String? = null, make: (Draft) -> Draft) {
        val new = make(draft)
        if (new == draft) return
        if (step == null || step != last) { past += draft; if (past.size > 80) past.removeAt(0) }
        last = step
        future.clear()
        draft = new
    }

    fun undo() { val d = past.removeAt(past.lastIndex.takeIf { it >= 0 } ?: return); future += draft; draft = d; last = null }
    fun redo() { val d = future.removeAt(future.lastIndex.takeIf { it >= 0 } ?: return); past += draft; draft = d; last = null }

    /** Puts something on top of everything else. */
    fun add(make: (Int) -> Thing) { val t = make(next++); change { it.copy(things = it.things + t) } }
    fun remove(id: Int, step: String? = null) = change(step) { d -> if (d.things.any { it.id == id && it is Disc }) d.with(d.song?.copy(face = Face.HIDDEN), 0) else d.copy(things = d.things.filter { it.id != id }) }
    fun raise(id: Int, step: String? = null) = change(step) { it.raised(id) }
    fun place(id: Int?, step: String, make: (Place) -> Place) = change("$step:$id") { it.put(id, make(it.placeOf(id))) }

    /** A tap on something shows it another way. */
    fun turn(id: Int) = change { d ->
        val t = d.things.firstOrNull { it.id == id } ?: return@change d
        // A tap never makes the song disappear.
        if (t is Disc) d.with(d.song?.let { s -> s.copy(face = s.face.next().let { if (it == Face.HIDDEN) it.next() else it }) }, 0)
        else t.next()?.let { n -> d.copy(things = d.things.map { if (it.id == id) n else it }) } ?: d
    }

    fun song(s: Song?, step: String? = null) = change(step) { it.with(s, next++) }

    // ── words ──

    /** Begins new words, or goes on with [old] ones. */
    fun write(old: Words? = null) { tool = null; writing = old ?: style.copy(id = next++, place = Place(y = TALL * 0.44f), text = "") }
    fun writing(make: (Words) -> Words) { writing = writing?.let(make) }

    /** Words are done. Where nothing was written, nothing stays, and what was there before is gone if it was emptied. */
    fun written() {
        val w = writing ?: return
        writing = null
        style = w
        val done = w.copy(text = w.text.trim())
        val was = draft.things.any { it.id == w.id }
        when {
            done.text.isNotEmpty() && was -> change { d -> d.copy(things = d.things.map { if (it.id == w.id) done else it }) }
            done.text.isNotEmpty() -> change { it.copy(things = it.things + done) }
            was -> remove(w.id)
        }
    }

    // ── drawing ──

    fun begin(x: Float, y: Float) { wet = Line(nib.takeIf { it != Nib.FILL } ?: Nib.PEN, ink, wide, floatArrayOf(x, y)) }
    fun draw(x: Float, y: Float) { wet = wet?.let { l -> val n = l.points.size; if (kotlin.math.abs(l.points[n - 2] - x) + kotlin.math.abs(l.points[n - 1] - y) < 3f) l else l.on(x, y) } }
    fun lift() { val l = wet ?: return; wet = null; change { it.copy(ink = it.ink + l) } }
    /** The whole picture in one colour, to rub a window into it. Whatever was drawn before is under it for good. */
    fun flood() { wet = null; change { it.copy(ink = listOf(Line(Nib.FILL, ink, 0f, floatArrayOf()))) } }

    private var hands = 0
    /** A name of its own for what one hand does until it lets go. */
    fun gesture() = "hand${hands++}"
}
