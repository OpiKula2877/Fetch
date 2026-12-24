package com.fetch.feature.servers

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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fetch.core.data.ServerView
import com.fetch.core.data.engine.Mask
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.PictureBadge
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.SectionLabel
import com.fetch.core.designsystem.SwitchRow
import com.fetch.core.designsystem.blend
import com.fetch.core.designsystem.tint
import com.fetch.core.protocol.BadgeW
import com.fetch.core.protocol.Levels
import com.fetch.core.protocol.MemberW
import com.fetch.core.protocol.Perm
import com.fetch.core.protocol.RoleW
import com.fetch.core.protocol.ServerOp
import com.fetch.core.protocol.ServerRules
import com.fetch.core.protocol.ServerStateW
import kotlinx.coroutines.launch

// ───────────────────────── who you are here ─────────────────────────

/** Come as yourself, or as somebody this server alone will know. Null is yourself. */
@Composable
internal fun MaskChoice(mask: Mask?, onChange: (Mask?) -> Unit, modifier: Modifier = Modifier) {
    val c = Fetch.colors
    Column(modifier) {
        Text("Who you are there", style = Fetch.type.label, color = c.textSecondary)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Yourself", mask == null, { onChange(null) })
            Pill("Somebody else", mask != null, { if (mask == null) onChange(Mask("", null, ownKeys = true)) })
        }
        if (mask != null) {
            Spacer(Modifier.height(14.dp))
            MaskFields(mask) { onChange(it) }
            SwitchRow("With a key of its own", mask.ownKeys, { onChange(mask.copy(ownKeys = it)) }, icon = FetchIcons.Key, modifier = Modifier.padding(top = 4.dp),
                subtitle = "Nobody can tell it's you, not even your contacts. You choose this once, when you come in.")
            Address()
        }
    }
}

@Composable
private fun Address() = Text(
    "One thing gives you away: in a call, or when a file comes straight from another device, both sides see each other's IP address. Turn on Hide my IP address in Settings, Calls to prevent that.",
    style = Fetch.type.small, color = Fetch.colors.textMuted, modifier = Modifier.padding(vertical = 6.dp),
)

@Composable
private fun MaskFields(mask: Mask, onChange: (Mask) -> Unit) {
    val c = Fetch.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { context.read(uri)?.let { onChange(mask.copy(avatar = it)) } }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.clickable(interactionSource = null, indication = null, onClickLabel = "Pick a picture") { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
            if (mask.avatar != null || mask.name.isNotBlank()) Avatar(mask.name.ifBlank { "?" }, mask.avatar, size = 52.dp)
            else Box(Modifier.size(52.dp).background(c.surfaceHigh, CircleShape).border(0.5.dp, c.stroke, CircleShape))
            PictureBadge(52.dp, Modifier.matchParentSize())
        }
        Spacer(Modifier.width(12.dp))
        FetchTextField(mask.name, { onChange(mask.copy(name = it.take(48))) }, Modifier.weight(1f), placeholder = "Name on this server")
    }
}

@Composable
internal fun YouPage(v: ServerView, vm: ServerViewModel, onBack: () -> Unit) {
    val now = v.mask
    var draft by remember(now?.name, now?.ownKeys) { mutableStateOf(now) }
    val changed = draft?.name?.trim() != now?.name || draft?.avatar !== now?.avatar
    Page("You on this server", v.name, onBack, bottom = {
        FetchButton("Save", { vm.setMask(draft) }, Modifier.fillMaxWidth(), enabled = changed && draft?.name?.isBlank() != true)
    }) {
        Section {
            Column(Modifier.padding(16.dp)) {
                if (now?.ownKeys != true) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("Your profile", draft == null, { draft = null })
                        Pill("Another name", draft != null, { if (draft == null) draft = now ?: Mask("") })
                    }
                    Spacer(Modifier.height(16.dp))
                }
                draft?.let { d ->
                    MaskFields(d) { draft = it }
                    if (d.avatar != null) { Spacer(Modifier.height(8.dp)); Pill("Remove picture", false, { draft = d.copy(avatar = null) }) }
                    Spacer(Modifier.height(14.dp))
                }
            }
        }
        if (now?.ownKeys == true) Section {
            Note("You're here with a key of its own. Nobody can connect it to you or to other servers.")
            Column(Modifier.padding(horizontal = 16.dp)) { Address() }
        } else Note("Another name only changes what people see. You keep your usual key, so someone who already knows it can still recognise you. To be a stranger, leave and come back with a key of its own.")
    }
}

// ───────────────────────── one person's rights ─────────────────────────

@Composable
internal fun RightsPage(v: ServerView, s: ServerStateW, id: String?, vm: ServerViewModel, onBack: () -> Unit) {
    val m = s.member(id.orEmpty()) ?: return Page("Rights", v.name, onBack) { Note("They're no longer on this server.") }
    val mine = ServerRules.permissions(s, v.me)
    var allow by remember(m.allow, m.deny) { mutableStateOf(m.allow) }
    var deny by remember(m.allow, m.deny) { mutableStateOf(m.deny) }
    val byRoles = ServerRules.permissions(s.copy(members = s.members.map { if (it.id == m.id) it.copy(allow = 0, deny = 0) else it }), m.id)
    val c = Fetch.colors
    Page("What ${m.name} may do", v.name, onBack, bottom = {
        FetchButton("Save", { vm.run(ServerOp.SetPerms(m.id, allow, deny), "Saved") }, Modifier.fillMaxWidth(), enabled = v.modern && (allow != m.allow || deny != m.deny))
    }) {
        Note(if (v.modern) "Same follows their roles. Yes and No win over every role. Who sees a private room is still up to roles." else "The device that hosts this server needs Fetch 1.1 before rights can be set for one person.")
        @Composable fun part(title: String, list: List<Pair<Long, String>>) {
            Section(title, Modifier.padding(top = 8.dp)) { list.filter { it.first and Perm.PERSONAL != 0L }.forEach { (bit, label) ->
                val may = v.modern && mine and bit != 0L
                val now = when { allow and bit != 0L -> 1; deny and bit != 0L -> -1; else -> 0 }
                val result = if (now == 0) byRoles and bit != 0L else now == 1
                Row(Modifier.fillMaxWidth().alpha(if (may) 1f else 0.45f).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(label, style = Fetch.type.body, color = c.text)
                        Text(if (result) "can" else "can't", style = Fetch.type.meta, color = if (result) c.textSecondary else c.textMuted)
                    }
                    listOf(-1 to "No", 0 to "Same", 1 to "Yes").forEach { (k, l) ->
                        Spacer(Modifier.width(6.dp))
                        Pill(l, now == k, {
                            if (may) { allow = if (k == 1) allow or bit else allow and bit.inv(); deny = if (k == -1) deny or bit else deny and bit.inv() }
                        }, Modifier.semantics { contentDescription = "$label: $l" })
                    }
                }
            } }
        }
        part("running the place", STAFF_PERMS)
        part("talking", MEMBER_PERMS)
    }
}

// ───────────────────────── badges and levels ─────────────────────────

@Composable
internal fun BadgeChip(b: BadgeW, modifier: Modifier = Modifier) {
    val c = Fetch.colors
    val tint = b.color.tint(c.text)
    Row(modifier.clip(CircleShape).background(tint.copy(alpha = 0.1f)).border(0.5.dp, tint.copy(alpha = 0.35f), CircleShape).padding(horizontal = 9.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(b.icon, style = Fetch.type.label, color = tint)
        Spacer(Modifier.width(5.dp))
        Text(b.name, style = Fetch.type.label, color = tint, maxLines = 1)
    }
}

/** Level and badges on somebody's page. Those who may, pin badges here. */
@Composable
internal fun MemberMarks(v: ServerView, s: ServerStateW, m: MemberW, vm: ServerViewModel) {
    val c = Fetch.colors
    if (!s.levels.off && v.modern) {
        Section("level", Modifier.padding(top = 8.dp)) { LevelBar(v.points[m.id] ?: 0, Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
    }
    val staff = v.can(Perm.MANAGE_ROLES)
    if (if (staff) s.badges.isEmpty() else m.badges.isEmpty()) return
    Section("badges", Modifier.padding(top = 8.dp)) {
        FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            s.badges.filter { staff || it.id in m.badges }.forEach { b ->
                val has = b.id in m.badges
                BadgeChip(b, if (!staff) Modifier else Modifier.alpha(if (has) 1f else 0.4f).clip(CircleShape)
                    .clickable(onClickLabel = if (has) "Take ${b.name} back" else "Give ${b.name}") { vm.run(ServerOp.SetBadges(m.id, if (has) m.badges - b.id else m.badges + b.id)) })
            }
        }
        if (staff) Text("${Device.TAP} a badge to give it or take it back.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
    }
}

@Composable
private fun LevelBar(points: Long, modifier: Modifier = Modifier) {
    val c = Fetch.colors
    val level = Levels.of(points)
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("Level $level", style = Fetch.type.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
            Text("$points / ${Levels.needed(level + 1)}", style = Fetch.type.meta, color = c.textMuted)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(c.surfaceHighest)) {
            Box(Modifier.fillMaxWidth(Levels.progress(points)).fillMaxHeight().clip(CircleShape).background(blend(c.accent, c.accent2)))
        }
    }
}

@Composable
internal fun LevelsPage(v: ServerView, s: ServerStateW, vm: ServerViewModel, onBack: () -> Unit) {
    val c = Fetch.colors
    val staff = v.can(Perm.MANAGE_SERVER) && v.modern
    var adding by remember { mutableStateOf(false) }
    Page("Levels", v.name, onBack) {
        if (!v.modern) Note("The host's device needs Fetch 1.1 before it can count levels.")
        if (staff) Section { SwitchRow("Count levels", !s.levels.off, { vm.run(ServerOp.SetLevels(s.levels.copy(off = !it))) }, subtitle = "Points for writing, at most once a minute, and for time spent talking", icon = FetchIcons.Crown) }
        if (s.levels.off) { if (!staff) Note("Levels are off on this server."); return@Page }
        if (staff || s.levels.rewards.isNotEmpty()) Section("rewards", Modifier.padding(top = 8.dp)) {
            s.levels.rewards.toSortedMap().forEach { (level, role) ->
                val r = s.roles.firstOrNull { it.id == role } ?: return@forEach
                ListRow("Level $level", subtitle = "gets the role ${r.name}", trailing = if (staff) ({
                    IconBtn(FetchIcons.Close, "Remove the reward for level $level", { vm.run(ServerOp.SetLevels(s.levels.copy(rewards = s.levels.rewards - level))) }, size = 34.dp, iconSize = 15.dp)
                }) else null)
            }
            if (staff) ListRow("Add a reward", icon = FetchIcons.Plus, onClick = { adding = true })
        }
        SectionLabel("everybody", Modifier.padding(top = 12.dp))
        val list = s.members.sortedByDescending { v.points[it.id] ?: 0 }
        if (list.none { (v.points[it.id] ?: 0) > 0 }) Note("Nobody has any points yet. They arrive a few minutes after people start talking.")
        list.filter { (v.points[it.id] ?: 0) > 0 }.take(100).forEachIndexed { i, m ->
            Row(Modifier.plate().fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", style = Fetch.type.mono, color = c.textMuted, modifier = Modifier.width(26.dp))
                Avatar(m.name, v.avatar(m.id), size = 32.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(m.name, style = Fetch.type.body, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    LevelBar(v.points[m.id] ?: 0)
                }
            }
        }
    }
    if (adding) RewardSheet(v, s, { level, role -> adding = false; vm.run(ServerOp.SetLevels(s.levels.copy(rewards = s.levels.rewards + (level to role)))) }, { adding = false })
}

@Composable
private fun RewardSheet(v: ServerView, s: ServerStateW, onAdd: (Int, String) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    var level by remember { mutableIntStateOf(5) }
    var role by remember { mutableStateOf<String?>(null) }
    val roles = s.roles.filter { it.id != RoleW.EVERYONE && it.position < ServerRules.rank(s, v.me) }
    FetchSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("New reward", style = Fetch.type.title, color = c.text)
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("On reaching level $level", style = Fetch.type.body, color = c.text, modifier = Modifier.weight(1f))
                Pill("−", false, { level = (level - 1).coerceAtLeast(1) }, Modifier.semantics { contentDescription = "Lower level" })
                Spacer(Modifier.width(8.dp))
                Pill("+", false, { level = (level + 1).coerceAtMost(Levels.MAX) }, Modifier.semantics { contentDescription = "Higher level" })
            }
            Spacer(Modifier.height(12.dp))
            if (roles.isEmpty()) Text("Make a role first. It has to rank below yours.", style = Fetch.type.small, color = c.textMuted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { roles.forEach { r -> Pill(r.name, role == r.id, { role = r.id }) } }
            Spacer(Modifier.height(16.dp))
            FetchButton("Add", { role?.let { onAdd(level, it) } }, Modifier.fillMaxWidth(), enabled = role != null)
            Spacer(Modifier.height(8.dp))
        }
    }
}

private val SYMBOLS = listOf("✦", "◆", "▲", "●", "☾", "☀", "♛", "♞", "⚑", "⚔", "⚙", "♪", "☠", "∞", "⚡", "❄", "✿", "🔥")

@Composable
internal fun BadgesPage(v: ServerView, s: ServerStateW, vm: ServerViewModel, onBack: () -> Unit) {
    var editing by remember { mutableStateOf<BadgeW?>(null) }
    var deleting by remember { mutableStateOf<BadgeW?>(null) }
    Page("Badges", v.name, onBack, action = { if (v.modern && s.badges.size < ServerRules.MAX_BADGES) IconBtn(FetchIcons.Plus, "New badge", { editing = BadgeW(vm.newId(), "", SYMBOLS[0]) }) }) {
        Note(if (v.modern) "Marks you make and pin on people. They show next to a name. Give them on somebody's page." else "The host's device needs Fetch 1.1 for badges.")
        s.badges.forEach { b ->
            val n = s.members.count { b.id in it.badges }
            Row(Modifier.plate().fillMaxWidth().clickable { editing = b }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                BadgeChip(b)
                Spacer(Modifier.weight(1f))
                Chevron(people(n))
            }
        }
    }
    editing?.let { start ->
        val c = Fetch.colors
        var b by remember(start.id) { mutableStateOf(start) }
        FetchSheet({ editing = null }) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (start.name.isEmpty()) "New badge" else "Badge", style = Fetch.type.title, color = c.text, modifier = Modifier.weight(1f))
                    BadgeChip(b.copy(name = b.name.ifBlank { "Name" }))
                }
                Spacer(Modifier.height(14.dp))
                FetchTextField(b.name, { b = b.copy(name = it.take(24)) }, label = "Name", placeholder = "Founder")
                Spacer(Modifier.height(14.dp))
                Text("Symbol", style = Fetch.type.label, color = c.textSecondary)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SYMBOLS.forEach { x ->
                        Box(
                            Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(if (b.icon == x) c.surfaceHighest else c.surfaceHigh)
                                .border(if (b.icon == x) 1.dp else 0.5.dp, if (b.icon == x) c.text else c.stroke, RoundedCornerShape(10.dp)).clickable { b = b.copy(icon = x) },
                            contentAlignment = Alignment.Center,
                        ) { Text(x, style = Fetch.type.title, color = c.text) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                FetchTextField(b.icon, { b = b.copy(icon = it.trim().take(8)) }, label = "Or any emoji")
                Spacer(Modifier.height(14.dp))
                ColourField("Colour", b.color, { b = b.copy(color = it) }, none = true)
                Spacer(Modifier.height(18.dp))
                FetchButton("Save", { vm.run(ServerOp.PutBadge(b)); editing = null }, Modifier.fillMaxWidth(), enabled = b.name.isNotBlank() && b.icon.isNotBlank() && b != start)
                if (start.name.isNotEmpty()) ListRow("Delete badge", icon = FetchIcons.Trash, destructive = true, onClick = { deleting = start; editing = null })
                Spacer(Modifier.height(8.dp))
            }
        }
    }
    deleting?.let { b -> ConfirmDialog("Delete ${b.name}?", "It disappears from everybody who has it.", "Delete", { vm.run(ServerOp.DeleteBadge(b.id)) }, { deleting = null }, destructive = true) }
}
