package com.fetch.windows

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import com.fetch.windows.media.Av
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import java.io.File
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.nio.file.Files as Disk

/** One file or folder, as the window for picking them shows it. [away]: only its name is here, the rest is in a cloud. */
internal class Entry(val file: File, val folder: Boolean, val size: Long, val at: Long, val away: Boolean) {
    val name: String get() = file.name
    val ending: String get() = file.extension.lowercase()
}

internal enum class Order(val label: String, val by: Comparator<Entry>) {
    NEWEST("Newest", compareByDescending { it.at }),
    NAME("Name", compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
    SIZE("Largest", compareByDescending { it.size }),
}

/** Reads folders for the window that picks files. */
internal object Browse {
    private const val HIDDEN = 0x2 or 0x4
    /** Windows' marks for files that would first have to be downloaded: offline, and recalled when opened or read. */
    private const val AWAY = 0x1000 or 0x40000 or 0x400000
    private const val RECENT = 90
    private const val MOST_FOUND = 200
    private const val MOST_SEEN = 40_000

    private fun entry(p: Path): Entry? = runCatching {
        val a = Disk.readAttributes(p, "dos:attributes,size,lastModifiedTime,isDirectory")
        val marks = a["attributes"] as Int
        if (marks and HIDDEN != 0) null
        else Entry(p.toFile(), a["isDirectory"] as Boolean, a["size"] as Long, (a["lastModifiedTime"] as FileTime).toMillis(), marks and AWAY != 0)
    }.getOrNull()

    fun one(f: File): Entry? = entry(f.toPath())

    /** What is in [dir], without what Windows hides; null if it can't be read. */
    suspend fun inside(dir: File): List<Entry>? = withContext(Dispatchers.IO) { read(dir) }

    private fun read(dir: File): List<Entry>? = runCatching { Disk.newDirectoryStream(dir.toPath()).use { all -> all.mapNotNull(::entry) } }.getOrNull()

    fun fits(e: Entry, kinds: List<String>?) = e.folder || kinds == null || e.ending in kinds

    /** The newest files from where people keep them, and from the folders right in there. */
    suspend fun recent(homes: List<File>, kinds: List<String>?): List<Entry> = withContext(Dispatchers.IO) {
        val all = HashMap<File, Entry>()
        homes.forEach { home ->
            val here = read(home).orEmpty()
            val below = here.filter { it.folder }.sortedByDescending { it.at }.take(40).flatMap { currentCoroutineContext().ensureActive(); read(it.file).orEmpty() }
            (here + below).forEach { if (!it.folder && fits(it, kinds)) all[it.file] = it }
        }
        all.values.sortedByDescending { it.at }.take(RECENT)
    }

    /** Files and folders below [roots] with [text] in their name, the nearest first. [found] hears of them as they turn up. */
    suspend fun search(roots: List<File>, text: String, kinds: List<String>?, found: (List<Entry>) -> Unit) = withContext(Dispatchers.IO) {
        val next = ArrayDeque(roots)
        val been = HashSet(roots)
        val got = LinkedHashMap<File, Entry>()
        var seen = 0
        var told = 0L
        while (next.isNotEmpty() && got.size < MOST_FOUND && seen < MOST_SEEN) {
            currentCoroutineContext().ensureActive()
            val here = read(next.removeFirst()) ?: continue
            seen += here.size
            here.forEach { e ->
                if (e.folder && been.add(e.file)) next += e.file
                if (e.name.contains(text, ignoreCase = true) && fits(e, kinds)) got[e.file] = e
            }
            val now = System.currentTimeMillis()
            if (now - told > 250) { told = now; found(got.values.take(MOST_FOUND)) }
        }
        currentCoroutineContext().ensureActive()
        found(got.values.take(MOST_FOUND))
    }
}

/** Small pictures of files, the last few hundred of them. Two at a time: a photo from a phone is large before it is small. */
internal object Thumbs {
    private const val SIDE = 320
    private const val KEPT = 400
    private const val LARGEST = 80L * 1024 * 1024
    private val few = Dispatchers.IO.limitedParallelism(2)
    private val all = object : LinkedHashMap<String, ImageBitmap?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap?>) = size > KEPT
    }

    fun can(e: Entry) = !e.folder && !e.away && (e.ending in Files.PICTURES && e.size < LARGEST || e.ending in Files.VIDEOS)
    private fun key(e: Entry) = "${e.file.path}|${e.at}|${e.size}"
    fun ready(e: Entry): ImageBitmap? = synchronized(all) { all[key(e)] }

    suspend fun of(e: Entry): ImageBitmap? {
        val key = key(e)
        synchronized(all) { if (key in all) return all[key] }
        return withContext(few) {
            // Scrolled past while it waited.
            currentCoroutineContext().ensureActive()
            val small = runCatching {
                if (e.ending in Files.VIDEOS) Av.frame(e.file, 0)?.let { Image.makeFromBitmap(it.sk) }?.use(::shrink)
                else Image.makeFromEncoded(e.file.readBytes()).use(::shrink)
            }.getOrNull()
            synchronized(all) { all[key] = small }
            small
        }
    }

    private fun shrink(i: Image): ImageBitmap {
        val by = minOf(1f, SIDE.toFloat() / minOf(i.width, i.height).coerceAtLeast(1), 4f * SIDE / maxOf(i.width, i.height))
        val w = (i.width * by).toInt().coerceAtLeast(1); val h = (i.height * by).toInt().coerceAtLeast(1)
        val into = Bitmap().apply { allocN32Pixels(w, h) }
        Canvas(into).use { it.drawImageRect(i, Rect.makeWH(i.width.toFloat(), i.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true) }
        return into.setImmutable().asComposeImageBitmap()
    }
}

/** When a file was last changed, in as few words as it takes. */
internal fun changed(at: Long, now: Long = System.currentTimeMillis()): String {
    val then = Calendar.getInstance().apply { timeInMillis = at }
    val day = Calendar.getInstance().apply { timeInMillis = now }
    fun same() = then.get(Calendar.YEAR) == day.get(Calendar.YEAR) && then.get(Calendar.DAY_OF_YEAR) == day.get(Calendar.DAY_OF_YEAR)
    val clock = SimpleDateFormat("HH:mm", Locale.US).format(at)
    if (same()) return "Today $clock"
    day.add(Calendar.DAY_OF_YEAR, -1)
    if (same()) return "Yesterday $clock"
    return SimpleDateFormat("d MMM yyyy", Locale.US).format(at)
}
