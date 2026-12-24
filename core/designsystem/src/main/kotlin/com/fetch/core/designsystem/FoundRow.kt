package com.fetch.core.designsystem

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/** A found message with the searched words lit up, cut so they are in view. */
@Composable
fun FoundRow(label: String, words: String, at: Long, query: String, onClick: () -> Unit) {
    val c = Fetch.colors
    val text = remember(words, query) {
        val hit = words.indexOf(query.trim(), ignoreCase = true)
        val from = if (hit > 40) words.lastIndexOf(' ', hit - 20).coerceAtLeast(0) else 0
        val cut = (if (from > 0) "…" else "") + words.substring(from).trimStart()
        buildAnnotatedString {
            var i = 0
            while (true) {
                val n = if (query.isBlank()) -1 else cut.indexOf(query.trim(), i, ignoreCase = true)
                if (n < 0) { append(cut.substring(i)); break }
                append(cut.substring(i, n))
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text, background = c.text.copy(alpha = 0.16f))) { append(cut.substring(n, n + query.trim().length)) }
                i = n + query.trim().length
            }
        }
    }
    Column(Modifier.plate().fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row {
            Text(label, style = Fetch.type.label, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(Time.short(at), style = Fetch.type.meta, color = c.textMuted)
        }
        Text(text, style = Fetch.type.body, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
