package com.fetch.feature.calls

import com.fetch.core.designsystem.plate
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.call.CallHistoryItem
import com.fetch.core.call.CallManager
import com.fetch.core.call.CallPhase
import com.fetch.core.call.CallRecord.Outcome
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Avatar
import com.fetch.core.designsystem.ConfirmDialog
import com.fetch.core.designsystem.EmptyState
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.rightClick
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.ListRow
import com.fetch.core.designsystem.SectionLabel
import com.fetch.core.designsystem.Time

/** Past calls, and group calls that are on right now. */
@Composable
fun CallsTab(onCall: (conversationId: String, video: Boolean) -> Unit, onOpenConversation: (String) -> Unit, onNewCall: () -> Unit, vm: CallsViewModel = hiltViewModel()) {
    val history by vm.history.collectAsStateWithLifecycle()
    val ongoing by vm.ongoing.collectAsStateWithLifecycle()
    var actions by remember { mutableStateOf<CallHistoryItem?>(null) }
    var clearing by remember { mutableStateOf(false) }
    val c = Fetch.colors
    // Being looked at is what makes a missed call seen.
    LaunchedEffect(history?.firstOrNull()?.id) { vm.seen() }
    val list = history ?: return
    if (list.isEmpty() && ongoing.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                "No calls yet", "Calls go straight from device to device, encrypted end to end. Voice, camera and screen, with one person or a whole group.",
                action = { FetchButton("Call someone", onNewCall, icon = FetchIcons.Phone) },
            )
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize().testTag("calls")) {
        if (ongoing.isNotEmpty()) {
            item { SectionLabel("on now") }
            items(ongoing, key = { "on:${it.conversation.id}" }) { o ->
                Row(Modifier.plate().fillMaxWidth().clickable { onOpenConversation(o.conversation.id) }.padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(o.conversation.title, o.conversation.avatar, size = 40.dp, square = true)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(o.conversation.title, style = Fetch.type.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Pulse()
                            Spacer(Modifier.width(6.dp))
                            Text(if (o.people == 1) "1 person in the call" else "${o.people} people in the call", style = Fetch.type.small, color = c.textSecondary)
                        }
                    }
                    JoinPill(if (o.mine) "Return" else "Join") { onCall(o.conversation.id, false) }
                }
            }
        }
        item {
            SectionLabel("recent") {
                if (list.isNotEmpty()) Text("Clear", style = Fetch.type.label, color = c.textSecondary, modifier = Modifier.clip(CircleShape).clickable(role = Role.Button) { clearing = true }.padding(horizontal = 10.dp, vertical = 8.dp))
            }
        }
        items(list, key = { it.id }) { h ->
            val missed = h.outcome == Outcome.MISSED
            Row(
                Modifier.animateItem().plate().fillMaxWidth().combinedClickable(onClick = { onOpenConversation(h.conversationId) }, onLongClick = { actions = h }).rightClick { actions = h }.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(h.title, h.avatar, size = 40.dp, square = h.group)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(h.title, style = Fetch.type.bodyStrong, color = if (missed) c.danger else c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (h.incoming) FetchIcons.CallIn else FetchIcons.CallOut, if (h.incoming) "Incoming" else "Outgoing", tint = if (missed) c.danger else c.textSecondary, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(h.line(), style = Fetch.type.small, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(Time.short(h.startedAt), style = Fetch.type.meta, color = c.textMuted)
                IconBtn(if (h.video) FetchIcons.Video else FetchIcons.Phone, "Call ${h.title}", { onCall(h.conversationId, h.video) }, tint = c.text, iconSize = 18.dp)
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
    actions?.let { h ->
        FetchSheet(onDismiss = { actions = null }) {
            Text(h.title, style = Fetch.type.title, color = c.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            ListRow("Voice call", icon = FetchIcons.Phone, onClick = { actions = null; onCall(h.conversationId, false) })
            ListRow("Video call", icon = FetchIcons.Video, onClick = { actions = null; onCall(h.conversationId, true) })
            ListRow("Open chat", icon = FetchIcons.Messages, onClick = { actions = null; onOpenConversation(h.conversationId) })
            ListRow("Remove from history", icon = FetchIcons.Trash, destructive = true, onClick = { actions = null; vm.forget(h.id) })
        }
    }
    if (clearing) ConfirmDialog(
        "Clear the call history?", "The list is only on this ${Device.NAME}, and it's gone for good. Your chats stay.", "Clear",
        onConfirm = { vm.clear(); clearing = false }, onDismiss = { clearing = false }, destructive = true,
    )
}

private fun CallHistoryItem.line(): String {
    val kind = if (group) "Group call" else if (video) "Video" else "Voice"
    return when (outcome) {
        Outcome.ANSWERED -> "$kind · ${CallManager.duration(durationMs)}"
        Outcome.MISSED -> "$kind · missed"
        Outcome.DECLINED -> "$kind · declined"
        Outcome.NO_ANSWER -> "$kind · no answer"
        Outcome.BUSY -> "$kind · busy"
        Outcome.FAILED -> "$kind · couldn't connect"
    }
}

/** A dot that breathes: something is live. */
@Composable
fun Pulse(modifier: Modifier = Modifier) {
    val a by rememberInfiniteTransition(label = "pulse").animateFloat(1f, 0.3f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Box(modifier.size(7.dp).alpha(a).clip(CircleShape).background(Fetch.colors.text))
}

@Composable
fun JoinPill(text: String, onClick: () -> Unit) {
    val c = Fetch.colors
    Text(
        text, style = Fetch.type.bodyStrong, color = c.onAccent,
        modifier = Modifier.clip(CircleShape).background(c.accent).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** Stays above every screen while a call goes on in the background. */
@Composable
fun CallBar(onOpen: () -> Unit, modifier: Modifier = Modifier, vm: CallViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val s = state?.takeIf { it.phase != CallPhase.ENDED } ?: return
    val c = Fetch.colors
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(shape).background(c.surfaceHighest).border(0.5.dp, c.strokeStrong, shape)
            .clickable(onClickLabel = "Open the call", onClick = onOpen).padding(start = 14.dp, end = 4.dp).testTag("call_bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Pulse()
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(s.title, style = Fetch.type.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (s.phase == CallPhase.INCOMING) "is calling" else status(s), style = Fetch.type.meta, color = c.textSecondary, maxLines = 1)
        }
        if (s.phase == CallPhase.INCOMING) {
            JoinPill("Answer", onOpen)
            Spacer(Modifier.width(8.dp))
        } else {
            if (s.maySpeak) IconBtn(if (s.me.mic) FetchIcons.Mic else FetchIcons.MicOff, if (s.me.mic) "Mute" else "Unmute", { vm.setMic(!s.me.mic) }, tint = c.text, iconSize = 18.dp)
            IconBtn(FetchIcons.HangUp, "Leave the call", { vm.hangUp() }, tint = c.danger, iconSize = 18.dp)
        }
    }
}
