package com.fetch.feature.settings

import android.graphics.Bitmap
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import com.fetch.core.designsystem.AppIcon
import com.fetch.core.model.LookCode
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
    var cutting by remember { mutableStateOf<Bitmap?>(null) }
    val images = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { vm.loadAvatar(uri)?.let { avatar = it.still; motion = it.motion } }
    }
    val wide = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { cutting = vm.openBanner(uri) }
    }
    val template = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri -> if (uri != null) vm.saveTemplate(uri) }
    cutting?.let { src ->
        BannerEditor(src, avatar, name.ifBlank { "?" }, look, { part -> scope.launch { vm.cutBanner(src, part)?.let { banner = it }; cutting = null } }, { cutting = null })
    }
    // Exactly what contacts will see, updated with every tap below.
    Box(Modifier.clip(RoundedCornerShape(16.dp)).border(0.5.dp, c.stroke, RoundedCornerShape(16.dp)).background(c.bg).testTag("profile_preview")) {
        ProfileHeader(id, name.ifBlank { "?" }, avatar, Modifier.padding(bottom = 18.dp), banner, motion, look, about = about, onPicture = { photo.launch(images) }, onBanner = { wide.launch(images) })
    }
    Spacer(Modifier.height(14.dp))
    Group {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FetchButton("Photo", { photo.launch(images) }, Modifier.weight(1f), secondary = true, icon = FetchIcons.Camera)
            FetchButton("GIF", { photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.SingleMimeType("image/gif"))) }, Modifier.weight(1f), secondary = true, icon = FetchIcons.Play)
        }
        if (motion != null) Text("Your picture moves. Everybody can turn moving profiles off for themselves.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp))
        if (avatar != null) ListRow("Remove photo", icon = FetchIcons.Close, onClick = { avatar = null; motion = null })
        ListRow(if (banner == null) "Add a banner" else "Change banner", icon = FetchIcons.Image, onClick = { wide.launch(images) })
        ListRow("Save a banner template", subtitle = "A PNG that shows which part is used", icon = FetchIcons.Download, onClick = { template.launch("fetch-banner.png") })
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
                Choice(if (f == PictureFrame.ESSENCE) "Blue essence" else f.label(), look.frame == f, "Frame", { look = look.copy(frame = f) }) {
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
        Toggle("Nuke flash", "A white screen when a nuke goes off. Turn off if flashing light bothers you", s.nukeFlash, { v -> vm.update { it.copy(nukeFlash = v) } })
        Toggle("Film grain", "A faint texture over black", s.grain, { v -> vm.update { it.copy(grain = v) } })
        Toggle("CRT scanlines", "Subtle tube lines over the whole app", s.crtEffect, { v -> vm.update { it.copy(crtEffect = v) } })
    }
    Icons()
    ShareLook(vm, s)
}

@Composable
private fun Icons() {
    val c = Fetch.colors
    val context = LocalContext.current
    var now by remember { mutableStateOf(AppIcon.current(context)) }
    Group("app icon") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            AppIcon.entries.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { i ->
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { AppIcon.use(context, i); now = i }.padding(vertical = 4.dp).semantics { contentDescription = "Icon ${i.label}" + if (now == i) ", in use" else "" }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.border(1.5.dp, if (now == i) c.text else Color.Transparent, RoundedCornerShape(21.dp)).padding(4.dp).size(58.dp).clip(RoundedCornerShape(17.dp)).border(0.5.dp, c.stroke, RoundedCornerShape(17.dp)), contentAlignment = Alignment.Center) {
                                // Launchers show the middle two thirds of an icon.
                                Image(painterResource(i.back), null, Modifier.requiredSize(87.dp))
                                Image(painterResource(i.front), null, Modifier.requiredSize(87.dp))
                            }
                            Text(i.label, style = Fetch.type.label, color = if (now == i) c.text else c.textMuted, modifier = Modifier.padding(top = 5.dp))
                        }
                    }
                }
            }
        }
    }
    Note("Your launcher may need a moment, and may move the icon.")
}

@Composable
private fun ShareLook(vm: SettingsViewModel, s: AppSettings) {
    val c = Fetch.colors
    val clipboard = LocalClipboardManager.current
    val mine = LookCode.of(s).write()
    var pasted by rememberSaveable { mutableStateOf("") }
    val found = LookCode.read(pasted)
    Group("share your look") {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(mine, style = Fetch.type.meta, color = c.textSecondary, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                Pill("Copy", false, { clipboard.setText(AnnotatedString(mine)); vm.tell("Copied") })
            }
            Spacer(Modifier.height(12.dp))
            FetchTextField(pasted, { pasted = it.take(400) }, label = "Somebody else's look", placeholder = "fetch-look:…")
            Spacer(Modifier.height(10.dp))
            FetchButton(if (pasted.isNotBlank() && found == null) "That isn't a look" else "Put it on", { found?.let { l -> vm.update { l.on(it) }; pasted = "" } }, Modifier.fillMaxWidth(), secondary = true, enabled = found != null)
        }
    }
    Note("Colours, tone, bubbles and drawn backgrounds. Photos are never part of it. In a chat, send it with plus, then My look.")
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
