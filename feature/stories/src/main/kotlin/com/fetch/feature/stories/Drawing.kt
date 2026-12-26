package com.fetch.feature.stories

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.Fetch
import com.fetch.core.designsystem.FetchButton
import com.fetch.core.designsystem.FetchIcons
import com.fetch.core.designsystem.Pill
import com.fetch.core.designsystem.Slide

private val Nib.icon: ImageVector get() = when (this) {
    Nib.PEN -> FetchIcons.Pen; Nib.ARROW -> FetchIcons.Arrow; Nib.MARKER -> FetchIcons.Marker; Nib.NEON -> FetchIcons.Glow; Nib.ERASER -> FetchIcons.Eraser; Nib.FILL -> FetchIcons.Fill
}

private const val THIN = 5f
private const val THICK = 90f
private fun share(wide: Float) = kotlin.math.sqrt((wide - THIN) / (THICK - THIN))
private fun wide(share: Float) = THIN + share * share * (THICK - THIN)

/** Around the picture while somebody draws on it with a finger. All of it goes while a line is being drawn. */
@Composable
internal fun Drawing(bench: Workbench, busy: Boolean) {
    // Only what was drawn just now can be taken back from here.
    val floor = remember { bench.steps }
    AnimatedVisibility(!busy, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().testTag("draw_panel")) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Over(FetchIcons.Undo, "Undo", enabled = bench.steps > floor) { bench.undo() }
                Spacer(Modifier.weight(1f))
                FetchButton("Done", { bench.tool = null })
            }
            Sizer(share(bench.wide), "Line width", Modifier.align(Alignment.CenterStart).padding(start = 4.dp)) { bench.wide = wide(it) }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().dusk(true).padding(top = 18.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(10.dp)) { Nib.entries.forEach { n -> Over(n.icon, n.label, on = bench.nib == n) { use(bench, n) } } }
                Colours("Colour", bench.ink, bench) { bench.ink = it; if (bench.nib == Nib.ERASER) bench.nib = Nib.PEN }
            }
        }
    }
}

private fun use(bench: Workbench, n: Nib) { if (n == Nib.FILL) bench.flood() else bench.nib = n }

/** The same beside the picture, where there is room. */
@Composable
internal fun DrawPanel(bench: Workbench) {
    val c = Fetch.colors
    Column(Modifier.testTag("draw_panel"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Several(6.dp) { Nib.entries.forEach { n -> Pill(n.label, bench.nib == n, { use(bench, n) }) } }
        Box(Modifier.padding(horizontal = EDGE)) { Slide("Width", share(bench.wide), track(), c.text) { bench.wide = wide(it) } }
        Colours("Colour", bench.ink, bench) { bench.ink = it; if (bench.nib == Nib.ERASER) bench.nib = Nib.PEN }
        Text("Fill covers the photo with the colour. Then rub a window into it with the eraser.", style = Fetch.type.small, color = c.textMuted, modifier = Modifier.padding(horizontal = EDGE))
    }
}
