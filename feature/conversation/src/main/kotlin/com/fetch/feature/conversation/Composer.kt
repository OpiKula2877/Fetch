package com.fetch.feature.conversation

import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import com.fetch.core.common.formatDuration
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.Hairline
import com.fetch.core.designsystem.IconBtn
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun Composer(
    state: ComposerState,
    enabled: Boolean,
    recorder: VoiceRecorder,
    onText: (String) -> Unit,
    onSend: () -> Unit,
    onCancelContext: () -> Unit,
    onImage: (android.net.Uri) -> Unit,
    newFile: () -> File,
    onVoice: (File, Long, List<Int>) -> Unit,
    onError: (String) -> Unit,
    /** Rooms offer more than photos: this opens their menu instead of the picker. */
    onPlus: (() -> Unit)? = null,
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
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) onImage(uri) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) onError("Microphone access is needed for voice messages")
    }

    Column(Modifier.fillMaxWidth().background(c.bg).navigationBarsPadding().imePadding()) {
        Hairline()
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
                    Text(ctx?.body?.ifBlank { null } ?: ctx?.kind?.name?.lowercase() ?: "", style = Fetch.type.small, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconBtn(FetchIcons.Close, "Cancel", onCancelContext, size = 34.dp, iconSize = 16.dp)
            }
        }
        val cursor = field.selection.end.coerceIn(0, field.text.length)
        val wordStart = field.text.lastIndexOfAny(charArrayOf(' ', '\n'), cursor - 1).let { if (cursor == 0) 0 else it + 1 }
        val suggestions = suggest(field.text.substring(wordStart, cursor))
        if (suggestions.isNotEmpty()) SuggestionStrip(suggestions) { s ->
            val text = field.text.replaceRange(wordStart, cursor, s.insert)
            field = TextFieldValue(text, TextRange(wordStart + s.insert.length))
            onText(text)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
            AnimatedContent(recording, transitionSpec = { fadeIn() togetherWith fadeOut() }, modifier = Modifier.weight(1f), label = "composer") { rec ->
                if (rec) {
                    RecordingBar(recorder, cancelDrag)
                } else {
                    Row(verticalAlignment = Alignment.Bottom) {
                        if (onPlus != null) IconBtn(FetchIcons.Plus, "Add to message", onPlus, enabled = enabled && state.editing == null)
                        else IconBtn(FetchIcons.Image, "Send a photo", {
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }, enabled = enabled && state.editing == null)
                        Box(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(c.surface)
                                .border(0.5.dp, c.stroke, RoundedCornerShape(20.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            val focus = remember { FocusRequester() }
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
                                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("composer_input"),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(4.dp))
            val showSend = state.text.isNotBlank() || state.editing != null || !canAttach
            if (showSend) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(c.accent)
                        .clickable(enabled = state.text.isNotBlank(), onClickLabel = "Send", onClick = onSend)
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
                        .semantics { contentDescription = "Hold to record a voice message" }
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
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    cancelDrag = ((down.position.x - ch.position.x) / density).coerceAtLeast(0f)
                                    if (cancelDrag > 120f) cancelled = true
                                    if (!ch.pressed) break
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
        Text(formatDuration(elapsed / 1000), style = Fetch.type.mono, color = c.text)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.width((6 + 40 * level).dp).size(height = 3.dp, width = (6 + 40 * level).dp).clip(CircleShape).background(c.textSecondary))
        Spacer(Modifier.weight(1f))
        Text(
            if (cancelDrag > 120f) "release to cancel" else "‹ slide to cancel",
            style = Fetch.type.meta,
            color = if (cancelDrag > 120f) c.danger else c.textMuted,
            modifier = Modifier.graphicsLayer { translationX = -cancelDrag * density * 0.5f },
        )
        Spacer(Modifier.width(8.dp))
    }
}
