package com.fetch.feature.conversation

import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.rightClick
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.IconBtn
import kotlinx.coroutines.delay
import com.fetch.core.protocol.Fx
import java.io.File

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Composer(
    state: ComposerState,
    enabled: Boolean,
    recorder: VoiceRecorder,
    onText: (String) -> Unit,
    onSend: () -> Unit,
    onCancelContext: () -> Unit,
    newFile: () -> File,
    onVoice: (File, Long, List<Int>) -> Unit,
    onError: (String) -> Unit,
    onPlus: () -> Unit,
    onEffects: () -> Unit,
    onDisarm: () -> Unit,
    /** The link preview the message will carry. */
    card: Fx.Link? = null,
    onDropCard: () -> Unit = {},
    /** A message that waits for its link preview. */
    looking: Boolean = false,
    /** Holding the send button: pick a time instead. */
    onLater: () -> Unit,
    waiting: Int = 0,
    /** How far a file being got ready is, or null when there is none. */
    preparing: Float? = null,
    /** How many photos from the camera are on their way. */
    leaving: Int = 0,
    onWaiting: () -> Unit = {},
    stickersOpen: Boolean = false,
    onStickers: (Boolean) -> Unit = {},
    /** A picture or file that was pasted into the text. */
    onFile: (android.net.Uri) -> Unit = {},
    canAttach: Boolean = true,
    hint: String = "Message",
    suggest: (String) -> List<Suggestion> = { emptyList() },
) {
    val c = Fetch.colors
    // Local value so the cursor survives; text set from outside (edit, draft, clear)
    // lands with the cursor at the end and, when editing starts, the keyboard opens.
    var field by remember { mutableStateOf(TextFieldValue(state.text, TextRange(state.text.length))) }
    LaunchedEffect(state.textVersion) {
        if (field.text != state.text) field = TextFieldValue(state.text, TextRange(state.text.length))
    }
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var recording by remember { mutableStateOf(false) }
    var cancelDrag by remember { mutableFloatStateOf(0f) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) onError("Microphone access is needed for voice messages")
    }

    Column(Modifier.fillMaxWidth().background(c.veil).then(if (stickersOpen) Modifier else Modifier.navigationBarsPadding().imePadding())) {
        Hairline()
        if (waiting > 0) Row(Modifier.fillMaxWidth().clickable(onClick = onWaiting).padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(FetchIcons.Clock, null, tint = c.textSecondary, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(10.dp))
            Text(if (waiting == 1) "1 message waits to be sent" else "$waiting messages wait to be sent", style = Fetch.type.label, color = c.textSecondary)
        }
        if (preparing != null) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(FetchIcons.File, null, tint = c.textSecondary, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(10.dp))
            Text("Getting the file ready · ${(preparing * 100).toInt()} %", style = Fetch.type.label, color = c.textSecondary)
        }
        if (leaving > 0) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(FetchIcons.Camera, null, tint = c.textSecondary, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(10.dp))
            Text(if (leaving == 1) "Sending 1 photo" else "Sending $leaving photos", style = Fetch.type.label, color = c.textSecondary)
        }
        if (looking) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(FetchIcons.Clock, null, tint = c.textSecondary, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(10.dp))
            Text("Getting the link preview", style = Fetch.type.label, color = c.textSecondary)
        }
        state.armed?.let { ArmedChip(it, onDisarm) }
        card?.let { OutgoingCard(it, onDropCard) }
        AnimatedVisibility(state.replyTo != null || state.editing != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            val ctx = state.editing ?: state.replyTo
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (state.editing != null) FetchIcons.Edit else FetchIcons.Reply, null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (state.editing != null) "Editing" else "Replying to ${if (ctx?.mine == true) "yourself" else ctx?.senderName}",
                        style = Fetch.type.label,
                        color = c.text,
                    )
                    Text(ctx?.let { com.fetch.core.common.Markup.plain(describe(it)) } ?: "", style = Fetch.type.small, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconBtn(FetchIcons.Close, "Cancel", onCancelContext, size = 34.dp, iconSize = 16.dp)
            }
        }
        val cursor = field.selection.end.coerceIn(0, field.text.length)
        val wordStart = field.text.lastIndexOfAny(charArrayOf(' ', '\n'), cursor - 1).let { if (cursor == 0) 0 else it + 1 }
        val suggestions = suggest(field.text.substring(wordStart, cursor))
        fun take(s: Suggestion) {
            val text = field.text.replaceRange(wordStart, cursor, s.insert)
            field = TextFieldValue(text, TextRange(wordStart + s.insert.length))
            onText(text)
        }
        if (suggestions.isNotEmpty()) SuggestionStrip(suggestions, ::take)
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
            AnimatedContent(recording, transitionSpec = { fadeIn() togetherWith fadeOut() }, modifier = Modifier.weight(1f), label = "composer") { rec ->
                if (rec) {
                    RecordingBar(recorder, cancelDrag)
                } else {
                    Row(verticalAlignment = Alignment.Bottom) {
                        IconBtn(FetchIcons.Plus, "Add to message", onPlus, enabled = enabled && state.editing == null)
                        Row(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(c.surface)
                                .border(0.5.dp, c.stroke, RoundedCornerShape(20.dp))
                                .padding(start = 14.dp, end = 4.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Box(Modifier.weight(1f).padding(vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                            val focus = remember { FocusRequester() }
                            if (Device.PC) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                            LaunchedEffect(state.editing?.id) { if (state.editing != null) runCatching { focus.requestFocus() } }
                            if (field.text.isEmpty()) {
                                Text(if (enabled) hint else "You can't write here", style = Fetch.type.body, color = c.textMuted)
                            }
                            BasicTextField(
                                value = field,
                                onValueChange = { val changed = it.text != field.text; field = it; if (changed) onText(it.text) },
                                enabled = enabled,
                                textStyle = Fetch.type.body.copy(color = c.text),
                                cursorBrush = SolidColor(c.accent),
                                maxLines = 6,
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                modifier = Modifier.fillMaxWidth().deskKeys({ if (state.text.isNotBlank()) onSend() }, { suggestions.firstOrNull()?.let(::take) != null }, onFile).focusRequester(focus).onFocusChanged { if (it.isFocused) onStickers(false) }.testTag("composer_input"),
                            )
                            }
                            if (enabled && state.editing == null) {
                                if (state.armed == null) IconBtn(FetchIcons.Wand, "Message effects", onEffects, size = 36.dp, iconSize = 17.dp, modifier = Modifier.padding(vertical = 2.dp))
                                IconBtn(FetchIcons.Smile, if (stickersOpen) "Close stickers" else "Stickers", {
                                    if (!stickersOpen) { keyboard?.hide(); focusManager.clearFocus() }
                                    onStickers(!stickersOpen)
                                }, size = 36.dp, iconSize = 18.dp, tint = if (stickersOpen) c.text else c.textSecondary, modifier = Modifier.padding(vertical = 2.dp))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.width(4.dp))
            val showSend = state.text.isNotBlank() || state.editing != null || !canAttach
            if (showSend) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(c.accent)
                        .combinedClickable(
                            enabled = state.text.isNotBlank(), onClickLabel = "Send", onLongClickLabel = "Send later",
                            onLongClick = { if (state.editing == null) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onLater() } }, onClick = onSend,
                        ).rightClick(if (state.editing == null && state.text.isNotBlank()) onLater else null)
                        .semantics { contentDescription = "Send" }.testTag("send"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (state.editing != null) FetchIcons.Check else FetchIcons.Send, null, tint = c.onAccent, modifier = Modifier.size(17.dp))
                }
            } else {
                val scale by animateFloatAsState(if (recording) 1.35f else 1f, label = "mic")
                Box(
                    Modifier
                        .size(40.dp)
                        .graphicsLayer { scaleX = scale; scaleY = scale }
                        .clip(CircleShape)
                        .background(if (recording) c.danger else c.surfaceHigh)
                        .semantics { contentDescription = if (Device.PC) "Record a voice message" else "Hold to record a voice message" }
                        .pointerInput(enabled) {
                            if (!enabled) return@pointerInput
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                                    micPermission.launch(Manifest.permission.RECORD_AUDIO)
                                    return@awaitEachGesture
                                }
                                if (!recorder.start(newFile())) {
                                    onError("Couldn't start recording")
                                    return@awaitEachGesture
                                }
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                recording = true
                                cancelDrag = 0f
                                var cancelled = false
                                suspend fun AwaitPointerEventScope.untilUp(down: PointerInputChange) {
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        cancelDrag = ((down.position.x - ch.position.x) / density).coerceAtLeast(0f)
                                        if (cancelDrag > 120f) cancelled = true
                                        if (!ch.pressed) break
                                    }
                                }
                                val began = System.currentTimeMillis()
                                untilUp(down)
                                // With a mouse a short click is enough: it goes on by itself until the next one.
                                if (Device.PC && !cancelled && System.currentTimeMillis() - began < 400) {
                                    untilUp(awaitFirstDown())
                                }
                                recording = false
                                if (cancelled) {
                                    recorder.cancel()
                                } else {
                                    val r = recorder.stop()
                                    if (r == null) onError("Hold to record, release to send") else onVoice(r.first, r.second, r.third)
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(FetchIcons.Mic, null, tint = if (recording) c.text else c.textSecondary, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun RecordingBar(recorder: VoiceRecorder, cancelDrag: Float) {
    val c = Fetch.colors
    val level by recorder.level.collectAsState()
    val elapsed by recorder.elapsed.collectAsState()
    var blink by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { while (true) { delay(500); blink = !blink } }
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (blink) c.danger else c.danger.copy(alpha = 0.3f)))
        Spacer(Modifier.width(8.dp))
        Text(clock(elapsed), style = Fetch.type.mono, color = c.text)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.width((6 + 40 * level).dp).size(height = 3.dp, width = (6 + 40 * level).dp).clip(CircleShape).background(c.textSecondary))
        Spacer(Modifier.weight(1f))
        Text(
            if (cancelDrag > 120f) "release to cancel" else if (Device.PC) "click to send · drag left to cancel" else "‹ slide to cancel",
            style = Fetch.type.meta,
            color = if (cancelDrag > 120f) c.danger else c.textMuted,
            modifier = Modifier.graphicsLayer { translationX = -cancelDrag * density * 0.5f },
        )
        Spacer(Modifier.width(8.dp))
    }
}
