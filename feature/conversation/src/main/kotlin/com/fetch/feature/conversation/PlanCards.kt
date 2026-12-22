package com.fetch.feature.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fetch.core.designsystem.ChatBackground
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchSheet
import com.fetch.core.designsystem.FetchTextField
import com.fetch.core.designsystem.MomentPicker
import com.fetch.core.designsystem.Time
import com.fetch.core.designsystem.blend
import com.fetch.core.model.BubbleStyle
import com.fetch.core.model.LookCode
import com.fetch.core.model.Message
import com.fetch.core.model.Tone
import com.fetch.core.protocol.Fx
import com.fetch.core.protocol.Rsvp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** How far away [at] is, in words. */
internal fun ahead(at: Long, now: Long): String {
    val min = (at - now) / 60_000
    return when {
        min < -120 -> "over"
        min < 0 -> "now"
        min < 1 -> "in a moment"
        min < 60 -> "in $min min"
        min < 48 * 60 -> "in ${(min + 30) / 60} h"
        else -> "in ${(min + 12 * 60) / (24 * 60)} days"
    }
}

@Composable
internal fun EventBody(m: Message, fx: Fx.Event, fg: Color, sub: Color, modifier: Modifier) {
    val chat = LocalChat.current
    val now by rememberNow(fx.at)
    val over = now > fx.at + 2 * 3_600_000
    val date = remember(fx.at) { Date(fx.at) }
    Column(modifier.width(262.dp)) {
        Row {
            Column(Modifier.width(46.dp).clip(RoundedCornerShape(11.dp)).background(fg.copy(alpha = 0.09f)).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(SimpleDateFormat("MMM", Locale.ENGLISH).format(date).lowercase(), style = Fetch.type.meta, color = sub)
                Text(SimpleDateFormat("d", Locale.ENGLISH).format(date), style = Fetch.type.title, color = fg)
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(fx.title, style = Fetch.type.bodyStrong, color = fg)
                Text("${SimpleDateFormat("EEE", Locale.ENGLISH).format(date)} ${Time.clock(fx.at)} · ${ahead(fx.at, now)}", style = Fetch.type.meta, color = sub)
                if (fx.place.isNotBlank()) Text(fx.place, style = Fetch.type.small, color = fg, modifier = Modifier.padding(top = 3.dp))
            }
        }
        if (fx.about.isNotBlank()) RichText(fx.about, Fetch.type.small, fg, Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(Rsvp.YES to "Yes", Rsvp.MAYBE to "Maybe", Rsvp.NO to "No").forEach { (e, label) ->
                val who = m.reactions.firstOrNull { it.emoji == e }?.senderIds.orEmpty()
                val on = chat != null && chat.myId in who
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (on) fg else fg.copy(alpha = 0.09f)).clickable(enabled = chat != null && !over) { chat?.answer(m, e) }.padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) {
                    // On our own bubble the text's colour is the filling, so the letters take the bubble's.
                    val ink = if (!on) fg else if (fg.red + fg.green + fg.blue > 1.5f) Color.Black else Color.White
                    Text(label, style = Fetch.type.label, color = ink)
                    if (who.isNotEmpty()) { Spacer(Modifier.width(5.dp)); Text("${who.size}", style = Fetch.type.meta, color = ink.copy(alpha = 0.7f)) }
                }
            }
        }
    }
}

@Composable
fun EventSheet(onPlan: (Fx.Event) -> Unit, onDismiss: () -> Unit) {
    val c = Fetch.colors
    var title by remember { mutableStateOf("") }
    var place by remember { mutableStateOf("") }
    var about by remember { mutableStateOf("") }
    FetchSheet(onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text("Plan something", style = Fetch.type.title, color = c.text)
            Spacer(Modifier.height(12.dp))
            FetchTextField(title, { title = it.take(80) }, label = "What", placeholder = "Movie night")
            Spacer(Modifier.height(10.dp))
            FetchTextField(place, { place = it.take(80) }, label = "Where, if it matters", placeholder = "My place, or a voice room")
            Spacer(Modifier.height(10.dp))
            FetchTextField(about, { about = it.take(500) }, label = "More about it, if you like", placeholder = "Bring snacks", singleLine = false)
            Spacer(Modifier.height(14.dp))
            MomentPicker(if (title.isBlank()) "Give it a name first" else "Plan it", { at -> if (title.isNotBlank()) onPlan(Fx.Event(title.trim(), at, place.trim(), about.trim())) })
            Text("Whoever says yes or maybe is reminded 15 minutes before and when it starts.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(vertical = 10.dp))
        }
    }
}

// ───────────────────────── a look to put on ─────────────────────────

/** Somebody's look, painted in its own colours. */
@Composable
internal fun ThemeBody(fx: Fx.Theme, fg: Color, sub: Color, modifier: Modifier) {
    val chat = LocalChat.current
    val look = remember(fx.code) { LookCode.read(fx.code) } ?: return Text("A look this version can't read", style = Fetch.type.small, color = sub, modifier = modifier)
    val now = chat?.settings?.collectAsStateWithLifecycle()?.value
    val worn = now != null && LookCode.of(now) == look
    Column(modifier.width(232.dp)) {
        LookSample(look)
        Spacer(Modifier.height(9.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("A look", style = Fetch.type.bodyStrong, color = fg)
                Text(if (worn) "you wear it" else "colours, bubbles, background", style = Fetch.type.meta, color = sub)
            }
            if (chat != null && !worn) Text("Apply", style = Fetch.type.label, color = fg, modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(fg.copy(alpha = 0.1f)).clickable { chat.wear(look) }.padding(horizontal = 12.dp, vertical = 7.dp))
        }
    }
}

@Composable
private fun LookSample(look: LookCode) {
    val a = Color(look.accent)
    val bg = when (look.tone) { Tone.BLACK -> Color.Black; Tone.GRAPHITE -> Color(0xFF101113); Tone.MIDNIGHT -> Color(0xFF05070D) }
    val r = when (look.bubbles) { BubbleStyle.ROUNDED -> 12.dp; BubbleStyle.SHARP -> 3.dp; BubbleStyle.MINIMAL -> 7.dp }
    Box(Modifier.fillMaxWidth().height(92.dp).clip(RoundedCornerShape(12.dp)).background(bg).border(0.5.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))) {
        if (look.background != null) ChatBackground("preset:${look.background}", tint = a)
        Column(Modifier.align(Alignment.Center).fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(Modifier.size(104.dp, 25.dp).background(Color.White.copy(alpha = 0.1f).compositeOver(bg), RoundedCornerShape(r)))
            Box(Modifier.align(Alignment.End).size(128.dp, 25.dp).background(if (look.bubbles == BubbleStyle.MINIMAL) blend(Color.White.copy(alpha = 0.16f).compositeOver(bg), null) else blend(a, Color(look.accent2).takeIf { look.accent2 != 0L }), RoundedCornerShape(r)))
        }
    }
}
