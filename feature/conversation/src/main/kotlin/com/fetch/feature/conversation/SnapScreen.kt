package com.fetch.feature.conversation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.designsystem.WholeScreen
import kotlinx.coroutines.launch
import java.io.File

/** The camera. Every photo goes to [onShot]; the ones [held] already are one touch away. */
@Composable
fun SnapScreen(held: List<Shot>, newFile: () -> File, onShot: (File) -> Unit, onReview: () -> Unit, onProblem: (String) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val leave = { if (held.isEmpty()) onDismiss() else onReview() }
    WholeScreen(leave) {
        val lens = rememberLens { onProblem(it); leave() }
        var busy by remember { mutableStateOf(false) }
        val shut = remember { Animatable(0f) }
        fun shoot() {
            if (busy || lens?.ready != true) return
            busy = true
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            scope.launch { shut.snapTo(1f); shut.animateTo(0f, tween(260)) }
            scope.launch {
                val file = newFile()
                val ok = lens.take(file)
                busy = false
                if (ok) onShot(file) else { onProblem("Couldn't take the photo"); leave() }
            }
        }
        Column(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding().testTag("camera"), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(FetchIcons.Close, "Close", leave, tint = c.text)
                Spacer(Modifier.weight(1f))
                if (lens?.hasFlash == true) IconBtn(if (lens.flash) FetchIcons.Flash else FetchIcons.FlashOff, if (lens.flash) "Turn the flash off" else "Turn the flash on", lens::light, tint = if (lens.flash) c.text else c.textSecondary)
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                val ratio = lens?.ratio ?: (3 / 4f)
                Box(
                    Modifier.aspectRatio(ratio).clip(RoundedCornerShape(20.dp)).background(c.surface)
                        .drawWithContent { drawContent(); if (shut.value > 0f) drawRect(Color.Black, alpha = shut.value) },
                ) { if (lens != null) LensView(lens, Modifier.fillMaxSize()) }
            }
            Row(Modifier.fillMaxWidth().height(124.dp).padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp)) {
                    held.lastOrNull()?.let { last ->
                        Thumb(last, Modifier.size(50.dp).align(Alignment.BottomStart).clickable(onClickLabel = "Look at the photos", onClick = onReview).semantics { contentDescription = "Photos taken" })
                        Box(Modifier.align(Alignment.TopEnd).size(20.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) { Text("${held.size}", style = Fetch.type.label, color = c.onAccent) }
                    }
                }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.size(74.dp).clip(CircleShape).border(2.dp, if (lens?.ready == true) c.text else c.textMuted, CircleShape).clickable(enabled = lens?.ready == true && !busy, onClick = ::shoot).semantics { contentDescription = "Take a photo" },
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.size(if (busy) 50.dp else 60.dp).clip(CircleShape).background(if (lens?.ready == true) c.text else c.textMuted)) }
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) { if (lens?.both == true) IconBtn(FetchIcons.Flip, "Other camera", lens::flip, tint = c.text, size = 48.dp) }
            }
        }
    }
}
