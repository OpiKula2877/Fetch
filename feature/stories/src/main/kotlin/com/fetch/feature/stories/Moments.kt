package com.fetch.feature.stories

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fetch.core.data.MomentFriend
import com.fetch.core.data.Moments
import com.fetch.core.data.Story
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.SectionLabel
import com.fetch.core.designsystem.StreakFigures
import com.fetch.core.designsystem.WholeScreen
import com.fetch.core.designsystem.digits
import com.fetch.core.protocol.StreakW
import com.fetch.core.protocol.Streaks
import com.fetch.feature.conversation.decodeUpright
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** One photo a day from everybody, how many days in a row, and the wheel for a day that was missed. */
@Composable
internal fun MomentsScreen(all: Moments, vm: StoriesViewModel, onAdd: () -> Unit, onOpen: (MomentFriend) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    val time by produceState(vm.time()) { while (true) { value = vm.time(); delay(1_000 - value % 1_000) } }
    val here = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
    val today = here.toLocalDate().toEpochDay()
    var deleting by remember { mutableStateOf<Story?>(null) }
    var over by remember { mutableStateOf(false) }

    // While the wheel turns the days are already decided. They are shown once it stands still.
    var bet by remember { mutableStateOf<Bet?>(null) }
    val settled = bet.let { it == null || it.still || it.problem != null }
    val run = if (settled) all.mine.run else bet?.run
    val phase = Streaks.phase(run, today, here.hour)
    val photo = all.mine.ring.stories.lastOrNull { it.day == today }

    WholeScreen(onDismiss) {
        Column(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().testTag("moments"), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(FetchIcons.Back, "Back from photos of the day", onDismiss, tint = c.text)
                Column(Modifier.padding(start = 4.dp)) {
                    Text("Photos of the day", style = Fetch.type.title, color = c.text)
                    Text("One a day, for 24 hours", style = Fetch.type.meta, color = c.textMuted)
                }
            }
            Column(Modifier.weight(1f).widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                (bet?.run ?: run?.takeIf { phase == Streaks.Phase.RESCUE })?.let { risked -> Rescue(
                    risked, bet, here.until(here.toLocalDate().atTime(Streaks.RESCUE_UNTIL, 0)),
                    onBet = { red ->
                        bet = Bet(risked, red)
                        scope.launch {
                            bet = try { val won = vm.spin(red); Bet(risked, red, won) } catch (e: CancellationException) { throw e } catch (e: Exception) { Bet(risked, red, problem = e.message ?: "That didn't work") }
                        }
                    },
                    onStill = { bet = bet?.copy(still = true) }, onClose = { bet = null },
                ) }
                Mine(
                    all.mine, vm, run, photo, phase, here.until(here.toLocalDate().plusDays(1).atStartOfDay()), Streaks.current(run, today, here.hour),
                    onOpen = { onOpen(all.mine) },
                    onAdd = { if (phase == Streaks.Phase.RESCUE) over = true else onAdd() }, onDelete = { deleting = photo }, adding = settled,
                )
                val (up, waiting) = all.friends.partition { it.ring.stories.isNotEmpty() }
                if (up.isNotEmpty()) SectionLabel("friends")
                up.chunked(2).forEach { two ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        two.forEach { f -> Card(f, vm, Streaks.current(f.run, today, here.hour), Modifier.weight(1f)) { onOpen(f) } }
                        if (two.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (waiting.isNotEmpty()) SectionLabel("nothing yet")
                waiting.forEach { f -> Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(f.ring.name, f.ring.avatar, size = 34.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.ring.name, style = Fetch.type.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(facts(f.run), style = Fetch.type.meta, color = c.textMuted)
                    }
                    Flame(Streaks.current(f.run, today, here.hour), c.textSecondary)
                } }
                if (all.friends.isEmpty()) Text("Photos of friends show up here. They need Fetch 1.3.3 or newer.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(vertical = 12.dp))
                Spacer(Modifier.height(12.dp))
            }
        }
        deleting?.let { s ->
            ConfirmDialog("Delete today's photo?", "It disappears for everybody, and today doesn't count for your streak unless you add another one before midnight.", "Delete", destructive = true, onConfirm = { deleting = null; vm.drop(s.id) }, onDismiss = { deleting = null })
        }
        if (over) ConfirmDialog("Start over?", "The wheel can still save your streak of ${run?.count ?: 0}. With a photo now it ends, and a new one starts at 1.", "Start over", destructive = true, onConfirm = { over = false; onAdd() }, onDismiss = { over = false })
    }
}

/** A bet on the days [run]. [won] is null until the answer is there, and [still] once the wheel has stopped. */
internal data class Bet(val run: StreakW, val red: Boolean, val won: Boolean? = null, val still: Boolean = false, val problem: String? = null)

private fun ZonedDateTime.until(end: java.time.LocalDateTime): Long = end.atZone(zone).toInstant().toEpochMilli() - toInstant().toEpochMilli()

private fun days(n: Int) = if (n == 1) "1 day" else "$n days"
private fun facts(s: StreakW?) = "best ${s?.most ?: 0} · seen ${s?.seen ?: 0}"

@Composable
private fun Flame(n: Int, tint: Color) = Row(Modifier.semantics(mergeDescendants = true) { contentDescription = "Streak of ${days(n)}" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    Icon(FetchIcons.Flame, null, tint = tint, modifier = Modifier.size(13.dp))
    Text("$n", style = Fetch.type.bodyStrong, color = tint)
}

@Composable
private fun Photo(s: Story, vm: StoriesViewModel, modifier: Modifier) {
    val small = remember(s.id) { s.small?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() } }
    // The small one came with the story. It is blurred at this size, so the real one takes its place.
    val real by produceState<ImageBitmap?>(null, s.id) {
        value = vm.picture(s.id)?.let { f -> withContext(Dispatchers.IO) { runCatching { decodeUpright(f.readBytes(), 960) }.getOrNull() } }?.asImageBitmap()
    }
    (real ?: small)?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}

@Composable
private fun Mine(me: MomentFriend, vm: StoriesViewModel, run: StreakW?, photo: Story?, phase: Streaks.Phase, left: Long, now: Int, onOpen: () -> Unit, onAdd: () -> Unit, onDelete: () -> Unit, adding: Boolean) {
    val c = Fetch.colors
    val shape = RoundedCornerShape(16.dp)
    val shown = photo ?: me.ring.stories.lastOrNull()
    Column(Modifier.fillMaxWidth().clip(shape).background(c.surface).border(0.5.dp, c.hairline, shape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier.width(92.dp).aspectRatio(9 / 16f).clip(RoundedCornerShape(12.dp)).background(c.surfaceHigh).border(0.5.dp, c.stroke, RoundedCornerShape(12.dp))
                    .clickable(enabled = shown != null || adding, role = Role.Button, onClickLabel = if (shown != null) "Open your photo" else "Add today's photo") { if (shown != null) onOpen() else onAdd() },
                contentAlignment = Alignment.Center,
            ) { if (shown != null) Photo(shown, vm, Modifier.fillMaxSize()) else Icon(FetchIcons.Camera, null, tint = c.icon, modifier = Modifier.size(20.dp)) }
            Column(Modifier.weight(1f)) {
                Text(if (photo != null) "Today's photo is up" else "No photo today yet", style = Fetch.type.title, color = c.text)
                Text(
                    when {
                        photo != null -> "Friends see it for ${left(photo.until)}"
                        phase == Streaks.Phase.OPEN && now > 0 -> "Your streak ends in ${digits(left)}"
                        else -> "${digits(left)} left today"
                    },
                    style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(top = 3.dp),
                )
                Spacer(Modifier.height(16.dp))
                if (photo == null) FetchButton("Add a photo", onAdd, Modifier.fillMaxWidth(), icon = FetchIcons.Camera, enabled = adding)
                else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FetchButton("Replace", onAdd, Modifier.weight(1f), secondary = true)
                    FetchButton("Delete", onDelete, Modifier.weight(1f), secondary = true)
                }
            }
        }
        StreakFigures(now, run?.most ?: 0, run?.seen ?: 0, Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
private fun Rescue(run: StreakW, bet: Bet?, left: Long, onBet: (Boolean) -> Unit, onStill: () -> Unit, onClose: () -> Unit) {
    val c = Fetch.colors
    val shape = RoundedCornerShape(16.dp)
    val landed = bet?.won?.let { if (it) bet.red else !bet.red }
    Row(Modifier.fillMaxWidth().clip(shape).background(c.surface).border(0.5.dp, c.strokeStrong, shape).padding(14.dp).testTag("rescue"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                when { bet?.problem != null -> "The wheel didn't turn"; bet?.still == true -> if (bet.won == true) "Your streak is saved" else "Your streak is over"; bet != null -> "You said ${if (bet.red) "red" else "black"}"; else -> "You missed yesterday" },
                style = Fetch.type.title, color = c.text,
            )
            Text(
                when {
                    bet?.problem != null -> bet.problem
                    bet?.still == true -> "${if (landed == true) "Red" else "Black"} it is. " + if (bet.won == true) "Add today's photo to keep it going." else "The next photo starts a new one."
                    bet != null -> "For your streak of ${days(run.count)}"
                    else -> "Guess the colour to save your streak of ${days(run.count)}. You have one try, for ${digits(left)}."
                },
                style = Fetch.type.small, color = c.textSecondary,
            )
            if (bet == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Colour("Red", WheelRed, Modifier.weight(1f)) { onBet(true) }
                Colour("Black", WheelBlack, Modifier.weight(1f)) { onBet(false) }
            } else if (bet.still || bet.problem != null) FetchButton("Close", onClose, secondary = true)
        }
        Wheel(bet != null && !bet.still && bet.problem == null, landed, onStill, Modifier.width(124.dp))
    }
}

@Composable
private fun Colour(name: String, colour: Color, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(modifier.height(42.dp).clip(shape).background(colour).border(0.5.dp, Fetch.colors.strokeStrong, shape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(name, style = Fetch.type.bodyStrong, color = Color.White)
    }
}

@Composable
private fun Card(f: MomentFriend, vm: StoriesViewModel, now: Int, modifier: Modifier, onClick: () -> Unit) {
    val c = Fetch.colors
    val shape = RoundedCornerShape(14.dp)
    val s = f.ring.stories.last()
    Box(modifier.aspectRatio(0.72f).clip(shape).background(c.surfaceHigh).border(if (f.ring.fresh) 1.5.dp else 0.5.dp, if (f.ring.fresh) c.accent else c.stroke, shape).clickable(role = Role.Button, onClickLabel = "Open the photo of ${f.ring.name}", onClick = onClick)) {
        Photo(s, vm, Modifier.fillMaxSize())
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f)))).padding(start = 10.dp, end = 10.dp, top = 28.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(f.ring.name, f.ring.avatar, size = 24.dp)
                Spacer(Modifier.width(8.dp))
                Text(f.ring.name, style = Fetch.type.bodyStrong, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Flame(now, Color.White)
            }
            Text("${age(s.at)} · ${facts(f.run)}", style = Fetch.type.meta, color = Color.White.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
        }
    }
}
