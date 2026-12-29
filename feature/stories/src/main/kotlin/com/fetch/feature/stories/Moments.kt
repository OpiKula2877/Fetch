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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.fetch.core.designsystem.Flame
import com.fetch.core.designsystem.RankMedal
import com.fetch.core.designsystem.RankText
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ripple
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import com.fetch.core.data.engine.MessagingEngine
import androidx.compose.runtime.LaunchedEffect
import com.fetch.core.protocol.StreakW
import com.fetch.core.protocol.Streaks
import com.fetch.feature.conversation.decodeUpright
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZonedDateTime

/** One photo a day from everybody, how many days in a row, and the wheel for a day that was missed. */
@Composable
internal fun MomentsScreen(all: Moments, vm: StoriesViewModel, onAdd: () -> Unit, onOpen: (MomentFriend) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    val time by produceState(vm.time()) { while (true) { value = vm.time(); delay(1_000 - value % 1_000) } }
    val here = Instant.ofEpochMilli(time).atZone(Streaks.ZONE)
    val today = here.toLocalDate().toEpochDay()
    var deleting by remember { mutableStateOf<Story?>(null) }
    var over by remember { mutableStateOf(false) }
    var archive by remember { mutableStateOf(false) }

    // While the wheel turns the days are already decided. They are shown once it stands still.
    var bet by remember { mutableStateOf<Bet?>(null) }
    val settled = bet.let { it == null || it.still || it.problem != null }
    val run = if (settled) all.mine.run else bet?.run
    val phase = Streaks.phase(run, today, here.hour)
    val photo = all.mine.ring.stories.lastOrNull()

    // Whoever is here needs no reminder.
    LaunchedEffect(Unit) { vm.readAbout(MessagingEngine.MOMENTS) }
    WholeScreen(onDismiss) {
        Column(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().testTag("moments"), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(FetchIcons.Back, "Back from photos of the day", onDismiss, tint = c.text)
                Column(Modifier.padding(start = 4.dp).weight(1f)) {
                    Text("Photos of the day", style = Fetch.type.title, color = c.text)
                    Text("One a day, until midnight", style = Fetch.type.meta, color = c.textMuted)
                }
                IconBtn(FetchIcons.Calendar, "Archive", { archive = true }, tint = c.text)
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
                SectionLabel("friends")
                if (all.friends.isEmpty()) Text("Your contacts show up here with their streaks.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(vertical = 4.dp))
                else Column { all.friends.forEach { f -> Friend(f, Streaks.current(f.run, today, here.hour)) { onOpen(f) } } }
                Spacer(Modifier.height(12.dp))
            }
        }
        deleting?.let { s ->
            ConfirmDialog("Delete today's photo?", "It disappears for everybody and from your archive, and today doesn't count for your streak unless you add another one before midnight.", "Delete", destructive = true, onConfirm = { deleting = null; vm.drop(s.id) }, onDismiss = { deleting = null })
        }
        if (archive) ArchiveScreen(vm) { archive = false }
        if (over) ConfirmDialog("Start over?", "The wheel can still save your streak of ${run?.count ?: 0}. With a photo now it ends, and a new one starts at 1.", "Start over", destructive = true, onConfirm = { over = false; onAdd() }, onDismiss = { over = false })
    }
}

/** A bet on the days [run]. [won] is null until the answer is there, and [still] once the wheel has stopped. */
internal data class Bet(val run: StreakW, val red: Boolean, val won: Boolean? = null, val still: Boolean = false, val problem: String? = null)

private fun ZonedDateTime.until(end: java.time.LocalDateTime): Long = end.atZone(zone).toInstant().toEpochMilli() - toInstant().toEpochMilli()

private fun days(n: Int) = if (n == 1) "1 day" else "$n days"
private fun facts(s: StreakW?) = "best ${s?.most ?: 0} · seen ${s?.seen ?: 0}"

@Composable
internal fun Photo(s: Story, vm: StoriesViewModel, modifier: Modifier, side: Int = 960) {
    val small = remember(s.id) { s.small?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() } }
    // The small one came with the story. It is blurred at this size, so the real one takes its place.
    val real by produceState<ImageBitmap?>(null, s.id) {
        value = vm.picture(s.id)?.let { f -> withContext(Dispatchers.IO) { runCatching { decodeUpright(f.readBytes(), side) }.getOrNull() } }?.asImageBitmap()
    }
    (real ?: small)?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}

/** A photo 92 dp wide. */
private val PHOTO_HIGH = 164.dp

@Composable
private fun Mine(me: MomentFriend, vm: StoriesViewModel, run: StreakW?, photo: Story?, phase: Streaks.Phase, left: Long, now: Int, onOpen: () -> Unit, onAdd: () -> Unit, onDelete: () -> Unit, adding: Boolean) {
    val c = Fetch.colors
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.surface).border(0.5.dp, c.hairline, shape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier.size(92.dp, PHOTO_HIGH).clip(RoundedCornerShape(12.dp)).background(c.surfaceHigh).border(0.5.dp, c.stroke, RoundedCornerShape(12.dp))
                    .clickable(enabled = photo != null || adding, role = Role.Button, onClickLabel = if (photo != null) "Open your photo" else "Add today's photo") { if (photo != null) onOpen() else onAdd() },
                contentAlignment = Alignment.Center,
            ) { if (photo != null) Photo(photo, vm, Modifier.fillMaxSize()) else Icon(FetchIcons.Camera, null, tint = c.icon, modifier = Modifier.size(20.dp)) }
            // What there is to say above, the time and what to do about it below, level with the photo's end.
            Column(Modifier.weight(1f).heightIn(min = PHOTO_HIGH), verticalArrangement = Arrangement.SpaceBetween) {
                Text(if (photo != null) "Today's photo is up" else "No photo today yet", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(top = 2.dp))
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(digits(left), style = Fetch.type.mono, color = c.textSecondary)
                            Text(
                                when { photo != null -> "for friends to see it"; phase == Streaks.Phase.OPEN && now > 0 -> "until your streak ends"; else -> "left today" },
                                style = Fetch.type.meta, color = c.textMuted,
                            )
                        }
                        if (photo != null) {
                            Act(FetchIcons.Camera, "Take another photo instead", c.text, c.surfaceHighest, onAdd)
                            Act(FetchIcons.Trash, "Delete today's photo", c.danger, c.danger.copy(alpha = 0.13f), onDelete)
                        }
                    }
                    if (photo == null) FetchButton("Take a photo", onAdd, Modifier.fillMaxWidth(), icon = FetchIcons.Camera, enabled = adding)
                }
            }
        }
        StreakFigures(now, run?.most ?: 0, run?.seen ?: 0, Modifier.padding(horizontal = 4.dp), me.rank)
    }
}

/** A square button that is a sign instead of a word. It gives way a little under the finger. */
@Composable
private fun Act(icon: ImageVector, label: String, tint: Color, ground: Color, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Box(
        Modifier.pressed(touch).size(44.dp).clip(RoundedCornerShape(14.dp)).background(ground).clickable(touch, ripple(), role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = tint, modifier = Modifier.size(19.dp)) }
}

@Composable
private fun Modifier.pressed(touch: MutableInteractionSource): Modifier {
    val down by touch.collectIsPressedAsState()
    val by by animateFloatAsState(if (down) 0.93f else 1f, spring(dampingRatio = 0.55f, stiffness = 700f), label = "press")
    return graphicsLayer { scaleX = by; scaleY = by }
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
    val shape = RoundedCornerShape(14.dp)
    val touch = remember { MutableInteractionSource() }
    Box(modifier.pressed(touch).height(44.dp).clip(shape).background(Brush.verticalGradient(listOf(lerp(colour, Color.White, 0.12f), colour))).clickable(touch, ripple(), role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(name, style = Fetch.type.bodyStrong, color = Color.White)
    }
}

/** Somebody with their streak. A ring around the picture means there is a photo to open, and it turns grey once we have seen it. */
@Composable
private fun Friend(f: MomentFriend, now: Int, onClick: () -> Unit) {
    val c = Fetch.colors
    val photo = f.ring.stories.lastOrNull()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = photo != null, role = Role.Button, onClickLabel = "Open the photo of ${f.ring.name}", onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(50.dp).halo(if (photo != null) listOf(f.ring.fresh) else emptyList()), contentAlignment = Alignment.Center) { Avatar(f.ring.name, f.ring.avatar, size = 41.dp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(f.ring.name, style = Fetch.type.body, color = if (photo != null) c.text else c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                f.rank?.let { RankMedal(it, size = 18.dp) }
            }
            Text(
                when { photo != null -> "${whenMade(photo)} · ${facts(f.run)}"; f.run != null -> "No photo yet · ${facts(f.run)}"; else -> "No streak yet" },
                style = Fetch.type.meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (now > 0) Row(Modifier.padding(start = 12.dp).semantics(mergeDescendants = true) { contentDescription = "Streak of ${days(now)}" }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            // Grey until there is a photo today.
            val tint = if (photo != null) c.calling.first() else c.textMuted
            Flame(now, tint, 14.dp, lit = photo != null)
            RankText("$now", f.rank.takeIf { photo != null }, Fetch.type.bodyStrong, plain = tint)
        }
        Spacer(Modifier.width(4.dp))
    }
}
