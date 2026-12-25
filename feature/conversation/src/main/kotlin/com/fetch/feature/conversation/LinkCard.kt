package com.fetch.feature.conversation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fetch.core.common.Links
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.IconBtn
import com.fetch.core.protocol.Fx

/** Opens web addresses, and nothing but web addresses, in the browser this device uses. */
@Composable
internal fun rememberBrowser(): (String) -> Unit {
    val handler = LocalUriHandler.current
    return remember(handler) {
        // A device without a browser simply does nothing.
        { url -> if (url.startsWith("https://") || url.startsWith("http://")) runCatching { handler.openUri(url) } }
    }
}

/**
 * Makes [links] in a text open with a tap. Only the tap is taken: holding a finger on a link, the right button and
 * swiping still belong to the message around it, which a ready-made link would swallow.
 */
internal fun Modifier.opensLinks(links: List<Links.Link>, layout: () -> TextLayoutResult?): Modifier = if (links.isEmpty()) this else composed {
    val open by rememberUpdatedState(rememberBrowser())
    var over by remember { mutableStateOf(false) }
    fun at(p: Offset): Links.Link? {
        val l = layout() ?: return null
        val line = l.getLineForVerticalPosition(p.y)
        // The nearest letter counts only if the pointer is really on it, not in the empty rest of the line.
        if (p.y !in l.getLineTop(line)..l.getLineBottom(line) || p.x !in l.getLineLeft(line)..l.getLineRight(line)) return null
        val i = l.getOffsetForPosition(p)
        return links.firstOrNull { i >= it.start && i <= it.end }
    }
    pointerInput(links) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val link = at(down.position)
            if (link == null || currentEvent.buttons.isSecondaryPressed || currentEvent.buttons.isTertiaryPressed) return@awaitEachGesture
            val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
            if (up != null) { up.consume(); open(link.url) }
        }
    }.pointerInput(links) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent()
                if (e.type == PointerEventType.Move || e.type == PointerEventType.Enter) over = at(e.changes.first().position) != null
                if (e.type == PointerEventType.Exit) over = false
            }
        }
    }.pointerHoverIcon(if (over) PointerIcon.Hand else PointerIcon.Default)
        .semantics { customActions = links.map { l -> CustomAccessibilityAction("Open ${l.url}") { open(l.url); true } } }
}

/** The page a message links to, as its sender saw it. The address is the real one, whatever the page calls itself. */
@Composable
internal fun LinkCard(link: Fx.Link, fg: Color, sub: Color, modifier: Modifier = Modifier, onLongPress: () -> Unit) {
    val open = rememberBrowser()
    val picture = rememberPicture(link.picture)
    val wide = picture != null && picture.width >= picture.height * 1.25f
    Column(
        modifier.clip(RoundedCornerShape(11.dp)).background(fg.copy(alpha = 0.08f)).pointerHoverIcon(PointerIcon.Hand)
            .combinedClickable(onClickLabel = "Open in browser", onLongClick = onLongPress) { open(link.url) },
    ) {
        if (picture != null && wide) Image(picture, null, Modifier.fillMaxWidth().aspectRatio((picture.width.toFloat() / picture.height).coerceIn(1.6f, 2.2f)), contentScale = ContentScale.Crop)
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (link.title.isNotBlank()) Text(link.title.take(200), style = Fetch.type.label, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (link.about.isNotBlank()) Text(link.about.take(300), style = Fetch.type.small, color = fg.copy(alpha = 0.72f), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                Text(Links.host(link.url), style = Fetch.type.meta, color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            }
            if (picture != null && !wide) {
                Spacer(Modifier.width(10.dp))
                Image(picture, null, Modifier.size(58.dp).clip(RoundedCornerShape(7.dp)), contentScale = ContentScale.Crop)
            }
        }
    }
}

/** Above the text field: the preview the message will carry, and a way to leave it out. */
@Composable
internal fun OutgoingCard(link: Fx.Link, onDrop: () -> Unit) {
    val c = Fetch.colors
    val picture = rememberPicture(link.picture)
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (picture != null) {
            Image(picture, null, Modifier.size(36.dp).clip(RoundedCornerShape(7.dp)), contentScale = ContentScale.Crop)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(link.title.ifBlank { "Picture" }, style = Fetch.type.label, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(Links.host(link.url), style = Fetch.type.small, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconBtn(FetchIcons.Close, "Leave the preview out", onDrop, size = 34.dp, iconSize = 16.dp)
    }
}
