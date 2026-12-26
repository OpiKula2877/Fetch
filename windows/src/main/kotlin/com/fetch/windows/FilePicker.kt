package com.fetch.windows

import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.WholeScreen
import com.fetch.feature.conversation.fileSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Shows what [Files] asks for, over everything else in the window. */
@Composable
fun FilePickerHost() {
    DisposableEffect(Unit) { Files.shown++; onDispose { Files.shown-- } }
    val ask = Files.asking ?: return
    key(ask) { FilePicker(ask) }
}

private val FILM = Files.VIDEOS.toSet()
private val SOUND = Files.SOUNDS.toSet()
private val PACKED = setOf("zip", "rar", "7z", "gz", "tar")

private fun picture(e: Entry): ImageVector = when {
    e.folder -> FetchIcons.Folder
    e.ending in Files.PICTURES -> FetchIcons.Image
    e.ending in FILM -> FetchIcons.Film
    e.ending in SOUND -> FetchIcons.Music
    e.ending in PACKED -> FetchIcons.Storage
    else -> FetchIcons.File
}

/** "photo", "photo or video" and so on: what this is about. */
private fun what(kinds: List<String>?): String = when {
    kinds == null -> "file"
    kinds.all { it in FILM } -> "video"
    kinds.any { it in FILM } -> "photo or video"
    kinds.all { it in SOUND } -> "sound"
    kinds == listOf("gif") -> "GIF"
    kinds.all { it in Files.PICTURES } -> "photo"
    else -> "file"
}

/** Characters Windows doesn't allow in a name. */
private fun clean(name: String) = name.filter { it >= ' ' && it !in "\\/:*?\"<>|" }.trim().trimEnd('.')

private class Spot(val name: String, val icon: ImageVector, /** Null is what is newest, wherever it lies. */ val dir: File?)

@Composable
internal fun FilePicker(ask: Files.Ask) = WholeScreen({ ask.give(null) }) {
    val c = Fetch.colors
    BoxWithConstraints(Modifier.fillMaxSize().pointerInput(ask) { detectTapGestures { ask.give(null) } }, contentAlignment = Alignment.Center) {
        val wide = maxWidth >= 720.dp
        val shape = RoundedCornerShape(16.dp)
        Box(
            // A click beside it closes it, one inside does not.
            Modifier.padding(if (wide) 28.dp else 10.dp).sizeIn(maxWidth = 1180.dp, maxHeight = 820.dp).fillMaxSize()
                .clip(shape).background(c.raised).border(0.5.dp, c.stroke, shape).pointerInput(Unit) { detectTapGestures { } }.testTag("file_picker"),
        ) { Inside(ask, wide) }
    }
}

@Composable
private fun Inside(ask: Files.Ask, wide: Boolean) {
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    val saving = ask.name != null
    val many = ask.most > 1
    val held = LocalWindowInfo.current
    val homes = remember { Files.homes() }
    val drives by produceState(emptyList<File>()) { value = withContext(Dispatchers.IO) { File.listRoots().orEmpty().filter { it.totalSpace > 0 } } }
    val ways = remember { Computer.ways.value }
    var at by remember { mutableStateOf(ways.folder?.let(::File)?.takeIf { it.isDirectory } ?: if (saving) Files.downloads else null) }
    var been by remember { mutableStateOf(emptyList<File?>()) }
    var query by remember { mutableStateOf(TextFieldValue()) }
    var name by remember { mutableStateOf(ask.name.orEmpty().let { TextFieldValue(it, TextRange(0, it.substringBeforeLast('.').length)) }) }
    var rows by remember { mutableStateOf(ways.rows) }
    var order by remember { mutableStateOf(Order.entries.firstOrNull { it.name == ways.order } ?: Order.NEWEST) }
    var chosen by remember { mutableStateOf<Entry?>(null) }
    /** Where several can be picked: those that are, in that order, from any folder. */
    var marked by remember { mutableStateOf(emptyList<Entry>()) }
    var full by remember { mutableStateOf(false) }
    LaunchedEffect(full) { if (full) { delay(2_500); full = false } }
    var here by remember { mutableStateOf<List<Entry>?>(null) }
    var closed by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<Entry>?>(null) }
    var looking by remember { mutableStateOf(false) }
    var again by remember { mutableIntStateOf(0) }
    var replacing by remember { mutableStateOf<File?>(null) }
    var naming by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val grid = rememberLazyGridState()
    val text = query.text.trim()

    fun go(to: File?, back: Boolean = false) {
        if (!back && to != at) been = (been + at).takeLast(50)
        at = to; query = TextFieldValue(); chosen = null
    }
    fun back() { if (been.isNotEmpty()) { val to = been.last(); been = been.dropLast(1); go(to, back = true) } }
    fun up() { at?.parentFile?.let { go(it) } }
    fun finish(all: List<File>) {
        val f = all.firstOrNull() ?: return
        Computer.change { it.copy(folder = f.parent ?: it.folder, rows = rows, order = order.name) }
        ask.give(all)
    }
    fun finish(f: File) = finish(listOf(f))
    fun on(e: Entry) = if (many) marked.any { it.file == e.file } else chosen?.file == e.file
    fun mark(all: List<Entry>) {
        val new = all.filter { !it.folder && !on(it) }
        full = marked.size + new.size > ask.most
        marked = (marked + new).take(ask.most)
    }
    fun unmark(e: Entry) { marked = marked.filter { it.file != e.file }; full = false }
    fun save() {
        val dir = at ?: return
        val wanted = clean(name.text)
        if (wanted.isEmpty()) return
        // Without its ending Windows wouldn't know what it is.
        val ending = ask.name.orEmpty().substringAfterLast('.', "")
        val f = File(dir, if (ending.isEmpty() || wanted.endsWith(".$ending", ignoreCase = true)) wanted else "$wanted.$ending")
        if (f.exists()) replacing = f else finish(f)
    }
    fun open(e: Entry) { if (e.folder) go(e.file) else if (saving) save() else if (many) { mark(listOf(e)); if (on(e)) finish(marked.map { it.file }) } else finish(e.file) }

    LaunchedEffect(at, again) {
        val dir = at
        if (dir == null) { closed = false; here = Browse.recent(homes.map { it.second }, ask.kinds); return@LaunchedEffect }
        var stamp = -1L
        while (true) {
            // A download that has just finished turns up by itself.
            val now = withContext(Dispatchers.IO) { dir.lastModified() }
            if (now != stamp) { stamp = now; val got = Browse.inside(dir); closed = got == null; here = got.orEmpty() }
            delay(1_500)
        }
    }
    LaunchedEffect(at) { grid.scrollToItem(0) }
    LaunchedEffect(text, at) {
        found = null; looking = false
        if (text.isEmpty()) return@LaunchedEffect
        delay(180)
        // A whole path, as Windows copies it.
        val path = text.trim('"')
        if (path.length > 2 && (path[1] == ':' || path.startsWith("\\\\"))) {
            val e = withContext(Dispatchers.IO) { runCatching { File(path).takeIf { it.exists() }?.let { it to it.isDirectory } }.getOrNull() } ?: return@LaunchedEffect
            if (e.second) go(e.first) else if (!saving) { go(e.first.parentFile); chosen = withContext(Dispatchers.IO) { Browse.one(e.first) }?.takeIf { Browse.fits(it, ask.kinds) } }
            return@LaunchedEffect
        }
        looking = true
        Browse.search(at?.let(::listOf) ?: homes.map { it.second }, text, ask.kinds) { found = it }
        looking = false
    }

    val all by remember {
        derivedStateOf {
            val from = if (query.text.isBlank()) here.orEmpty() else found ?: here.orEmpty().filter { it.name.contains(query.text.trim(), ignoreCase = true) }
            val (dirs, files) = from.filter { Browse.fits(it, ask.kinds) }.partition { it.folder }
            dirs.sortedWith(if (order == Order.NEWEST) Order.NEWEST.by else Order.NAME.by) to files.sortedWith(order.by)
        }
    }
    val (dirs, files) = all
    /** One click: another one, or not that one after all. With Shift, everything from the last one to here. */
    fun click(e: Entry) {
        val from = files.indexOfFirst { it.file == chosen?.file }
        when {
            !many -> Unit
            held.keyboardModifiers.isShiftPressed && from >= 0 -> files.indexOfFirst { it.file == e.file }.let { to -> mark(if (from <= to) files.subList(from, to + 1) else files.subList(to, from + 1).asReversed()) }
            on(e) -> unmark(e)
            else -> mark(listOf(e))
        }
        chosen = e
    }
    val hidden = if (text.isEmpty()) here.orEmpty().count { !Browse.fits(it, ask.kinds) } else 0

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxWidth - (if (wide) 196.dp else 0.dp) - 32.dp
        val across = if (rows) 1 else (room / 148.dp).toInt().coerceAtLeast(2)

        fun move(by: Int, line: Boolean) {
            val list = dirs + files
            if (list.isEmpty()) return
            val i = list.indexOfFirst { it.file == chosen?.file }
            val n = dirs.size
            val to = when {
                i < 0 -> 0
                !line -> i + by
                // Folders and files are two blocks, so a line down from the last folders is the first files.
                by > 0 && i < n && i + across >= n -> if (i / across < (n - 1) / across) n - 1 else n + i % across
                by < 0 && i >= n && i - n < across && n > 0 -> minOf((n - 1) / across * across + (i - n), n - 1)
                else -> i + by * across
            }
            val go = if (line && to !in list.indices) (if (to < 0) i else list.lastIndex).coerceAtLeast(0) else to.coerceIn(list.indices)
            chosen = list[go]
            val item = go + (if (n > 0) 1 else 0) + if (go >= n) 1 else 0
            val seen = grid.layoutInfo.visibleItemsInfo
            val whole = seen.filter { it.offset.y >= 0 && it.offset.y + it.size.height <= grid.layoutInfo.viewportEndOffset }
            if (whole.none { it.index == item }) scope.launch { if (item > (seen.lastOrNull()?.index ?: 0) - across) grid.scrollToItem((item - across * 2).coerceAtLeast(0)) else grid.scrollToItem(item) }
        }
        fun press(e: KeyEvent): Boolean {
            if (e.type != KeyEventType.KeyDown) return false
            when (e.key) {
                Key.Escape -> if (query.text.isEmpty()) ask.give(null) else query = TextFieldValue()
                Key.Enter, Key.NumPadEnter -> if (marked.isNotEmpty() && chosen?.folder != true) finish(marked.map { it.file }) else if (saving && chosen?.folder != true) save() else (chosen ?: files.singleOrNull()?.takeIf { text.isNotEmpty() })?.let(::open)
                Key.DirectionDown -> move(1, true)
                Key.DirectionUp -> if (e.isAltPressed) up() else move(-1, true)
                Key.DirectionLeft -> when { e.isAltPressed -> back(); saving || rows || query.text.isNotEmpty() -> return false; else -> move(-1, false) }
                Key.DirectionRight -> if (saving || rows || query.text.isNotEmpty()) return false else move(1, false)
                Key.Backspace -> if (saving || query.text.isNotEmpty()) return false else up()
                Key.F5 -> again++
                Key.Spacebar -> if (!many || query.text.isNotEmpty()) return false else chosen?.takeIf { !it.folder }?.let { if (on(it)) unmark(it) else mark(listOf(it)) }
                Key.A -> if (!many || !e.isCtrlPressed || query.text.isNotEmpty()) return false else mark(files)
                else -> return false
            }
            return true
        }

        // Whatever was clicked, the keys go on searching, or naming the file.
        LaunchedEffect(at) { withFrameNanos { }; runCatching { field.requestFocus() } }

        Column(Modifier.fillMaxSize().onPreviewKeyEvent { replacing == null && !naming && press(it) }) {
            // What it is for, and looking for it.
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (saving) "Save as" else if (many) "Choose ${what(ask.kinds).replace("photo or", "photos or")}s" else "Choose a ${what(ask.kinds)}", style = Fetch.type.title, color = c.text, maxLines = 1)
                Spacer(Modifier.width(20.dp))
                Row(
                    Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp)).background(c.surface).border(0.5.dp, c.stroke, RoundedCornerShape(10.dp)).padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(FetchIcons.Search, null, tint = c.icon, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(9.dp))
                    Written(query, { query = it }, if (at == null) "Search your files, or paste a path" else "Search in ${at!!.name.ifEmpty { at!!.path }}, or paste a path", Modifier.weight(1f).then(if (saving) Modifier else Modifier.focusRequester(field)))
                    if (looking) Text("searching…", style = Fetch.type.meta, color = c.textMuted)
                }
                Spacer(Modifier.width(8.dp))
                IconBtn(FetchIcons.Close, "Close", { ask.give(null) }, size = 34.dp, iconSize = 16.dp)
            }
            Hairline()
            Row(Modifier.weight(1f)) {
                val spots = buildList {
                    if (!saving) add(Spot("Recent", FetchIcons.Clock, null))
                    homes.forEach { (n, f) -> add(Spot(n, when (n) { "Desktop" -> FetchIcons.Computer; "Downloads" -> FetchIcons.Download; "Pictures" -> FetchIcons.Image; "Videos" -> FetchIcons.Film; "Music" -> FetchIcons.Music; else -> FetchIcons.File }, f)) }
                }
                val disks = drives.map { Spot("Drive ${it.path.trimEnd('\\')}", FetchIcons.Storage, it) }
                if (wide) {
                    Column(Modifier.width(196.dp).fillMaxHeight().background(c.surface.copy(alpha = 0.5f)).verticalScroll(rememberScrollState()).padding(8.dp)) {
                        Heading("places")
                        spots.forEach { s -> Place(s, at == s.dir) { go(s.dir) } }
                        if (disks.isNotEmpty()) { Spacer(Modifier.height(10.dp)); Heading("drives") }
                        disks.forEach { s -> Place(s, at == s.dir) { go(s.dir) } }
                    }
                    Box(Modifier.width(0.5.dp).fillMaxHeight().background(c.hairline))
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    if (!wide) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (spots + disks).forEach { s -> Pill(s.name, at == s.dir, { go(s.dir) }) }
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconBtn(FetchIcons.Back, "Back", ::back, size = 30.dp, iconSize = 15.dp, enabled = been.isNotEmpty())
                        Trail(at, Modifier.weight(1f)) { go(it) }
                        if (saving && at != null) Hint("New folder") { IconBtn(FetchIcons.Plus, "New folder", { naming = true }, size = 30.dp, iconSize = 15.dp) }
                        if (wide) Order.entries.forEach { o -> Spacer(Modifier.width(6.dp)); Pill(o.label, order == o, { order = o }) }
                        Spacer(Modifier.width(8.dp))
                        Hint(if (rows) "Show as tiles" else "Show as a list") { IconBtn(if (rows) FetchIcons.Tiles else FetchIcons.Rows, if (rows) "Show as tiles" else "Show as a list", { rows = !rows }, size = 30.dp, iconSize = 15.dp) }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        LazyVerticalGrid(
                            GridCells.Fixed(across), Modifier.fillMaxSize().testTag("files"), grid, PaddingValues(start = 14.dp, end = 18.dp, bottom = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(if (rows) 0.dp else 8.dp),
                        ) {
                            if (dirs.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Heading("folders") }
                            items(dirs, { "d" + it.file.path }) { e -> Tap(e, chosen?.file == e.file, { chosen = it }, ::open) { on, over -> if (rows) Line(e, on, over, text.isNotEmpty()) else Dir(e, on, over) } }
                            if (files.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Heading(if (at == null && text.isEmpty()) "newest" else "files") }
                            items(files, { "f" + it.file.path }) { e ->
                                val nth = if (many) marked.indexOfFirst { it.file == e.file } + 1 else 0
                                val here = many && chosen?.file == e.file
                                Tap(e, on(e), { click(it); if (saving) name = TextFieldValue(it.name) }, ::open) { on, over -> if (rows) Line(e, on, over || here, at == null || text.isNotEmpty(), nth) else Tile(e, on, over || here, nth) }
                            }
                        }
                        if (dirs.isEmpty() && files.isEmpty() && here != null && !looking) Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            val none = if (saving) "file" else what(ask.kinds)
                            Text(if (closed) "// no way in" else if (text.isNotEmpty()) "// nothing found" else "// empty", style = Fetch.type.meta, color = c.textMuted)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                if (closed) "Windows doesn't let Fetch read this folder." else if (text.isNotEmpty()) "Nothing here has \"$text\" in its name." else if (hidden > 0) "No $none here. ${if (hidden == 1) "One other file isn't" else "$hidden other files aren't"} shown." else "There is nothing in this folder.",
                                style = Fetch.type.small, color = c.textSecondary, textAlign = TextAlign.Center,
                            )
                        }
                        VerticalScrollbar(
                            rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 4.dp),
                            style = LocalScrollbarStyle.current.copy(thickness = 6.dp, unhoverColor = c.strokeStrong, hoverColor = c.icon, shape = CircleShape),
                        )
                    }
                }
            }
            Hairline()
            // What is picked, and the way out.
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (saving) {
                    Text("Name", style = Fetch.type.label, color = c.textSecondary)
                    Spacer(Modifier.width(12.dp))
                    Row(Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(10.dp)).background(c.surface).border(0.5.dp, c.stroke, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Written(name, { name = it }, "Give it a name", Modifier.weight(1f).focusRequester(field))
                    }
                } else if (marked.size > 1 || full) {
                    marked.take(if (wide) 5 else 2).forEach { Look(it, 40.dp); Spacer(Modifier.width(5.dp)) }
                    Spacer(Modifier.width(7.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${marked.size} chosen", style = Fetch.type.bodyStrong, color = c.text, maxLines = 1)
                        Text(if (full) "${ask.most} are the most at once" else "${fileSize(marked.sumOf { it.size })} together", style = Fetch.type.meta, color = if (full) c.danger else c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconBtn(FetchIcons.Close, "Choose none", { marked = emptyList(); full = false }, size = 34.dp, iconSize = 14.dp)
                } else {
                    val e = if (many) marked.firstOrNull() else chosen?.takeIf { !it.folder }
                    if (e != null) {
                        Look(e, 40.dp)
                        Spacer(Modifier.width(12.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(e?.name ?: "Nothing chosen yet", style = Fetch.type.bodyStrong, color = if (e != null) c.text else c.textMuted, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Text(if (e != null) "${fileSize(e.size)} · ${changed(e.at)}" else if (many) "Click as many as you like, up to ${ask.most}" else "Double-click a file to take it right away", style = Fetch.type.meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.width(16.dp))
                FetchButton("Cancel", { ask.give(null) }, secondary = true)
                Spacer(Modifier.width(8.dp))
                if (saving) FetchButton("Save", ::save, enabled = at != null && clean(name.text).isNotEmpty())
                else if (many) FetchButton(if (marked.size > 1) "Choose ${marked.size}" else "Choose", { finish(marked.map { it.file }) }, enabled = marked.isNotEmpty())
                else FetchButton("Choose", { chosen?.let(::open) }, enabled = chosen?.folder == false)
            }
        }
    }

    replacing?.let { f -> ConfirmDialog("Replace ${f.name}?", "There already is a file with that name in ${f.parentFile?.name?.ifEmpty { f.parent } ?: "this folder"}. What is in it now would be gone.", "Replace", { finish(f) }, { replacing = null }, destructive = true) }
    if (naming) {
        var new by remember { mutableStateOf(TextFieldValue()) }
        var why by remember { mutableStateOf<String?>(null) }
        val first = remember { FocusRequester() }
        fun make() {
            val f = File(at ?: return, clean(new.text).ifEmpty { return })
            scope.launch {
                if (withContext(Dispatchers.IO) { f.mkdir() }) { naming = false; go(f) } else why = if (f.exists()) "That name is taken" else "Windows doesn't allow a new folder here"
            }
        }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        AlertDialog(
            onDismissRequest = { naming = false }, containerColor = c.surfaceHigh, shape = RoundedCornerShape(16.dp),
            title = { Text("New folder", style = Fetch.type.title, color = c.text) },
            text = {
                Column {
                    Row(Modifier.fillMaxWidth().height(38.dp).clip(RoundedCornerShape(10.dp)).background(c.surface).border(0.5.dp, c.stroke, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Written(new, { new = it; why = null }, "Its name", Modifier.weight(1f).focusRequester(first).onPreviewKeyEvent { e -> (e.key == Key.Enter && e.type == KeyEventType.KeyDown).also { if (it) make() } })
                    }
                    why?.let { Text(it, style = Fetch.type.small, color = c.danger, modifier = Modifier.padding(top = 6.dp)) }
                }
            },
            confirmButton = { TextButton(::make) { Text("Create", style = Fetch.type.bodyStrong, color = c.text) } },
            dismissButton = { TextButton({ naming = false }) { Text("Cancel", style = Fetch.type.body, color = c.textSecondary) } },
        )
    }
}

@Composable
private fun Heading(text: String) = Text("// $text", style = Fetch.type.meta, color = Fetch.colors.textMuted, modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 6.dp))

@Composable
private fun Written(value: TextFieldValue, onChange: (TextFieldValue) -> Unit, hint: String, modifier: Modifier) {
    val c = Fetch.colors
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        if (value.text.isEmpty()) Text(hint, style = Fetch.type.small, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicTextField(value, onChange, Modifier.fillMaxWidth(), textStyle = Fetch.type.small.copy(color = c.text), singleLine = true, cursorBrush = SolidColor(c.accent))
    }
}

@Composable
private fun Place(s: Spot, on: Boolean, onClick: () -> Unit) {
    val c = Fetch.colors
    val source = remember { MutableInteractionSource() }
    val over by source.collectIsHoveredAsState()
    Row(
        Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(8.dp)).background(if (on) c.surfaceHighest else if (over) c.surfaceHigh else Color.Transparent)
            .hoverable(source).clickable(source, null, role = Role.Tab, onClick = onClick).semantics { selected = on }.padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(s.icon, null, tint = if (on) c.text else c.textMuted, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(10.dp))
        Text(s.name, style = Fetch.type.small, color = if (on || over) c.text else c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The way to the folder, each part of it a step back. */
@Composable
private fun Trail(at: File?, modifier: Modifier, onGo: (File) -> Unit) {
    val c = Fetch.colors
    if (at == null) return Text("Recent files", style = Fetch.type.label, color = c.text, modifier = modifier.padding(start = 6.dp))
    val scroll = rememberScrollState()
    // The end of it is where we are.
    LaunchedEffect(at, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(modifier.horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
        val parts = generateSequence(at) { it.parentFile }.toList().asReversed()
        parts.forEachIndexed { i, f ->
            val last = i == parts.lastIndex
            if (i > 0) Icon(FetchIcons.ChevronRight, null, tint = c.icon, modifier = Modifier.size(10.dp))
            Text(
                f.name.ifEmpty { f.path.trimEnd('\\') }, style = Fetch.type.label, color = if (last) c.text else c.textSecondary, maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(enabled = !last) { onGo(f) }.padding(horizontal = 6.dp, vertical = 5.dp),
            )
        }
    }
}

/** One click goes into a folder or picks a file, a second one right after it takes the file. */
@Composable
private fun Tap(e: Entry, on: Boolean, onChoose: (Entry) -> Unit, onOpen: (Entry) -> Unit, content: @Composable (on: Boolean, over: Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val over by source.collectIsHoveredAsState()
    var last by remember { mutableStateOf(0L) }
    Box(Modifier.hoverable(source).clickable(source, null, role = Role.Button) {
        val now = System.currentTimeMillis()
        if (e.folder || now - last < 500) onOpen(e) else onChoose(e)
        last = now
    }.semantics { selected = on; contentDescription = e.name }) { content(on, over) }
}

@Composable
private fun Dir(e: Entry, on: Boolean, over: Boolean) {
    val c = Fetch.colors
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().height(42.dp).clip(shape).background(if (over || on) c.surfaceHighest else c.surfaceHigh).border(if (on) 1.dp else 0.5.dp, if (on) c.accent else c.hairline, shape).padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(FetchIcons.Folder, null, tint = c.textSecondary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(9.dp))
        Text(e.name, style = Fetch.type.small, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** That it is picked, or which one of several it is. */
@Composable
private fun Nth(nth: Int, tint: Color) = if (nth > 0) Text("$nth", style = Fetch.type.label, color = tint) else Icon(FetchIcons.Check, null, tint = tint, modifier = Modifier.size(12.dp))

@Composable
private fun Tile(e: Entry, on: Boolean, over: Boolean, nth: Int) {
    val c = Fetch.colors
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(if (on) c.surfaceHighest else if (over) c.surfaceHigh else Color.Transparent).padding(6.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.18f).clip(RoundedCornerShape(8.dp)).border(if (on) 1.5.dp else 0.5.dp, if (on) c.accent else c.hairline, RoundedCornerShape(8.dp))) {
            Look(e, null)
            if (on) Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(20.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) { Nth(nth, c.onAccent) }
        }
        Text(e.name, style = Fetch.type.small, color = c.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 6.dp))
        Text("${changed(e.at)} · ${fileSize(e.size)}", style = Fetch.type.meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 1.dp, bottom = 2.dp))
    }
}

/** [far]: not all of them lie in the same folder, so it says which one. */
@Composable
private fun Line(e: Entry, on: Boolean, over: Boolean, far: Boolean, nth: Int = 0) {
    val c = Fetch.colors
    Row(
        Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(8.dp)).background(if (on) c.surfaceHighest else if (over) c.surfaceHigh else Color.Transparent).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Look(e, 30.dp)
        Spacer(Modifier.width(11.dp))
        Text(e.name, style = Fetch.type.small, color = c.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
        if (far) Text(e.file.parentFile?.name.orEmpty(), style = Fetch.type.meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(110.dp).padding(start = 12.dp))
        Text(changed(e.at), style = Fetch.type.meta, color = c.textMuted, maxLines = 1, modifier = Modifier.width(106.dp).padding(start = 12.dp))
        Text(if (e.folder) "" else fileSize(e.size), style = Fetch.type.meta, color = c.textMuted, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(66.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) { if (on) Nth(nth, c.accent) }
    }
}

/** What is in a picture or a film, otherwise what kind of file it is. [side]: null to fill what is around it. */
@Composable
private fun Look(e: Entry, side: Dp?) {
    val c = Fetch.colors
    val small by produceState(Thumbs.ready(e), e.file, e.at, e.size) { if (value == null && Thumbs.can(e)) value = Thumbs.of(e) }
    Box((if (side != null) Modifier.size(side).clip(RoundedCornerShape(7.dp)) else Modifier.fillMaxSize()).background(c.surfaceHigh), contentAlignment = Alignment.Center) {
        val s = small
        if (s != null) {
            Image(s, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (e.ending in FILM && side == null) Box(Modifier.size(30.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) { Icon(FetchIcons.Play, null, tint = Color.White, modifier = Modifier.size(13.dp)) }
        } else if (side != null) Icon(picture(e), null, tint = c.textSecondary, modifier = Modifier.size(side * 0.46f))
        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(picture(e), null, tint = c.textSecondary, modifier = Modifier.size(26.dp))
            if (e.ending.isNotEmpty()) Text(e.ending.uppercase().take(8), style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(top = 7.dp))
        }
    }
}
