package com.fetch.core.designsystem

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** Lets somebody choose a song or a sound out of all there are on the phone. Returns what opens the list. */
@Composable
fun rememberMusicPick(onPick: (Uri) -> Unit): () -> Unit {
    val pick by rememberUpdatedState(onPick)
    var open by remember { mutableStateOf(false) }
    // For what the phone doesn't count as sound, like the sound of a video, and for files that lie in a cloud.
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) { open = false; pick(it) } }
    if (open) MusicSheet({ open = false; pick(it) }, { files.launch(arrayOf("audio/*", "video/*", "application/ogg")) }, { open = false })
    return { open = true }
}

private val PERMISSION = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

@Composable
private fun MusicSheet(onPick: (Uri) -> Unit, onFiles: () -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val context = LocalContext.current
    fun may() = ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED
    var allowed by remember { mutableStateOf(may()) }
    /** Android no longer asks after two refusals, so only its settings are left. */
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; refused = !it && context.finallyRefused() }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { allowed = may() }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(PERMISSION) }

    var failed by remember { mutableStateOf(false) }
    val all by produceState<List<Track>?>(null, allowed) {
        if (!allowed) return@produceState
        // What was just downloaded gets its name and length a moment later.
        val news = Channel<Unit>(Channel.CONFLATED)
        val watch = object : ContentObserver(null) { override fun onChange(selfChange: Boolean) { news.trySend(Unit) } }
        context.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, watch)
        try {
            while (true) {
                runCatching { withContext(Dispatchers.IO) { context.tracks() } }.onSuccess { value = it; failed = false }.onFailure { if (it is CancellationException) throw it; if (value == null) { value = emptyList(); failed = true } }
                news.receive()
                delay(400)
            }
        } finally { context.contentResolver.unregisterContentObserver(watch) }
    }
    var query by remember { mutableStateOf("") }
    val shown = remember(all, query) { all?.matching(query) }
    val list = rememberLazyListState()
    LaunchedEffect(query) { list.scrollToItem(0) }

    FetchSheet(onDismiss) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).imePadding().testTag("music")) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Music and sounds", style = Fetch.type.title, color = c.text)
                shown?.takeIf { it.isNotEmpty() }?.let { Text("${it.size}", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(start = 8.dp)) }
                Spacer(Modifier.weight(1f))
                IconBtn(FetchIcons.Folder, "Look through files", onFiles)
            }
            val found = shown
            if (!allowed) Hint(
                "Let Fetch see your music", "Then every song and sound on this phone is listed here. Nothing is sent before you choose it.",
                if (refused) "Open settings" else "Allow",
            ) {
                if (refused) settings.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                else ask.launch(PERMISSION)
            } else {
                FetchTextField(query, { query = it }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), placeholder = "Search by name, artist or folder")
                if (found == null) Hint("Looking through your phone", "", null) {}
                else if (found.isEmpty()) {
                    if (query.isNotBlank()) Hint("Nothing found", "No sound on this phone goes by that name.", null) {}
                    else Hint(if (failed) "Couldn't read the list" else "No music on this phone", "You can still look through your files.", "Look through files", onFiles)
                } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), list) {
                    items(found, { it.address }) { t -> TrackRow(t) { onPick(Uri.parse(t.address)) } }
                }
            }
        }
    }
}

@Composable
private fun TrackRow(t: Track, onClick: () -> Unit) {
    val c = Fetch.colors
    val context = LocalContext.current
    val cover by produceState<ImageBitmap?>(null, t.address) { value = withContext(Dispatchers.IO) { context.cover(t) } }
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(c.surfaceHighest), contentAlignment = Alignment.Center) {
            cover?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Icon(FetchIcons.Music, null, tint = c.textMuted, modifier = Modifier.size(16.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(t.title, style = Fetch.type.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(t.artist, t.folder.ifEmpty { null }).joinToString(" · "), style = Fetch.type.small, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (t.ms > 0) Text("%d:%02d".format(java.util.Locale.ROOT, t.ms / 60_000, t.ms / 1000 % 60), style = Fetch.type.meta, color = c.textMuted)
    }
}

@Composable
private fun Hint(title: String, body: String, button: String?, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = Fetch.type.title, color = Fetch.colors.text, textAlign = TextAlign.Center)
        if (body.isNotEmpty()) { Spacer(Modifier.height(6.dp)); Text(body, style = Fetch.type.small, color = Fetch.colors.textSecondary, textAlign = TextAlign.Center) }
        if (button != null) { Spacer(Modifier.height(18.dp)); FetchButton(button, onClick, Modifier.width(220.dp)) }
    }
}

private fun Context.finallyRefused(): Boolean {
    var at: Context? = this
    while (at is ContextWrapper && at !is Activity) at = at.baseContext
    return (at as? Activity)?.shouldShowRequestPermissionRationale(PERMISSION) == false
}

/** Every sound file Android knows of, on a card too, the latest first. */
private fun Context.tracks(): List<Track> {
    val from = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    @Suppress("DEPRECATION") // Only read for the name of the folder, which older versions keep nowhere else.
    val columns = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.DURATION)
    return contentResolver.query(from, columns, null, null, "${MediaStore.Audio.Media.DATE_ADDED} DESC, ${MediaStore.Audio.Media._ID} DESC")!!.use { q ->
        buildList {
            while (q.moveToNext()) {
                val path = q.getString(4).orEmpty()
                val file = q.getString(3) ?: File(path).name
                add(
                    Track(
                        ContentUris.withAppendedId(from, q.getLong(0)).toString(), q.getString(1)?.ifBlank { null } ?: file,
                        q.getString(2)?.takeIf { it.isNotBlank() && it != MediaStore.UNKNOWN_STRING }, file, File(path).parentFile?.name.orEmpty(), q.getLong(5),
                    ),
                )
            }
        }
    }
}

private fun Context.cover(t: Track): ImageBitmap? =
    if (Build.VERSION.SDK_INT < 29) null else runCatching { contentResolver.loadThumbnail(Uri.parse(t.address), Size(132, 132), null).asImageBitmap() }.getOrNull()
