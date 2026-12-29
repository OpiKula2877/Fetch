package com.fetch.windows

import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.model.ProfileEffect
import com.fetch.core.model.ProfileLook
import com.fetch.core.model.Rank
import com.fetch.core.designsystem.Flame
import com.fetch.core.designsystem.RankMedal
import com.fetch.core.designsystem.RankText
import com.fetch.core.designsystem.FetchTopBar
import com.fetch.core.designsystem.spills
import com.fetch.core.designsystem.SpillHost
import com.fetch.core.designsystem.Pattern
import com.fetch.core.designsystem.ProfileHeader
import com.fetch.core.designsystem.BannerScene
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchTheme
import com.fetch.core.designsystem.Preset
import com.fetch.core.designsystem.SceneHost
import com.fetch.core.designsystem.scenery
import com.fetch.core.model.ConversationType
import com.fetch.feature.conversation.Glance
import com.fetch.feature.conversation.ShareSheet
import com.fetch.feature.conversation.Shared
import com.fetch.feature.conversation.Target
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.flowOf
import java.io.File
import kotlin.system.exitProcess

/** Draws the app's decorations next to each other into one picture, to look at them. Run by hand. */
object ArtSheet {
    @JvmStatic fun main(args: Array<String>) {
        when (args[0]) {
            "scenes" -> draw("scenes", 6 * 370 + 10, 780) { Row(Modifier.padding(10.dp), Arrangement.spacedBy(10.dp)) { Preset.entries.filter { it.alive }.forEach { Scene(it, 360, 760) } } }
            "scene" -> draw("scene", 1400, 800) { Scene(Preset.entries.first { it.key == args[1] }, 1400, 800) }
        }
        if (args[0] == "banners") draw("banners", 5 * 400, 2 * 440) { FlowRow { BannerScene.entries.filter { args.size < 2 || it.key in args.drop(1) }.forEach { Head(it.label, ProfileLook(banner = it.key)) } } }
        if (args[0] == "menus") menus()
        if (args[0] == "ranks") ranks()
        if (args[0] == "share") share()
        if (args[0] == "reactions") reactions(args.drop(1))
        if (args[0] == "patterns") draw("patterns", 5 * 400, 3 * 440) { FlowRow {
            Pattern.entries.forEach { Head(it.label, ProfileLook(0xFF8AB4FF, 0xFFFF7AA8, banner = it.key)) }
            ProfileEffect.entries.drop(1).forEach { Head(it.name.lowercase(), ProfileLook(0xFFFFB547, 0xFFFF5C5C, effect = it)) }
            Head("Own colours", ProfileLook(0xFF5CE1E6, 0xFFB69CFF, banner = "devil"))
        } }
        exitProcess(0)
    }

    @Composable
    private fun Scene(p: Preset, w: Int, h: Int) = SceneHost(p.key, 100, 100, false, 85, running = false, Modifier.size(w.dp, h.dp)) {
        Box(Modifier.fillMaxSize().scenery()) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(14.dp)) {
                Text("FETCH", style = Fetch.type.wordmark, color = Fetch.colors.text)
                listOf("Mia" to "jdeme na to?", "Bruno" to "Missed call", "Crew" to "Ada: haha").forEach { (a, b) -> Column { Text(a, style = Fetch.type.bodyStrong, color = Fetch.colors.text); Text(b, style = Fetch.type.small, color = Fetch.colors.textSecondary) } }
            }
        }
    }

    /** A profile's top as a page shows it, on top of the app's background. */
    @Composable
    private fun Head(name: String, look: ProfileLook, rank: Rank? = null) = SceneHost("space", 100, 100, false, 85, running = false, Modifier.size(400.dp, 440.dp)) {
        SpillHost(Modifier.padding(horizontal = 20.dp).fillMaxSize().scenery(quiet = true)) {
            Column { FetchTopBar(name, onBack = {}); Column(Modifier.spills().fillMaxSize().verticalScroll(rememberScrollState())) { ProfileHeader("ada$name", name, null, look = look, line = "last seen just now", about = "kafe, kód a noční tramvaje", rank = rank) } }
        }
    }

    /** Every rank large, small and in numbers, those that aren't there yet, and a flame for each kind of day. */
    private fun ranks() {
        val c = androidx.compose.ui.graphics.Color(0xFF0D0D0D)
        draw("ranks", 7 * 170, 640) { Column(Modifier.background(c).fillMaxSize().padding(8.dp)) {
            FlowRow { Rank.entries.forEach { r -> Column(Modifier.size(166.dp, 236.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                RankMedal(r, size = 140.dp); RankText(r.label, r, Fetch.type.title)
                Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp), androidx.compose.ui.Alignment.CenterVertically) { RankMedal(r, size = 18.dp); RankMedal(r, size = 38.dp); RankText("${r.days}", r, Fetch.type.title) }
            } } }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Rank.entries.forEach { RankMedal(it, size = 72.dp, lit = false) } }
            Row(Modifier.padding(20.dp), Arrangement.spacedBy(40.dp)) { listOf(0, 4, 5, 10).forEach { Flame(it, Fetch.colors.accent, 15.dp) }; listOf(4, 5, 10).forEach { Flame(it, Fetch.colors.accent, 40.dp) } }
        } }
        draw("figures", 3 * 400, 560) { FlowRow { listOf(3 to 3, 5 to 20, 10 to 69, 100 to 100, 420 to 500, 666 to 666, 1000 to 1000).forEach { (now, most) ->
            Column(Modifier.size(380.dp, 90.dp).padding(16.dp)) { com.fetch.core.designsystem.StreakFigures(now, most, 7, rank = Rank.of(most, 0)) }
        } } }
        draw("rankhead", 3 * 400, 440) { Row { listOf(20, 420, 666).forEach { Head("Ada", ProfileLook(banner = if (it == 666) "devil" else ""), Rank.of(it, 0)) } } }
    }

    /** Choosing who gets what another app shared: a film for somebody picked before, photos for nobody yet, and a link. */
    private fun share() {
        fun chat(id: String, name: String, type: ConversationType = ConversationType.DIRECT, place: String? = null) = Target(id, name, place, null, type)
        val all = listOf(chat("dm:b", "Bruno"), chat("g", "Víkend na chatě", ConversationType.GROUP), chat("dm:m", "Mia"), chat("dm:a", "Ada Nováková s hodně dlouhým jménem"), chat("saved", "Saved messages", ConversationType.SELF), chat("srv:1:2", "general", ConversationType.ROOM, "Crew"))
        val photos = File("windows/build/shots").listFiles().orEmpty().filter { it.name in setOf("1-home.png", "2-chat.png", "5-server.png") }.map(Uri::fromFile)
        val film = Glance("VID_20261227_184512.mp4", 48_300_000, "video/mp4", null)
        listOf(
            "share_film" to Shared(emptyList(), listOf(Uri.fromFile(File("film.mp4"))), "", "dm:a"),
            "share_photos" to Shared(photos, emptyList(), ""),
            "share_link" to Shared(emptyList(), emptyList(), "https://example.com/neco-zajimaveho"),
        ).forEach { (name, what) -> draw(name, 400, 760, 900) {
            CompositionLocalProvider(LocalContext provides Context(File("windows/build/shots"))) { ShareSheet(what, flowOf(all), { film }, { _, _ -> }, {}) }
        } }
    }

    /** What each reaction does, moment by moment: a row of ten for every one. */
    private fun reactions(which: List<String>) = (which.ifEmpty { listOf("😂", "🔥", "❤️", "👍", "😮", "😢", "👀", "💀", "🍕") }).forEachIndexed { n, g ->
        val times = when (g) { "🔥" -> listOf(200, 500, 800, 1300, 2000, 2700, 3400, 4100, 4800, 5700); "😢" -> listOf(200, 600, 1100, 1700, 2300, 2800, 3000, 3200, 3700, 4500); else -> List(10) { 150 + it * 390 } }
        draw("react_$n", 10 * 250, 420) {
            androidx.compose.foundation.layout.Row { times.forEach { ms ->
                var now = 0L
                val b = androidx.compose.runtime.remember { com.fetch.feature.conversation.Bursts { now } }
                var place = androidx.compose.ui.geometry.Rect.Zero
                Box(Modifier.size(246.dp, 420.dp).padding(end = 4.dp).background(androidx.compose.ui.graphics.Color(0xFF101013))) {
                    Text("tak kdy dorazíš?", style = Fetch.type.body, color = Fetch.colors.text, modifier = Modifier.padding(start = 14.dp, top = 250.dp).onGloballyPositioned { place = it.boundsInRoot() }.background(androidx.compose.ui.graphics.Color(0xFF232328), androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 10.dp))
                    androidx.compose.runtime.LaunchedEffect(Unit) { b.react(g, "m") { place }; now = ms.toLong() }
                    com.fetch.feature.conversation.BurstLayer(b, Modifier.fillMaxSize())
                }
            } }
        }
    }

    /** Every way the call's button unfolds, moment by moment. */
    private fun menus() = kotlinx.coroutines.runBlocking {
        val open = androidx.compose.runtime.mutableStateOf(false)
        val scene = ImageComposeScene(640, 1200, Density(1.5f), coroutineContext) { FetchTheme { Column(Modifier.fillMaxSize().background(Fetch.colors.bg)) {
            com.fetch.core.model.Unfold.entries.forEach { u ->
                Box(Modifier.padding(start = 10.dp, end = 10.dp, top = 80.dp)) { com.fetch.core.designsystem.BurstMenu(listOf("Mute", "Camera", "Share", "Sounds", "End").mapIndexed { i, l ->
                    com.fetch.core.designsystem.MenuItem(listOf(FetchIcons.Mic, FetchIcons.Video, FetchIcons.ScreenShare, FetchIcons.Music, FetchIcons.HangUp)[i], l, on = i == 1, ends = i == 4, voice = i == 0) {}
                }, open.value, {}, com.fetch.core.model.CallSide.MIDDLE, u, muted = true, sharing = true) }
            }
        } } }
        var t = 0L
        suspend fun frame(name: String?) { kotlinx.coroutines.yield(); val p = scene.render(t * 1_000_000); t += 20; if (name != null) File("windows/build/shots/$name.png").writeBytes(p.encodeToData()!!.bytes) }
        repeat(4) { frame(if (it == 3) "menu0" else null) }
        open.value = true
        for (i in 1..45) frame(if (i % 5 == 0) "menu${i / 5}" else null)
        scene.close()
    }

    fun draw(name: String, w: Int, h: Int, /** For what loads on its own, in ms. */ wait: Long = 0, content: @Composable () -> Unit) = kotlinx.coroutines.runBlocking {
        // On this thread only: what waits in the scene must not wake up on another one while it draws.
        val scene = ImageComposeScene(w * 3 / 2, h * 3 / 2, Density(1.5f), coroutineContext) { FetchTheme { Box(Modifier.fillMaxSize().background(Fetch.colors.bg)) { content() } } }
        repeat(3) { scene.render(it * 16_000_000L) }
        if (wait > 0) repeat(6) { kotlinx.coroutines.delay(wait / 6); scene.render(50_000_000L * (it + 1)) }
        val began = System.nanoTime()
        val picture = scene.render(if (wait > 0) 600_000_000L else 100_000_000L)
        println("$name in ${(System.nanoTime() - began) / 1_000_000} ms")
        File("windows/build/shots/$name.png").apply { parentFile.mkdirs() }.writeBytes(picture.encodeToData()!!.bytes)
        scene.close()
    }
}
