package com.fetch.feature.servers

import com.fetch.core.designsystem.Section
import androidx.compose.ui.unit.DpSize
import com.fetch.core.designsystem.BannerImage
import com.fetch.core.designsystem.Tile
import com.fetch.core.designsystem.ColourField
import com.fetch.core.designsystem.BackdropTile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fetch.core.data.ServerView
import com.fetch.core.designsystem.AccentScope
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.ChatBackground
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.NameText
import com.fetch.core.designsystem.Pattern
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.Preset
import com.fetch.core.designsystem.SHARED_PICTURE
import com.fetch.core.designsystem.SectionLabel
import com.fetch.core.designsystem.blend
import com.fetch.core.designsystem.tintOrNull
import com.fetch.core.protocol.LookW
import com.fetch.core.protocol.ServerOp
import com.fetch.core.protocol.ServerStateW

/** What a server's stored backdrop means to [ChatBackground]. */
fun LookW.background(): String? = when {
    backdrop.isEmpty() -> null
    backdrop == SHARED_PICTURE -> SHARED_PICTURE
    else -> "preset:$backdrop"
}

/** Everything about a server's looks on one page, with a small room on top that wears it. */
@Composable
internal fun LookEditor(v: ServerView, s: ServerStateW, vm: ServerViewModel, onBack: () -> Unit) {
    val c = Fetch.colors
    var accent by remember { mutableLongStateOf(s.accent) }
    var look by remember { mutableStateOf(s.look) }
    // Colours on their way: only the preview shows them, not all the samples below.
    var draft by remember { mutableStateOf<Pair<Long, LookW>?>(null) }
    val images = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    val banner = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) vm.setPicture("banner", it) }
    val icon = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) vm.setPicture("icon", it) }
    val backdrop = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {
        if (it != null) { vm.setPicture("backdrop", it); look = look.copy(backdrop = SHARED_PICTURE) }
    }
    Page("Look", v.name, onBack, bottom = {
        FetchButton("Save", { vm.run(ServerOp.EditServer(s.name, s.about, accent, look), "Everyone sees the new look") }, Modifier.fillMaxWidth(), enabled = accent != s.accent || look != s.look)
    }) {
        (draft ?: (accent to look)).let { (a, l) -> Preview(v, s, a, l) }
        Section { ListRow(if (v.icon == null) "Add a picture of the server" else "Change the server's picture", icon = FetchIcons.Camera, onClick = { icon.launch(images) }) }
        Section("colours", Modifier.padding(top = 14.dp)) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                ColourField("Main", accent, { accent = it; if (it == 0L) look = look.copy(accent2 = 0); draft = null }, none = true, onDrag = { draft = it to look })
                if (accent != 0L) {
                    Spacer(Modifier.height(14.dp))
                    ColourField("Fades into", look.accent2, { look = look.copy(accent2 = it); draft = null }, none = true, onDrag = { draft = accent to look.copy(accent2 = it) })
                }
            }
        }
        Section("banner", Modifier.padding(top = 18.dp)) {
            if (v.banner == null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pattern.entries.forEach { p ->
                    val key = if (p == Pattern.TILES) "" else p.key
                    Tile(p.label, look.pattern == key, { look = look.copy(pattern = key) }, size = DpSize(132.dp, 64.dp), what = "Banner") { BannerImage(v.id, null, accent.toAccent(c.text), look.accent2.tintOrNull(), Modifier.matchParentSize(), pattern = p.key) }
                }
            }
            ListRow(if (v.banner == null) "Use a picture" else "Change the picture", icon = FetchIcons.Image, onClick = { banner.launch(images) })
            if (v.banner != null) ListRow("Back to a pattern", icon = FetchIcons.Close, onClick = { vm.setPicture("banner", null) })
        }
        Section("behind the messages", Modifier.padding(top = 14.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Nothing chosen shows each member the background of their own app.
                (listOf<Preset?>(null) + Preset.entries).forEach { p ->
                    val key = p?.key.orEmpty()
                    BackdropTile(p, look.backdrop == key, { look = look.copy(backdrop = key) }, usual = "Their own", tint = accent.tintOrNull())
                }
                Tile("Picture", look.backdrop == SHARED_PICTURE, { if (v.backdrop == null || look.backdrop == SHARED_PICTURE) backdrop.launch(images) else look = look.copy(backdrop = SHARED_PICTURE) }, what = "Background") {
                    if (v.backdrop != null) ChatBackground(SHARED_PICTURE, picture = v.backdrop)
                    else androidx.compose.material3.Icon(FetchIcons.Image, null, tint = c.textMuted, modifier = Modifier.align(Alignment.Center).size(18.dp))
                }
            }
            Note("Colours are lightened when needed so text stays readable. Members can switch server looks off, or pick their own background for a room.")
        }
    }
}

@Composable
private fun Preview(v: ServerView, s: ServerStateW, accent: Long, look: LookW) = AccentScope(accent, look.accent2) {
    val c = Fetch.colors
    Column(Modifier.padding(16.dp).clip(RoundedCornerShape(16.dp)).border(0.5.dp, c.stroke, RoundedCornerShape(16.dp)).background(c.bg)) {
        Box {
            Banner(v, look, accent.toAccent(c.text), Modifier.fillMaxWidth().height(84.dp))
            Row(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(v.name, v.icon, size = 34.dp, square = true)
                Spacer(Modifier.width(10.dp))
                NameText(s.name, Fetch.type.title, first = accent.toAccent(c.text), second = look.accent2.tintOrNull())
            }
        }
        Box(Modifier.fillMaxWidth().height(116.dp)) {
            ChatBackground(look.background(), picture = v.backdrop, tint = accent.tintOrNull())
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Is this the new look?", style = Fetch.type.body, color = c.text, modifier = Modifier.background(c.surfaceHigh, RoundedCornerShape(14.dp, 14.dp, 14.dp, 4.dp)).padding(horizontal = 12.dp, vertical = 8.dp))
                Text("It is. Like it?", style = Fetch.type.body, color = c.onAccent, modifier = Modifier.align(Alignment.End).background(blend(c.accent, c.accent2), RoundedCornerShape(14.dp, 14.dp, 4.dp, 14.dp)).padding(horizontal = 12.dp, vertical = 8.dp))
            }
        }
    }
}
