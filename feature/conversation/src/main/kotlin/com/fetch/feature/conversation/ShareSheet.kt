package com.fetch.feature.conversation

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchTextField
import kotlinx.coroutines.flow.Flow

/** Who gets what another app shared. Whoever was picked before stands on top, ticked, and nothing leaves without the button. */
@Composable
fun ShareSheet(s: Shared, targets: Flow<List<Target>>, glance: suspend (Uri) -> Glance, onSend: (List<Target>, String) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val all by targets.collectAsState(null)
    val picked = remember(s) { mutableStateListOf<String>().apply { s.to?.let(::add) } }
    var query by remember(s) { mutableStateOf("") }
    var words by remember(s) { mutableStateOf(s.text) }
    val listed = remember(all, s) { all.orEmpty().sortedByDescending { it.id == s.to } }
    val to = listed.filter { it.id in picked }
    FetchSheet(onDismiss = onDismiss) {
        Column(Modifier.imePadding()) {
            Text("Send to", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            if (s.photos.isNotEmpty() || s.files.isNotEmpty()) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                s.photos.forEach { key(it) { Thumb(Shot(it, picked = true), Modifier.size(56.dp)) } }
                s.files.forEach { key(it) { FileGlance(it, glance) } }
            }
            FetchTextField(query, { query = it }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), placeholder = "Search people, groups and rooms")
            TargetList(listed, query, picked, "share_list", Modifier.weight(1f, fill = false).heightIn(max = 340.dp))
            FetchTextField(words, { words = it.take(MessagingEngine.MAX_TEXT) }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), placeholder = "Add a message", singleLine = false, maxLines = 4)
            FetchButton(
                when (to.size) { 0 -> "Send"; 1 -> "Send to " + to[0].title.let { if (it.length > 24) it.take(22).trimEnd() + "…" else it }; else -> "Send to ${to.size}" }, { onSend(to, words) },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                enabled = to.isNotEmpty() && (s.photos.isNotEmpty() || s.files.isNotEmpty() || words.isNotBlank()), icon = FetchIcons.Send,
            )
        }
    }
}

@Composable
private fun FileGlance(uri: Uri, glance: suspend (Uri) -> Glance) {
    val c = Fetch.colors
    var g by remember(uri) { mutableStateOf<Glance?>(null) }
    LaunchedEffect(uri) { g = runCatching { glance(uri) }.getOrNull() }
    val picture = remember(g) { g?.picture?.asImageBitmap() }
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.clip(shape).background(c.surfaceHighest).border(0.5.dp, c.stroke, shape), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(56.dp).background(c.surface), contentAlignment = Alignment.Center) {
            if (picture != null) {
                Image(picture, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                Box(Modifier.size(24.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) { Icon(FetchIcons.Play, null, tint = Color.White, modifier = Modifier.size(10.dp)) }
            } else Icon(kindIcon(g?.mime.orEmpty()), null, tint = c.textSecondary, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.padding(horizontal = 12.dp).widthIn(max = 190.dp)) {
            Text(g?.name ?: "…", style = Fetch.type.small, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            g?.size?.takeIf { it > 0 }?.let { Text(fileSize(it), style = Fetch.type.meta, color = c.textMuted) }
        }
    }
}
