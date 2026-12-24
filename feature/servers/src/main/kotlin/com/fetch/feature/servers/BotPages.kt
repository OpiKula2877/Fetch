package com.fetch.feature.servers

import com.fetch.core.designsystem.plateEdge
import com.fetch.core.designsystem.plateAround
import com.fetch.core.designsystem.plated
import com.fetch.core.designsystem.plate
import com.fetch.core.designsystem.Section
import com.fetch.core.designsystem.ColourField
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.data.ServerView
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchSwitch
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.Panel
import com.fetch.core.designsystem.QUICK_REACTIONS
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.SectionLabel
import com.fetch.core.designsystem.SwitchRow
import com.fetch.core.designsystem.Time
import com.fetch.core.protocol.BotAction
import com.fetch.core.protocol.BotRuleW
import com.fetch.core.protocol.BotW
import com.fetch.core.protocol.Bots
import com.fetch.core.protocol.Denied
import com.fetch.core.protocol.Perm
import com.fetch.core.protocol.RoleW
import com.fetch.core.protocol.RoomKind
import com.fetch.core.protocol.ServerOp
import com.fetch.core.protocol.ServerRules
import com.fetch.core.protocol.ServerStateW
import com.fetch.core.protocol.Trigger
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Which rule to open: `<bot>/<rule>`, `<bot>/new`, or `new/<start>` for a bot that doesn't exist yet. */
internal fun ruleItem(bot: String, rule: String) = "$bot/$rule"

// ───────────────────────── all bots ─────────────────────────

@Composable
internal fun BotList(v: ServerView, s: ServerStateW, onOpen: (ServerPage, String?) -> Unit) {
    val now = remember(v) { System.currentTimeMillis() }
    if (v.bots.isEmpty()) {
        Section {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text("Bots do small jobs by rules you set: say something at a given time, greet people, keep words out, hand out roles.", style = Fetch.type.body, color = Fetch.colors.textSecondary)
                Spacer(Modifier.height(6.dp))
                Text("They run on the host's device. No outside service sees anything.", style = Fetch.type.small, color = Fetch.colors.textMuted)
            }
        }
    }
    if (v.bots.isNotEmpty()) SectionLabel("at work", Modifier.padding(top = 8.dp))
    v.bots.forEach { b ->
        val on = b.rules.count { it.enabled }
        val next = b.rules.filter { it.enabled }.mapNotNull { r -> com.fetch.core.protocol.BotClock.next(r.on, r.since, now)?.let { at -> at to r } }.minByOrNull { it.first }?.second?.let { BotWords.next(it, now) }
        BotRow(v, b.bot, listOfNotNull(if (on == 1) "1 rule on" else "$on rules on", next?.let { "next $it" }).joinToString(" · ")) { onOpen(ServerPage.BOT, b.bot.id) }
    }
    if (v.bots.size < Bots.MAX_BOTS) {
        Section(if (v.bots.isEmpty()) "start with" else "add another", Modifier.padding(top = 10.dp)) {
            BotStart.entries.forEach { t -> ListRow(t.title, subtitle = t.about, icon = t.icon(), onClick = { onOpen(ServerPage.RULE, ruleItem("new", t.name)) }, trailing = { Chevron() }) }
        }
    }
    Note("Everyone who may run bots can read and change every rule here.")
}

private fun BotStart.icon(): ImageVector = when (this) {
    BotStart.MORNING -> FetchIcons.Clock
    BotStart.WELCOME -> FetchIcons.UserPlus
    BotStart.FILTER -> FetchIcons.Shield
    BotStart.ROLES -> FetchIcons.Smile
}

@Composable
internal fun BotRow(v: ServerView, b: BotW, line: String, onClick: (() -> Unit)?) {
    val c = Fetch.colors
    Row(Modifier.plate().fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(b.name, v.avatar(b.id), size = 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(b.name, style = Fetch.type.body, color = b.color.toAccent(c.text), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (line.isNotEmpty()) Text(line, style = Fetch.type.meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onClick != null) Chevron()
    }
}

// ───────────────────────── one bot ─────────────────────────

@Composable
internal fun BotPage(v: ServerView, s: ServerStateW, id: String?, vm: ServerViewModel, onOpen: (ServerPage, String?) -> Unit, onBack: () -> Unit) {
    val c = Fetch.colors
    val item = v.bots.firstOrNull { it.bot.id == id } ?: return Page("Bot", v.name, onBack) { Note("This bot is gone, or the host hasn't confirmed it yet.") }
    val bot = item.bot
    var name by remember(bot.name) { mutableStateOf(bot.name) }
    var color by remember(bot.color) { mutableLongStateOf(bot.color) }
    var deleting by remember { mutableStateOf(false) }
    val now = remember(v) { System.currentTimeMillis() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) vm.setPicture("avatar:${bot.id}", it) }
    val changed = name.trim() != bot.name || color != bot.color
    val framed = plated()
    Page(bot.name, v.name, onBack, bottom = if (!changed) null else ({
        FetchButton("Save", { vm.run(ServerOp.PutBot(bot.copy(name = name, color = color), item.rules), "Saved") }, Modifier.fillMaxWidth(), enabled = name.isNotBlank())
    })) {
        Section {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clip(androidx.compose.foundation.shape.CircleShape).clickable(onClickLabel = "Pick a picture") { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Avatar(name.ifBlank { "?" }, v.avatar(bot.id), size = 60.dp)
                }
                Spacer(Modifier.width(16.dp))
                FetchTextField(name, { name = it.take(48) }, Modifier.weight(1f), label = "Name")
            }
            Column(Modifier.padding(horizontal = 16.dp)) { ColourField("Colour", color, { color = it }, none = true) }
            if (framed) Spacer(Modifier.height(10.dp))
        }
        Section("rules", Modifier.padding(top = 18.dp)) {
            if (item.rules.isEmpty()) Note("No rules yet, so this bot does nothing.")
            item.rules.forEachIndexed { i, r ->
                if (i > 0) Hairline(inset = 16.dp)
                RuleRow(
                    s, r, now,
                    onOpen = { onOpen(ServerPage.RULE, ruleItem(bot.id, r.id)) },
                    onToggle = { on -> vm.run(ServerOp.PutBot(bot, item.rules.map { if (it.id == r.id) it.copy(enabled = on) else it })) },
                    onTry = if (r.actions.any { it is BotAction.Say && it.room != null }) ({ vm.run(ServerOp.TryRule(bot.id, r.id), "Sent") }) else null,
                )
            }
            if (item.rules.size < Bots.MAX_RULES) FetchButton("Add a rule", { onOpen(ServerPage.RULE, ruleItem(bot.id, "new")) }, Modifier.fillMaxWidth().padding(16.dp), secondary = true, icon = FetchIcons.Plus)
        }
        Apart(0.dp) {
            if (v.avatar(bot.id) != null) ListRow("Remove picture", icon = FetchIcons.Close, onClick = { vm.setPicture("avatar:${bot.id}", null) })
            ListRow("Delete bot", icon = FetchIcons.Trash, destructive = true, onClick = { deleting = true })
        }
        s.member(bot.by)?.let { Note("Made by ${if (it.id == v.me) "you" else it.name}.") }
    }
    if (deleting) ConfirmDialog("Delete ${bot.name}?", "Its rules stop right away. What it wrote stays.", "Delete", { vm.run(ServerOp.DeleteBot(bot.id)); onBack() }, { deleting = false }, destructive = true)
}

@Composable
private fun RuleRow(s: ServerStateW, r: BotRuleW, now: Long, onOpen: () -> Unit, onToggle: (Boolean) -> Unit, onTry: (() -> Unit)?) {
    val c = Fetch.colors
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 16.dp, end = 16.dp, top = 11.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(triggerIcon(r.on), null, tint = if (r.enabled) c.textSecondary else c.icon, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(BotWords.trigger(s, r.on), style = Fetch.type.body, color = if (r.enabled) c.text else c.textMuted)
            Text(BotWords.actions(s, r), style = Fetch.type.small, color = if (r.enabled) c.textSecondary else c.textMuted)
            BotWords.next(r, now)?.let { Text("next $it", style = Fetch.type.meta, color = c.textMuted, modifier = Modifier.padding(top = 2.dp)) }
        }
        if (onTry != null) IconBtn(FetchIcons.Play, "Try it now", onTry, size = 36.dp, iconSize = 15.dp) else Spacer(Modifier.width(8.dp))
        FetchSwitch(r.enabled, onToggle)
    }
}

private fun triggerIcon(t: Trigger): ImageVector = when (t) {
    is Trigger.Daily, is Trigger.Once -> FetchIcons.Clock
    is Trigger.Every -> FetchIcons.Refresh
    Trigger.Joined -> FetchIcons.UserPlus
    is Trigger.Keyword -> FetchIcons.Messages
    is Trigger.Reacted -> FetchIcons.Smile
}

// ───────────────────────── one rule ─────────────────────────

private val EVERY = listOf(5, 15, 30, 60, 180, 360, 720, 1440)
private val QUIET = listOf(0 to "No pause", 10 to "10s", 60 to "1m", 600 to "10m", 3600 to "1h")

private fun kinds(s: ServerStateW): List<Triple<String, (Trigger) -> Boolean, () -> Trigger>> {
    val first = s.rooms.firstOrNull { it.kind != RoomKind.VOICE }?.id.orEmpty()
    return listOf(
        Triple("Set days", { it is Trigger.Daily }, { Trigger.Daily(9 * 60, Trigger.EVERY_DAY, ZoneId.systemDefault().id) }),
        Triple("One time", { it is Trigger.Once }, { Trigger.Once((System.currentTimeMillis() / 3_600_000 + 2) * 3_600_000) }),
        Triple("Over and over", { it is Trigger.Every }, { Trigger.Every(60) }),
        Triple("Someone joins", { it is Trigger.Joined }, { Trigger.Joined }),
        Triple("Someone writes", { it is Trigger.Keyword }, { Trigger.Keyword(emptyList()) }),
        Triple("Someone reacts", { it is Trigger.Reacted }, { Trigger.Reacted(first, QUICK_REACTIONS.first()) }),
    )
}

@Composable
internal fun RuleEditor(v: ServerView, s: ServerStateW, item: String?, vm: ServerViewModel, onBack: () -> Unit) {
    val c = Fetch.colors
    val botId = item?.substringBefore('/').orEmpty()
    val ruleId = item?.substringAfter('/').orEmpty()
    val start = remember(item) { if (botId == "new") BotStart.entries.firstOrNull { it.name == ruleId } ?: BotStart.MORNING else null }
    val bot = v.bots.firstOrNull { it.bot.id == botId }
    if (bot == null && start == null) return Page("Rule", v.name, onBack) { Note("This bot is gone.") }
    val saved = bot?.rules?.firstOrNull { it.id == ruleId }
    var rule by remember(item) { mutableStateOf(saved ?: (start ?: BotStart.MORNING).rule(vm.newId(), s)) }
    var name by remember(item) { mutableStateOf(start?.bot.orEmpty()) }
    // What was typed, kept as it is: turning "one, " into a list on every key would eat the comma.
    var words by remember(item) { mutableStateOf((rule.on as? Trigger.Keyword)?.words?.joinToString(", ").orEmpty()) }
    var problem by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val rooms = v.rooms.map { it.room }.filter { it.kind != RoomKind.VOICE }

    fun set(r: BotRuleW) { rule = r; problem = null }
    fun act(i: Int, a: BotAction?) = set(rule.copy(actions = rule.actions.toMutableList().also { if (a == null) it.removeAt(i) else it[i] = a }))
    fun save() {
        // The host checks again. Asking here first keeps the page open while something is missing.
        val r = rule.copy(actions = rule.actions.map { a -> if (a is BotAction.Say) a.copy(texts = a.texts.filter { it.isNotBlank() }) else a })
        problem = try {
            if (r.on.let { it is Trigger.Once && it.at <= System.currentTimeMillis() } && r.enabled) throw Denied("That moment has already passed")
            Bots.check(s, v.me, r); null
        } catch (e: Denied) { e.message }
        if (problem != null) return
        if (bot == null) vm.createBot(name.trim(), start!!.color, listOf(r), onBack)
        else {
            vm.run(ServerOp.PutBot(bot.bot, if (saved == null) bot.rules + r else bot.rules.map { if (it.id == r.id) r else it }))
            onBack()
        }
    }

    Page(if (start != null) start.title else if (saved == null) "New rule" else "Rule", bot?.bot?.name ?: v.name, onBack, bottom = {
        Column {
            problem?.let { Text(it, style = Fetch.type.small, color = c.danger, modifier = Modifier.padding(bottom = 8.dp).plateAround(10.dp, 6.dp).testTag("rule_problem")) }
            FetchButton(if (start != null) "Create bot" else "Save rule", ::save, Modifier.fillMaxWidth(), enabled = (start == null || name.isNotBlank()) && rule != saved)
        }
    }) {
        val framed = plated()
        if (start != null) Section { FetchTextField(name, { name = it.take(48) }, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = if (framed) 16.dp else 0.dp), label = "Bot's name") }
        Section("when", Modifier.padding(top = 10.dp)) {
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                kinds(s).forEach { (label, isIt, make) ->
                    Pill(label, isIt(rule.on), {
                        if (!isIt(rule.on)) {
                            val t = make()
                            val needsRoom = t.timed || t is Trigger.Joined
                            words = ""
                            set(rule.copy(on = t, actions = rule.actions.filter { Bots.fits(t, it) }.map { a ->
                                if (a is BotAction.Say) a.copy(room = a.room ?: rooms.firstOrNull()?.id.takeIf { needsRoom }, reply = a.reply && !needsRoom) else a
                            }))
                        }
                    })
                }
            }
            Spacer(Modifier.height(14.dp))
            Column(Modifier.padding(horizontal = 16.dp)) {
                When(v, rule.on, words, { words = it; (rule.on as? Trigger.Keyword)?.let { t -> set(rule.copy(on = t.copy(words = BotWords.words(words)))) } }, vm) { set(rule.copy(on = it)) }
            }
        }
        SectionLabel("then", Modifier.padding(top = 16.dp))
        rule.actions.forEachIndexed { i, a -> ActionCard(v, s, rule, a, onChange = { act(i, it) }, onRemove = { act(i, null) }) }
        Section {
            if (rule.actions.size < Bots.MAX_ACTIONS) {
                val room = if (rule.on.timed || rule.on is Trigger.Joined) rooms.firstOrNull()?.id else null
                val more = listOf(
                    "Write a message" to BotAction.Say(listOf(""), room), "Give a role" to BotAction.Role(""), "Take a role" to BotAction.Role("", take = true),
                    "Delete the message" to BotAction.Delete, "Pin the message" to BotAction.Pin,
                ).filter { (_, a) -> Bots.fits(rule.on, a) && (a !is BotAction.Role || v.can(Perm.MANAGE_ROLES)) && !(a is BotAction.Delete || a is BotAction.Pin).and(a in rule.actions) }
                FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    more.forEach { (label, a) -> Pill("+ $label", false, { set(rule.copy(actions = rule.actions + a)) }) }
                }
            }
            if (rule.on.timed) SwitchRow("Send it late", rule.late, { set(rule.copy(late = it)) }, subtitle = "If the host's device was off, send it up to a day later. Otherwise it's skipped after 15 minutes.", icon = FetchIcons.Clock)
            else if (rule.actions.any { it is BotAction.Say }) Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Stay quiet afterwards", style = Fetch.type.label, color = c.textSecondary)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { QUIET.forEach { (n, l) -> Pill(l, rule.cooldown == n, { set(rule.copy(cooldown = n)) }) } }
            }
        }
        if (saved != null) Apart(8.dp) { ListRow("Delete rule", icon = FetchIcons.Trash, destructive = true, onClick = { deleting = true }) }
    }
    if (deleting && bot != null) ConfirmDialog("Delete this rule?", BotWords.trigger(s, rule.on) + ".", "Delete", { vm.run(ServerOp.PutBot(bot.bot, bot.rules.filter { it.id != rule.id })); onBack() }, { deleting = false }, destructive = true)
}

@Composable
private fun ColumnScope.When(v: ServerView, t: Trigger, words: String, onWords: (String) -> Unit, vm: ServerViewModel, onChange: (Trigger) -> Unit) {
    val c = Fetch.colors
    val zone = ZoneId.systemDefault()
    val rooms = v.rooms.filter { it.room.kind != RoomKind.VOICE }
    when (t) {
        is Trigger.Daily -> {
            DayPicker(t.days) { onChange(t.copy(days = it)) }
            Spacer(Modifier.height(12.dp))
            TimeWheels(t.minute, Modifier.fillMaxWidth()) { onChange(t.copy(minute = it)) }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(BotWords.trigger(v.state!!, t) + if (com.fetch.core.protocol.BotClock.zone(t.zone) == zone) ", your time" else "", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.weight(1f))
                if (com.fetch.core.protocol.BotClock.zone(t.zone) != zone) Pill("Use my time zone", false, { onChange(t.copy(zone = zone.id)) })
            }
        }
        is Trigger.Once -> {
            val at = Instant.ofEpochMilli(t.at).atZone(zone)
            fun put(day: LocalDate, minute: Int) = onChange(Trigger.Once(day.atTime(LocalTime.of(minute / 60, minute % 60)).atZone(zone).toInstant().toEpochMilli()))
            val minute = at.hour * 60 + at.minute
            MonthPicker(at.toLocalDate(), LocalDate.now()) { put(it, minute) }
            Spacer(Modifier.height(8.dp))
            TimeWheels(minute, Modifier.fillMaxWidth()) { put(at.toLocalDate(), it) }
            Spacer(Modifier.height(8.dp))
            Text(BotWords.trigger(v.state!!, t), style = Fetch.type.small, color = if (t.at <= System.currentTimeMillis()) c.danger else c.textMuted)
        }
        is Trigger.Every -> {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (EVERY + t.minutes).distinct().sorted().forEach { m -> Pill(BotWords.span(m), t.minutes == m, { onChange(Trigger.Every(m)) }) }
            }
            Spacer(Modifier.height(8.dp))
            Text("Counted from the moment you save.", style = Fetch.type.small, color = c.textMuted)
        }
        Trigger.Joined -> Text("Right after somebody is let in.", style = Fetch.type.small, color = c.textMuted)
        is Trigger.Keyword -> {
            FetchTextField(words, onWords, label = "Words or phrases, separated by commas", placeholder = "spoiler, free gift cards", singleLine = false, imeAction = androidx.compose.ui.text.input.ImeAction.Default)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Whole words", t.whole, { onChange(t.copy(whole = true)) })
                Pill("Inside words too", !t.whole, { onChange(t.copy(whole = false)) })
            }
            Spacer(Modifier.height(6.dp))
            Text("Capitals and accents don't matter.", style = Fetch.type.small, color = c.textMuted)
            Spacer(Modifier.height(12.dp))
            Text("Listen in", style = Fetch.type.label, color = c.textSecondary)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Every public room", t.rooms.isEmpty(), { onChange(t.copy(rooms = emptyList())) })
                rooms.forEach { r -> val id = r.room.id; Pill(r.room.name, id in t.rooms, { onChange(t.copy(rooms = if (id in t.rooms) t.rooms - id else t.rooms + id)) }) }
            }
        }
        is Trigger.Reacted -> {
            var picking by remember { mutableStateOf(false) }
            Text("Emoji", style = Fetch.type.label, color = c.textSecondary)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf(t.emoji).filter { it !in QUICK_REACTIONS && !it.startsWith(":") } + QUICK_REACTIONS).forEach { e -> Pill(e, t.emoji == e, { onChange(t.copy(emoji = e)) }) }
                v.emoji.toSortedMap().forEach { (n, bytes) ->
                    val on = t.emoji == ":$n:"
                    Box(Modifier.clip(RoundedCornerShape(14.dp)).background(if (on) c.text else c.bg).border(0.5.dp, if (on) c.text else c.stroke, RoundedCornerShape(14.dp)).clickable { onChange(t.copy(emoji = ":$n:")) }.padding(horizontal = 12.dp, vertical = 5.dp)) { Picture(bytes, n, Modifier.size(18.dp)) }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("Room", style = Fetch.type.label, color = c.textSecondary)
            Spacer(Modifier.height(8.dp))
            RoomPills(v, t.room) { id -> if (id != null && id != t.room) onChange(t.copy(room = id, message = null)) }
            Spacer(Modifier.height(12.dp))
            Text("On", style = Fetch.type.label, color = c.textSecondary)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Any message", t.message == null, { onChange(t.copy(message = null)) })
                Pill("One message", t.message != null, { picking = true })
            }
            if (t.message != null) MessageLine(vm, t.room, t.message!!)
            if (picking) MessageSheet(vm, t.room, onPick = { onChange(t.copy(message = it)); picking = false }, onDismiss = { picking = false })
        }
    }
}

@Composable
private fun RoomPills(v: ServerView, picked: String?, here: Boolean = false, onPick: (String?) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (here) Pill("Where it happened", picked == null, { onPick(null) })
        v.rooms.filter { it.room.kind != RoomKind.VOICE }.forEach { r -> Pill(r.room.name, picked == r.room.id, { onPick(r.room.id) }) }
    }

@Composable
private fun MessageLine(vm: ServerViewModel, room: String, message: String) {
    val recent by remember(room) { vm.recent(room) }.collectAsStateWithLifecycle(emptyList())
    val m = recent.firstOrNull { it.id == message }
    Text(m?.let { "“${it.body.take(80)}”" } ?: "Picked earlier", style = Fetch.type.small, color = Fetch.colors.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun MessageSheet(vm: ServerViewModel, room: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val recent by remember(room) { vm.recent(room) }.collectAsStateWithLifecycle(emptyList())
    FetchSheet(onDismiss) {
        Text("Which message?", style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        if (recent.isEmpty()) Note("Nothing was written there yet. Write the message people should react to, then come back.")
        Column(Modifier.height(360.dp).verticalScroll(rememberScrollState())) {
            recent.forEach { m ->
                ListRow(
                    m.body.ifBlank { m.kind.name.lowercase() }.replace('\n', ' ').take(90), Modifier.testTag("pick_message"), subtitle = "${m.senderName} · ${Time.short(m.createdAt)}",
                    icon = if (m.pinned) FetchIcons.Pin else null, onClick = { onPick(m.id) },
                )
            }
        }
    }
}

@Composable
private fun ActionCard(v: ServerView, s: ServerStateW, r: BotRuleW, a: BotAction, onChange: (BotAction) -> Unit, onRemove: () -> Unit) {
    val c = Fetch.colors
    val here = r.on is Trigger.Keyword || r.on is Trigger.Reacted
    Panel(Modifier.padding(horizontal = plateEdge(), vertical = 5.dp)) {
        val title = when (a) {
            is BotAction.Say -> "Write a message"
            is BotAction.Role -> if (a.take) "Take a role" else "Give a role"
            BotAction.Delete -> "Delete the message"
            BotAction.Pin -> "Pin the message"
        }
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = Fetch.type.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
            IconBtn(FetchIcons.Close, "Remove: $title", onRemove, iconSize = 15.dp)
        }
        when (a) {
            is BotAction.Say -> Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                RoomPills(v, a.room, here) { onChange(a.copy(room = it, reply = a.reply && it == null)) }
                if (a.room?.let(s::room)?.kind == RoomKind.FORUM) {
                    Spacer(Modifier.height(10.dp))
                    FetchTextField(a.title, { onChange(a.copy(title = it.take(120))) }, label = "Title of the post", placeholder = "Ideas for {date}")
                }
                var last by remember { mutableIntStateOf(0) }
                a.texts.forEachIndexed { i, text ->
                    Spacer(Modifier.height(10.dp))
                    FetchTextField(
                        text, { t -> last = i; onChange(a.copy(texts = a.texts.toMutableList().also { it[i] = t.take(Bots.MAX_TEXT) })) },
                        Modifier.testTag("bot_text"), placeholder = if (i == 0) "What should it say?" else "Or this", singleLine = false, imeAction = androidx.compose.ui.text.input.ImeAction.Default,
                        trailing = if (a.texts.size > 1) ({ IconBtn(FetchIcons.Close, "Remove this version", { last = 0; onChange(a.copy(texts = a.texts.filterIndexed { j, _ -> j != i })) }, size = 26.dp, iconSize = 13.dp) }) else null,
                    )
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Bots.BLANKS.filter { it != "name" || !r.on.timed }.forEach { b ->
                        Text("{$b}", style = Fetch.type.meta, color = c.textSecondary, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(c.surfaceHigh)
                            .clickable(onClickLabel = "Insert $b") { val i = last.coerceIn(a.texts.indices); onChange(a.copy(texts = a.texts.toMutableList().also { it[i] += "{$b}" })) }.padding(horizontal = 8.dp, vertical = 5.dp))
                    }
                }
                val sample = a.texts.firstOrNull { it.contains('{') }
                if (sample != null) {
                    val me = s.member(v.me)?.name
                    val text = Bots.fill(sample, s, a.room?.let(s::room) ?: s.rooms.firstOrNull(), me, System.currentTimeMillis(), ZoneId.systemDefault())
                    Text("Reads: $text", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(top = 10.dp).testTag("bot_sample"))
                }
                if (a.texts.size < Bots.MAX_TEXTS) {
                    Spacer(Modifier.height(10.dp))
                    Pill("+ Another version", false, { last = a.texts.size; onChange(a.copy(texts = a.texts + "")) })
                    if (a.texts.size > 1) Text("One is picked at random each time.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(top = 8.dp))
                }
                if (here && a.room == null && BotAction.Delete !in r.actions) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("As a reply", a.reply, { onChange(a.copy(reply = true)) })
                        Pill("On its own", !a.reply, { onChange(a.copy(reply = false)) })
                    }
                }
            }
            is BotAction.Role -> Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                val roles = s.roles.filter { it.id != RoleW.EVERYONE && it.position < ServerRules.rank(s, v.me) }.sortedByDescending { it.position }
                if (roles.isEmpty()) Text("There's no role you could hand out. Make one under Roles.", style = Fetch.type.small, color = c.textMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { roles.forEach { o -> Pill(o.name, a.role == o.id, { onChange(a.copy(role = o.id)) }) } }
                if (r.on is Trigger.Reacted) Text("Taking the reaction back undoes it.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(top = 10.dp))
            }
            else -> Spacer(Modifier.height(4.dp))
        }
    }
}
