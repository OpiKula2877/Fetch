package com.fetch.feature.settings

import com.fetch.core.designsystem.plated
import com.fetch.core.designsystem.plate
import com.fetch.core.designsystem.InSight
import com.fetch.core.model.ProfileLook
import com.fetch.core.model.Rank
import com.fetch.core.designsystem.RankMedal
import androidx.compose.material3.Icon
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.PaddingValues
import com.fetch.core.designsystem.Pattern
import com.fetch.core.designsystem.LocalOpenSides
import com.fetch.core.designsystem.SpillHost
import com.fetch.core.designsystem.StreakFigures
import com.fetch.core.designsystem.spills
import androidx.compose.foundation.layout.fillMaxSize
import com.fetch.core.designsystem.BannerScene
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.unit.DpSize
import com.fetch.core.designsystem.scenery
import com.fetch.core.designsystem.Tile
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.Choices
import com.fetch.core.designsystem.BackdropTile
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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import com.fetch.core.designsystem.AccentScope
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
import com.fetch.core.model.Density as Spacing
import com.fetch.core.model.PictureFrame
import com.fetch.core.model.ProfileEffect
import com.fetch.core.model.Tone
import kotlinx.coroutines.launch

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
    // Colours on their way: only the header shows them, not the two dozen samples below.
    var draft by remember { mutableStateOf<ProfileLook?>(null) }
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
    val run by vm.run.collectAsStateWithLifecycle()
    val most = run?.most ?: 0
    // Exactly what contacts will see, updated with every tap below.
    InSight(Modifier.wide().testTag("profile_preview")) {
        ProfileHeader(id, name.ifBlank { "?" }, avatar, Modifier.padding(bottom = 18.dp), banner, motion, draft ?: look, about = about, rank = Rank.of(most, look.rank), onPicture = { photo.launch(images) }, onBanner = { wide.launch(images) })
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
    Group("photos of the day") {
        run?.let { s -> StreakFigures(vm.current(s), s.most, s.seen, Modifier.padding(horizontal = 16.dp, vertical = 14.dp), Rank.of(s.most, look.rank)) }
        Ranks(most, look.rank) { look = look.copy(rank = it) }
    }
    val framed = plated()
    Column(if (framed) Modifier.wide().plate().padding(horizontal = 10.dp, vertical = 12.dp) else Modifier.padding(bottom = 8.dp)) {
        FetchTextField(name, { name = it.take(40) }, label = "Name")
        Spacer(Modifier.height(14.dp))
        FetchTextField(about, { about = it.take(140) }, label = "About", placeholder = "A line about you", singleLine = false, maxLines = 3)
    }
    Group("colours") {
        Column(Modifier.padding(horizontal = 16.dp)) {
            ColourField("Main", look.accent, { look = look.copy(accent = it, accent2 = if (it == 0L) 0 else look.accent2); draft = null }, none = true, onDrag = { draft = look.copy(accent = it) })
            if (look.accent != 0L) ColourField("Fades into", look.accent2, { look = look.copy(accent2 = it); draft = null }, Modifier.padding(top = 10.dp), none = true, onDrag = { draft = look.copy(accent2 = it) })
        }
    }
    Group("banner") {
        Column {
            Gallery(BannerScene.entries, { it.label }, look.banner, { it.key }, { look = look.copy(banner = it) }) { scene -> BannerSample(id, name, avatar, banner, look.copy(banner = scene.key, effect = ProfileEffect.NONE)) }
            Gallery(Pattern.entries, { it.label }, look.banner, { if (it == Pattern.TILES) "" else it.key }, { look = look.copy(banner = it) }) { p -> BannerSample(id, name, avatar, null, look.copy(banner = p.key, effect = ProfileEffect.NONE)) }
            Text(if (banner == null) "The first ones reach out of the banner, over the top of your profile." else "The first ones move over your own banner. A pattern shows once you remove it.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
    }
    Group("frame") {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PictureFrame.entries.forEach { f ->
                Tile(if (f == PictureFrame.ESSENCE) "Blue essence" else f.label(), look.frame == f, { look = look.copy(frame = f) }, size = DpSize(76.dp, 76.dp), what = "Frame") {
                    ProfilePicture(name.ifBlank { "?" }, avatar, look = look.copy(frame = f), size = 40.dp)
                }
            }
        }
    }
    Group("effect") {
        Gallery(ProfileEffect.entries, { it.label() }, look.effect.name, { it.name }, { n -> look = look.copy(effect = ProfileEffect.valueOf(n)) }) { e -> BannerSample(id, name, avatar, banner, look.copy(effect = e)) }
    }
    Note("Your profile goes to your contacts, end-to-end encrypted. Servers you're on get it too, except the banner.")
    Spacer(Modifier.height(16.dp))
    FetchButton("Save", { vm.saveProfile(name, about, IdentityRepository.Pictures(avatar, banner, motion), look) }, Modifier.fillMaxWidth(), enabled = name.isNotBlank())
}

/** All ranks there are, those that somebody with a longest run of [most] can wear and those they can't yet. */
@Composable
private fun Ranks(most: Int, chosen: Int, onPick: (Int) -> Unit) {
    val c = Fetch.colors
    val mine = Rank.of(most, chosen)
    val best = Rank.earned(most).lastOrNull()
    var asked by remember { mutableStateOf<Rank?>(null) }
    val at = rememberLazyListState()
    // The days are known a moment after the page.
    LaunchedEffect(most) { mine?.let { at.scrollToItem(it.ordinal) } }
    LazyRow(state = at, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)) {
        item { Tile("None", chosen == Rank.HIDDEN, { onPick(Rank.HIDDEN); asked = null }, size = DpSize(84.dp, 84.dp), what = "Rank") { Icon(FetchIcons.Close, null, tint = c.icon, modifier = Modifier.size(18.dp)) } }
        items(Rank.entries) { r ->
            val has = r.days <= most
            Tile("${r.days} days", r == mine, { asked = r; if (has) onPick(if (r == best) Rank.HIGHEST else r.days) }, size = DpSize(84.dp, 84.dp), what = "Rank") { InSight { RankMedal(r, size = 72.dp, lit = has) } }
        }
    }
    val about = asked ?: mine
    Text(
        when {
            about == null -> if (best == null) "Your first rank comes with a streak of ${Rank.entries.first().days} days." else "Your profile shows no rank."
            about.days <= most -> "${about.label}. ${about.line}" + if (about == best) " The next one takes its place by itself." else ""
            about.secret -> "A secret, until your streak is ${about.days} days long."
            else -> "${about.label}. Yours after ${about.days} days in a row."
        },
        style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

/** Large moving samples in a row. Only those in sight are drawn. */
@Composable
private fun <T> Gallery(all: List<T>, label: (T) -> String, chosen: String, key: (T) -> String, onPick: (String) -> Unit, sample: @Composable BoxScope.(T) -> Unit) {
    val at = rememberLazyListState(all.indexOfFirst { key(it) == chosen }.coerceAtLeast(0))
    LazyRow(state = at, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        items(all) { x -> Tile(label(x), key(x) == chosen, { onPick(key(x)) }, size = DpSize(168.dp, 118.dp), what = "Banner") { InSight(Modifier.matchParentSize(), pace = 66) { sample(x) } } }
    }
}

/** The top of a profile, small, as it will look: a scene fills it to the upper edge. */
@Composable
private fun BoxScope.BannerSample(id: String, name: String, picture: ByteArray?, photo: ByteArray?, look: ProfileLook) {
    val small = LocalDensity.current.let { Density(it.density * 0.42f, it.fontScale) }
    CompositionLocalProvider(LocalDensity provides small, LocalOpenSides provides false) {
        SpillHost(Modifier.requiredSize(400.dp, 281.dp)) {
            Box(Modifier.padding(top = if (BannerScene.of(look.banner) != null) 44.dp else 0.dp).fillMaxSize().spills()) { ProfileHeader(id, name.ifBlank { "?" }, picture, banner = photo, look = look) }
        }
    }
}

// ─────────────────────────── appearance ───────────────────────────

@Composable
internal fun AppearancePage(vm: SettingsViewModel, draft: MutableState<Pair<Long, Long>?>) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val c = Fetch.colors
    val edge = Modifier.padding(horizontal = 16.dp)
    LaunchedEffect(s.accent, s.accent2) { if (draft.value == s.accent to s.accent2) draft.value = null }
    Column(Modifier.wide().plate().padding(horizontal = if (plated()) 10.dp else 16.dp).padding(top = if (plated()) 10.dp else 0.dp, bottom = 12.dp)) {
        // On the way only the sample above changes colour. The whole app follows once, when the finger lets go.
        ColourField("Accent", s.accent, { v -> draft.value = v to s.accent2; vm.update { it.copy(accent = v) } }, onDrag = { draft.value = it to s.accent2 })
        ColourField("Fades into", s.accent2, { v -> draft.value = s.accent to v; vm.update { it.copy(accent2 = v) } }, Modifier.padding(top = 10.dp), none = true, onDrag = { draft.value = s.accent to it })
    }
    Group("backdrop") {
        Row(Modifier.horizontalScroll(rememberScrollState()).then(edge).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            (Preset.entries.filter { it.alive } + Preset.NONE).forEach { p ->
                val now = Preset.entries.firstOrNull { it.alive && it.key == s.scene } ?: Preset.NONE
                BackdropTile(p, now == p, { vm.update { it.copy(scene = p.key) } }, tint = if (s.sceneTinted) c.accent else null)
            }
        }
        if (s.scene != Preset.NONE.key) {
            Percent("Strength", s.sceneStrength, AppSettings.SCENE_STRENGTHS, { "$it %" }) { v -> vm.update { it.copy(sceneStrength = v) } }
            Percent("Speed", s.sceneSpeed, AppSettings.SCENE_SPEEDS, { if (it == 0) "still" else "$it %" }) { v -> vm.update { it.copy(sceneSpeed = v) } }
            Percent("Behind text", s.plate, AppSettings.PLATES, { "$it %" }) { v -> vm.update { it.copy(plate = v) } }
            Choices(listOf(false, true), s.sceneTinted, { if (it) "In your accent" else "In its own colours" }, { v -> vm.update { it.copy(sceneTinted = v) } }, edge)
        }
    }
    Group("tone") { Choices(Tone.entries, s.tone, { it.label() }, { t -> vm.update { it.copy(tone = t) } }, edge) }
    Group("text") { Percent("Size", s.textScale, AppSettings.TEXT_SCALES, { "$it %" }) { v -> vm.update { it.copy(textScale = v) } } }
    Group("bubbles") {
        Choices(BubbleStyle.entries, s.bubbleStyle, { it.label() }, { b -> vm.update { it.copy(bubbleStyle = b) } }, edge)
        Choices(Spacing.entries, s.density, { it.label() }, { d -> vm.update { it.copy(density = d) } }, edge)
    }
    Group("behind chats") {
        Row(Modifier.horizontalScroll(rememberScrollState()).then(edge).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            (listOf<Preset?>(null) + Preset.entries).forEach { p ->
                val v = p?.let { "preset:${it.key}" }
                BackdropTile(p, s.globalChatBackground == v, { vm.update { it.copy(globalChatBackground = v) } }, usual = "Backdrop")
            }
        }
        Text("Each chat can have its own, also a photo of yours, from the chat's menu.", style = Fetch.type.small, color = c.textMuted, modifier = edge)
    }
    Group("effects") {
        Toggle("Server looks", "Rooms wear their server's colours and background", s.serverLooks, { v -> vm.update { it.copy(serverLooks = v) } })
        Toggle("Moving profiles", "GIF pictures, frames, banners and effects", s.motion, { v -> vm.update { it.copy(motion = v) } })
        Toggle("Reaction animations", "Fire burns the message, a skull drops on it, every emoji does something else", s.reactionScenes, { v -> vm.update { it.copy(reactionScenes = v) } })
        Toggle("Film grain", "A faint texture over black", s.grain, { v -> vm.update { it.copy(grain = v) } })
        Toggle("CRT scanlines", "Subtle tube lines over the whole app", s.crtEffect, { v -> vm.update { it.copy(crtEffect = v) } })
    }
    Icons()
    ShareLook(vm, s)
}

/** A slider in steps of five. It moves with the finger and is only saved when the step changes. */
@Composable
internal fun Percent(label: String, value: Int, range: IntRange, say: (Int) -> String, onChange: (Int) -> Unit) {
    val c = Fetch.colors
    val now by rememberUpdatedState(value)
    val first = range.first; val wide = (range.last - range.first).toFloat()
    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Slide(label, (value - first) / wide, Brush.linearGradient(listOf(c.surfaceHighest, c.strokeStrong)), c.text, labelWidth = 84.dp) { v ->
                val next = ((first + v * wide) / 5 + 0.5f).toInt() * 5
                if (next != now) onChange(next)
            }
        }
        Text(say(value), style = Fetch.type.meta, color = c.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.width(48.dp))
    }
}

@Composable
private fun ShareLook(vm: SettingsViewModel, s: AppSettings) {
    val c = Fetch.colors
    val clipboard = LocalClipboardManager.current
    val mine = LookCode.of(s).write()
    var pasted by rememberSaveable { mutableStateOf("") }
    val found = LookCode.read(pasted)
    Group("share your look") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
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
    Note("Colours, tone, bubbles, the backdrop and drawn backgrounds. Photos are never part of it. In a chat, send it with plus, then My look.")
}

/** A scrap of the app that shows every choice on the page as it is made: a row of the list, then a chat. */
@Composable
internal fun Sample(vm: SettingsViewModel, draft: State<Pair<Long, Long>?>) {
    val now = draft.value ?: return Sample(vm)
    AccentScope(now.first, now.second) { Sample(vm) }
}

@Composable
private fun Sample(vm: SettingsViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val c = Fetch.colors
    val minimal = s.bubbleStyle == BubbleStyle.MINIMAL
    val r = when (s.bubbleStyle) { BubbleStyle.ROUNDED -> 18.dp; BubbleStyle.SHARP -> 4.dp; BubbleStyle.MINIMAL -> 10.dp }
    Column(Modifier.fillMaxWidth().testTag("look_sample")) {
        Box(Modifier.fillMaxWidth().scenery()) {
            Row(Modifier.plate().padding(horizontal = 16.dp, vertical = if (s.density == Spacing.COMPACT) 7.dp else 11.dp), verticalAlignment = Alignment.CenterVertically) {
                ProfilePicture("Mia", null, size = 34.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Mia", style = Fetch.type.bodyStrong, color = c.text)
                    Text("Did you change something?", style = Fetch.type.small, color = c.textSecondary)
                }
                Text("1", style = Fetch.type.meta, color = c.onAccent, modifier = Modifier.background(blend(c.accent, c.accent2), RoundedCornerShape(9.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
            }
        }
        Hairline()
        Box(Modifier.fillMaxWidth().height(104.dp)) {
            ChatBackground(s.globalChatBackground)
            Column(Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(if (s.density == Spacing.COMPACT) 4.dp else 8.dp)) {
                Text("Did you change something?", style = Fetch.type.body, color = c.text, modifier = Modifier.background(c.surfaceHigh, RoundedCornerShape(r)).border(0.5.dp, c.stroke, RoundedCornerShape(r)).padding(horizontal = 12.dp, vertical = 7.dp))
                Text(
                    "Maybe. Do you like it?", style = Fetch.type.body, color = if (minimal) c.text else c.onAccent,
                    modifier = Modifier.align(Alignment.End).background(if (minimal) blend(c.surfaceHighest, null) else blend(c.accent, c.accent2), RoundedCornerShape(r)).padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
        Hairline()
    }
}
