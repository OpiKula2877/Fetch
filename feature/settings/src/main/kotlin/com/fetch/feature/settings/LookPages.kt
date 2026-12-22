package com.fetch.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.IdentityRepository
import com.fetch.core.designsystem.BannerImage
import com.fetch.core.designsystem.ChatBackground
import com.fetch.core.designsystem.ColourField
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.Preset
import com.fetch.core.designsystem.ProfileHeader
import com.fetch.core.designsystem.ProfilePicture
import com.fetch.core.designsystem.Slide
import com.fetch.core.designsystem.blend
import com.fetch.core.designsystem.tint
import com.fetch.core.designsystem.tintOrNull
import com.fetch.core.model.AppSettings
import com.fetch.core.model.BubbleStyle
import com.fetch.core.model.Density
import com.fetch.core.model.PictureFrame
import com.fetch.core.model.ProfileEffect
import com.fetch.core.model.Tone
import kotlinx.coroutines.launch

/** Bone, Signal, Phosphor, Amber, Rose, Ice, Violet, Alarm. */
private val COLOURS = listOf(0xFFEDEDEDL, 0xFF8AB4FFL, 0xFF5BE38AL, 0xFFFFB547L, 0xFFFF7AA8L, 0xFF5CE1E6L, 0xFFB69CFFL, 0xFFFF5C5CL)

private fun Enum<*>.label() = name.lowercase().replaceFirstChar { it.uppercase() }

// ─────────────────────────── profile ───────────────────────────

@Composable
internal fun ProfilePage(vm: SettingsViewModel) {
    val me by vm.me.collectAsStateWithLifecycle()
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    val id = me?.id ?: return
    val p = me?.profile ?: return
    var name by rememberSaveable { mutableStateOf(p.displayName) }
    var about by rememberSaveable { mutableStateOf(p.about) }
    var avatar by remember { mutableStateOf(p.avatar) }
    var motion by remember { mutableStateOf(p.motion) }
    var banner by remember { mutableStateOf(p.banner) }
    var look by remember { mutableStateOf(p.look) }
    val images = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { vm.loadAvatar(uri)?.let { avatar = it.still; motion = it.motion } }
    }
    val wide = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { vm.loadBanner(uri)?.let { banner = it } }
    }
    // Exactly what contacts will see, updated with every tap below.
    Box(Modifier.clip(RoundedCornerShape(16.dp)).border(0.5.dp, c.stroke, RoundedCornerShape(16.dp)).background(c.bg).testTag("profile_preview")) {
        ProfileHeader(id, name.ifBlank { "?" }, avatar, Modifier.padding(bottom = 18.dp), banner, motion, look, about = about)
    }
    Spacer(Modifier.height(14.dp))
    Group {
        ListRow(if (avatar == null) "Add a photo or GIF" else "Change photo or GIF", subtitle = if (motion != null) "Moving picture" else null, icon = FetchIcons.Camera, onClick = { photo.launch(images) })
        if (avatar != null) ListRow("Remove photo", icon = FetchIcons.Close, onClick = { avatar = null; motion = null })
        ListRow(if (banner == null) "Add a banner" else "Change banner", icon = FetchIcons.Image, onClick = { wide.launch(images) })
        if (banner != null) ListRow("Remove banner", icon = FetchIcons.Close, onClick = { banner = null })
    }
    FetchTextField(name, { name = it.take(40) }, label = "Name")
    Spacer(Modifier.height(14.dp))
    FetchTextField(about, { about = it.take(140) }, label = "About", placeholder = "A line about you", singleLine = false, maxLines = 3)
    Spacer(Modifier.height(8.dp))
    Group("colours") {
        Column(Modifier.padding(16.dp)) {
            ColourField(look.accent, COLOURS, { look = look.copy(accent = it, accent2 = if (it == 0L) 0 else look.accent2) }, none = true)
            if (look.accent != 0L) {
                Text("Fades into", style = Fetch.type.label, color = c.textSecondary, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
                ColourField(look.accent2, COLOURS, { look = look.copy(accent2 = it) }, none = true)
            }
        }
    }
    Group("frame") {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PictureFrame.entries.forEach { f ->
                Choice(f.label(), look.frame == f, "Frame", { look = look.copy(frame = f) }) {
                    ProfilePicture(name.ifBlank { "?" }, avatar, look = look.copy(frame = f), size = 40.dp)
                }
            }
        }
    }
    Group("effect") {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProfileEffect.entries.forEach { e ->
                Choice(e.label(), look.effect == e, "Effect", { look = look.copy(effect = e) }) {
                    BannerImage(id, banner, look.accent.tint(c.text), look.accent2.tintOrNull(), Modifier.matchParentSize(), effect = e)
                }
            }
        }
    }
    Note("Your profile goes to your contacts, end-to-end encrypted. Servers you're on get it too, except the banner.")
    Spacer(Modifier.height(16.dp))
    FetchButton("Save", { vm.saveProfile(name, about, IdentityRepository.Pictures(avatar, banner, motion), look) }, Modifier.fillMaxWidth(), enabled = name.isNotBlank())
}

@Composable
private fun Choice(label: String, on: Boolean, what: String, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val c = Fetch.colors
    Column(Modifier.clickable(interactionSource = null, indication = null, onClick = onClick).semantics { contentDescription = "$what: $label" }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(76.dp).clip(RoundedCornerShape(12.dp)).background(c.bg).border(if (on) 1.5.dp else 0.5.dp, if (on) c.text else c.stroke, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center, content = content,
        )
        Text(label, style = Fetch.type.meta, color = if (on) c.text else c.textMuted, modifier = Modifier.padding(top = 5.dp))
    }
}

// ─────────────────────────── appearance ───────────────────────────

@Composable
internal fun AppearancePage(vm: SettingsViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val c = Fetch.colors
    Sample(s)
    Spacer(Modifier.height(6.dp))
    Group("accent") {
        Column(Modifier.padding(16.dp)) {
            ColourField(s.accent, COLOURS, { v -> vm.update { it.copy(accent = v) } })
            Text("Your bubbles fade into", style = Fetch.type.label, color = c.textSecondary, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
            ColourField(s.accent2, COLOURS, { v -> vm.update { it.copy(accent2 = v) } }, none = true)
        }
    }
    Group("tone") {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Tone.entries.forEach { t -> Pill(t.label(), s.tone == t, { vm.update { it.copy(tone = t) } }) } }
    }
    Group("text size") {
        // Moves with the finger, applied in steps of five.
        val range = AppSettings.TEXT_SCALES
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
            Slide("${s.textScale} %", (s.textScale - range.first) / (range.last - range.first).toFloat(), Brush.linearGradient(listOf(c.surfaceHighest, c.strokeStrong)), c.text) { v ->
                val next = ((range.first + v * (range.last - range.first)) / 5 + 0.5f).toInt() * 5
                if (next != s.textScale) vm.update { it.copy(textScale = next) }
            }
        }
    }
    Group("bubbles") {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { BubbleStyle.entries.forEach { b -> Pill(b.label(), s.bubbleStyle == b, { vm.update { it.copy(bubbleStyle = b) } }) } }
        Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Density.entries.forEach { d -> Pill(d.label(), s.density == d, { vm.update { it.copy(density = d) } }) } }
    }
    Group("default chat background") {
        FlowRow(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Preset.entries.forEach { p ->
                val v = if (p == Preset.NONE) null else "preset:${p.key}"
                Pill(p.label, s.globalChatBackground == v, { vm.update { it.copy(globalChatBackground = v) } })
            }
        }
        Text("Each chat can override this from its own menu, including your own photo.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp))
    }
    Group("effects") {
        Toggle("Server looks", "Rooms wear their server's colours and background", s.serverLooks, { v -> vm.update { it.copy(serverLooks = v) } })
        Toggle("Moving profiles", "GIF pictures, frames and effects", s.motion, { v -> vm.update { it.copy(motion = v) } })
        Toggle("Film grain", "A faint texture over black", s.grain, { v -> vm.update { it.copy(grain = v) } })
        Toggle("CRT scanlines", "Subtle tube lines over the whole app", s.crtEffect, { v -> vm.update { it.copy(crtEffect = v) } })
    }
}

/** A scrap of a chat that shows every choice on the page as it is made. */
@Composable
private fun Sample(s: AppSettings) {
    val c = Fetch.colors
    val minimal = s.bubbleStyle == BubbleStyle.MINIMAL
    val r = when (s.bubbleStyle) { BubbleStyle.ROUNDED -> 18.dp; BubbleStyle.SHARP -> 4.dp; BubbleStyle.MINIMAL -> 10.dp }
    Box(Modifier.fillMaxWidth().height(132.dp).clip(RoundedCornerShape(16.dp)).background(c.bg).border(0.5.dp, c.stroke, RoundedCornerShape(16.dp)).testTag("look_sample")) {
        ChatBackground(s.globalChatBackground)
        Column(Modifier.fillMaxWidth().align(Alignment.Center).padding(14.dp), verticalArrangement = Arrangement.spacedBy(if (s.density == Density.COMPACT) 4.dp else 8.dp)) {
            Text("Did you change something?", style = Fetch.type.body, color = c.text, modifier = Modifier.background(c.surfaceHigh, RoundedCornerShape(r)).border(0.5.dp, c.stroke, RoundedCornerShape(r)).padding(horizontal = 12.dp, vertical = 8.dp))
            Text(
                "Maybe. Do you like it?", style = Fetch.type.body, color = if (minimal) c.text else c.onAccent,
                modifier = Modifier.align(Alignment.End).background(if (minimal) blend(c.surfaceHighest, null) else blend(c.accent, c.accent2), RoundedCornerShape(r)).padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}
