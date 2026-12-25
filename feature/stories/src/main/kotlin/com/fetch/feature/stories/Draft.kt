package com.fetch.feature.stories

import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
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

enum class Hand(val label: String) { PLAIN("Plain"), POSTER("Poster"), MONO("Mono"), BOOK("Book"), QUOTE("Quote"), SCRIPT("Script") }
enum class Edge(val label: String) { LEFT("Left"), MIDDLE("Middle"), RIGHT("Right") }

/** Something that lies on the photo. */
sealed interface Thing {
    val id: Int
    val place: Place
    fun at(p: Place): Thing
}

data class Words(
    override val id: Int, override val place: Place, val text: String, val hand: Hand = Hand.PLAIN, val edge: Edge = Edge.MIDDLE,
    val colour: Long = 0xFFFFFFFF, val ground: Long = 0xFF000000, /** How solid what lies behind the words is. 0 for nothing. */ val solid: Float = 0f,
) : Thing { override fun at(p: Place) = copy(place = p) }

data class Emoji(override val id: Int, override val place: Place, val text: String) : Thing { override fun at(p: Place) = copy(place = p) }
class Stuck(override val id: Int, override val place: Place, val name: String, val image: ImageBitmap) : Thing { override fun at(p: Place) = Stuck(id, p, name, image) }

/** The sound of a story, already cut. [from] and [whole] are there when it was cut out of a file, to cut it again. */
class Song(val name: String, val pcm: Pcm, val file: Uri? = null, val from: Long = 0, val whole: Long = 0)

data class Draft(
    val photo: Place = Place(), val filter: Filter = Filter.NONE, val strength: Float = 1f, val things: List<Thing> = emptyList(), val song: Song? = null,
) {
    val tint: Tint get() = if (filter == Filter.NONE) Tint.NONE else filter.tint.part(strength)
    fun placeOf(id: Int?): Place = things.firstOrNull { it.id == id }?.place ?: photo
    /** [id] null means the photo. */
    fun put(id: Int?, p: Place): Draft = if (id == null) copy(photo = p) else copy(things = things.map { if (it.id == id) it.at(p) else it })
}

/** Everything about a story that isn't shared yet. It outlives a turned phone and a locked app. */
@Stable
class Making(
    /** The photo of the day, which always stays for 24 hours. */
    val moment: Boolean = false,
) {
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
    var chosen by mutableStateOf<Int?>(null)
    private val past = mutableStateListOf<Draft>()
    private var last: String? = null
    private var next = 1

    val canUndo: Boolean get() = past.isNotEmpty()
    val chosenThing: Thing? get() = draft.things.firstOrNull { it.id == chosen }

    /** Changes that share a [step] are one to undo: a word being typed, a slider being pulled. */
    fun change(step: String? = null, make: (Draft) -> Draft) {
        val new = make(draft)
        if (new == draft) return
        if (step == null || step != last) { past += draft; if (past.size > 80) past.removeAt(0) }
        last = step
        draft = new
    }

    fun undo() {
        draft = past.removeAt(past.lastIndex.takeIf { it >= 0 } ?: return)
        last = null
        if (chosenThing == null) chosen = null
    }

    /** Puts something on top of everything else and chooses it. */
    fun add(make: (Int) -> Thing) { val t = make(next++); change { it.copy(things = it.things + t) }; chosen = t.id }
    fun remove(id: Int) { change { d -> d.copy(things = d.things.filter { it.id != id }) }; if (chosen == id) chosen = null }
    fun raise(id: Int) = change { d -> d.copy(things = d.things.filter { it.id != id } + d.things.filter { it.id == id }) }
    fun words(id: Int, step: String?, make: (Words) -> Words) = change(step?.let { "$it:$id" }) { d -> d.copy(things = d.things.map { if (it.id == id && it is Words) make(it) else it }) }
    fun place(id: Int?, step: String, make: (Place) -> Place) = change("$step:$id") { it.put(id, make(it.placeOf(id))) }

    private var hands = 0
    /** A name of its own for what one hand does until it lets go. */
    fun gesture() = "hand${hands++}"
}
