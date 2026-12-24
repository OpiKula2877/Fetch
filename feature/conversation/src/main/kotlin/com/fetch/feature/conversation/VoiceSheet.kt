package com.fetch.feature.conversation

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioTrack
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.fetch.core.common.VoiceMorph
import com.fetch.core.data.AudioFiles
import com.fetch.core.data.Pcm
import com.fetch.core.designsystem.Device
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.Sfx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Records a voice message to be listened to and changed before it goes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceSheet(recorder: VoiceRecorder, newFile: () -> File, onSend: (File, Long, List<Int>) -> Unit, onProblem: (String) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val level by recorder.level.collectAsState()
    val elapsed by recorder.elapsed.collectAsState()
    var recording by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var plain by remember { mutableStateOf<Pcm?>(null) }
    var morph by remember { mutableStateOf(VoiceMorph.NONE) }
    var result by remember { mutableStateOf<Pcm?>(null) }
    var track by remember { mutableStateOf<AudioTrack?>(null) }
    fun hush() { Sfx.stop(track); track = null }
    DisposableEffect(Unit) { onDispose { hush(); recorder.cancel() } }
    LaunchedEffect(plain, morph) {
        val p = plain ?: return@LaunchedEffect
        hush()
        result = null
        val r = withContext(Dispatchers.Default) { Pcm(morph.apply(p.samples, p.rate), p.rate) }
        result = r
        if (morph != VoiceMorph.NONE) track = Sfx.play(context, r.samples, r.rate, always = true)
    }
    LaunchedEffect(track) { val t = track; val r = result; if (t != null && r != null) { delay(r.durationMs); if (track === t) track = null } }
    fun begin() { plain = null; morph = VoiceMorph.NONE; if (recorder.start(newFile())) recording = true else onProblem("Couldn't start recording") }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) begin() else onProblem("Microphone access is needed for voice messages") }
    fun end() {
        recording = false
        val r = recorder.stop()
        if (r == null) { onProblem("That was too short"); return }
        busy = true
        scope.launch {
            plain = withContext(Dispatchers.IO) { runCatching { AudioFiles.decode(r.first) }.getOrNull().also { r.first.delete() } }
            busy = false
            if (plain == null) onProblem("Couldn't read the recording")
        }
    }
    LaunchedEffect(recording, elapsed > VoiceRecorder.MAX_MS - 500) { if (recording && elapsed > VoiceRecorder.MAX_MS - 500) end() }
    FetchSheet(onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Voice message", style = Fetch.type.title, color = c.text, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(14.dp))
            val r = result
            if (plain == null) {
                Box(
                    Modifier.size(78.dp).clip(CircleShape).background(if (recording) c.danger else c.surfaceHighest).border(0.5.dp, c.stroke, CircleShape)
                        .clickable(enabled = !busy) {
                            if (recording) end()
                            else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin()
                            else ask.launch(Manifest.permission.RECORD_AUDIO)
                        }.semantics { contentDescription = if (recording) "Stop recording" else "Start recording" },
                    contentAlignment = Alignment.Center,
                ) { if (recording) Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(c.text)) else Icon(FetchIcons.Mic, null, tint = c.text, modifier = Modifier.size(26.dp)) }
                Spacer(Modifier.height(12.dp))
                Box(Modifier.width((8 + 120 * level).dp).height(3.dp).clip(CircleShape).background(if (recording) c.text else c.surfaceHighest))
                Spacer(Modifier.height(8.dp))
                Text(if (busy) "one moment…" else if (recording) clock(elapsed) else "${Device.TAP} to record. You can change your voice afterwards.", style = Fetch.type.small, color = c.textSecondary)
                Spacer(Modifier.height(16.dp))
            } else {
                val wave = remember(r) { r?.let { AudioFiles.waveform(it) } ?: List(48) { 4 } }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceHigh).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(c.surfaceHighest).clickable(enabled = r != null) { if (track != null) hush() else track = Sfx.play(context, r!!.samples, r.rate, always = true) }
                            .semantics { contentDescription = if (track != null) "Stop" else "Listen" },
                        contentAlignment = Alignment.Center,
                    ) { Icon(if (track != null) FetchIcons.Pause else FetchIcons.Play, null, tint = c.text, modifier = Modifier.size(16.dp)) }
                    Spacer(Modifier.width(12.dp))
                    Canvas(Modifier.weight(1f).height(30.dp)) {
                        val gap = size.width / wave.size
                        wave.forEachIndexed { i, v -> val h = (v / 100f).coerceIn(0.08f, 1f) * size.height; drawRoundRect(c.text, Offset(i * gap, (size.height - h) / 2), Size(gap * 0.55f, h), CornerRadius(gap)) }
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(clock((r ?: plain!!).durationMs), style = Fetch.type.meta, color = c.textSecondary)
                }
                Spacer(Modifier.height(14.dp))
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    VoiceMorph.entries.forEach { m -> Pill(m.label, morph == m, { morph = m }) }
                }
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FetchButton("Again", { hush(); plain = null; result = null }, Modifier.weight(1f), secondary = true)
                    FetchButton("Send", {
                        val out = r ?: return@FetchButton
                        busy = true
                        hush()
                        scope.launch {
                            val file = newFile()
                            val ok = withContext(Dispatchers.IO) { runCatching { AudioFiles.encode(out, file) }.isSuccess }
                            if (ok) { onSend(file, out.durationMs, AudioFiles.waveform(out)); onDismiss() } else { busy = false; onProblem("Couldn't save the recording") }
                        }
                    }, Modifier.weight(1f), enabled = r != null && !busy, loading = busy, icon = FetchIcons.Send)
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}
