package com.fetch.feature.conversation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.WholeScreen
import java.io.File
import kotlinx.coroutines.delay

/** The camera for a video of up to [most] milliseconds. What it took goes to [onTake] at once. */
@Composable
fun FilmScreen(most: Long, newFile: () -> File, onTake: (File) -> Unit, onProblem: (String) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val haptics = LocalHapticFeedback.current
    WholeScreen(onDismiss) {
        val reel = rememberReel(newFile) { onProblem(it); onDismiss() }
        var recording by remember { mutableStateOf(false) }
        var elapsed by remember { mutableLongStateOf(0L) }
        fun finish() { if (!recording) return; recording = false; val f = reel?.stop(); if (f == null) onProblem("That video is too short") else onTake(f); onDismiss() }
        LaunchedEffect(recording) {
            val from = System.currentTimeMillis()
            while (recording) { elapsed = System.currentTimeMillis() - from; if (elapsed >= most) finish(); delay(40) }
        }
        // What was filmed until something else came up is kept.
        LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { finish() }
        fun press() {
            if (recording) finish() else if (reel?.ready == true && reel.start()) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); recording = true }
        }
        Column(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().testTag("film_camera"), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(FetchIcons.Close, "Close", onDismiss, tint = c.text)
                Spacer(Modifier.weight(1f))
                Text(if (recording) "${clock(elapsed)} of ${clock(most)}" else "Up to ${clock(most)}", style = Fetch.type.meta, color = if (recording) c.text else c.textSecondary)
                Spacer(Modifier.weight(1f)); Spacer(Modifier.size(44.dp))
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.aspectRatio(reel?.ratio ?: (9 / 16f)).clip(RoundedCornerShape(20.dp)).background(c.surface)) { if (reel != null) ReelView(reel, Modifier.fillMaxSize()) }
            }
            Row(Modifier.fillMaxWidth().height(124.dp).padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.size(56.dp).weight(1f))
                Box(
                    Modifier.size(82.dp).clip(CircleShape).clickable(enabled = reel?.ready == true, onClick = ::press).semantics { contentDescription = if (recording) "Stop" else "Record" },
                    contentAlignment = Alignment.Center,
                ) {
                    val on = reel?.ready == true
                    Canvas(Modifier.size(74.dp)) {
                        drawCircle(if (recording) c.stroke else if (on) c.text else c.textMuted, style = Stroke(2.dp.toPx()))
                        if (recording) drawArc(c.danger, -90f, 360f * elapsed / most, false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                    }
                    Box(Modifier.size(if (recording) 26.dp else 58.dp).clip(if (recording) RoundedCornerShape(7.dp) else CircleShape).background(if (on) c.danger else c.textMuted))
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { if (reel?.both == true && !recording) IconBtn(FetchIcons.Flip, "Other camera", reel::flip, tint = c.text, size = 48.dp) }
            }
        }
    }
}
