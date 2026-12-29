package com.fetch.core.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fetch.core.model.Rank
import kotlin.math.sin

/** How somebody does with photos of the day: the run they are in, their longest one with the [rank] it gave them, and how many of friends they have seen. */
@Composable
fun StreakFigures(now: Int, best: Int, seen: Int, modifier: Modifier = Modifier, rank: Rank? = null) {
    var open by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Figure("$now", "streak", rank, flame = now)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Figure("$best", "best streak", rank)
            if (rank != null) RankMedal(rank, Modifier.clickable(interactionSource = null, indication = null, role = Role.Button, onClickLabel = "Show the rank") { open = true }, size = 38.dp)
        }
        Figure("$seen", "photos seen")
    }
    if (open && rank != null) RankSheet(rank) { open = false }
}

@Composable
private fun Figure(value: String, name: String, rank: Rank? = null, flame: Int? = null) = Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    val c = Fetch.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (flame != null) Flame(flame, if (flame == 0) c.icon else c.accent, 15.dp)
        RankText(value, rank, Fetch.type.title)
    }
    Text(name, style = Fetch.type.meta, color = c.textMuted)
}

private val OUTER by lazy { PathParser().parsePathString("M12 21a6 6 0 0 0 6-6c0-3.500-2.500-5-3-8-2 1-3 2.500-3 4.500C10.500 10.500 10 8.500 10.500 6 8 8 6 11 6 15a6 6 0 0 0 6 6z").toPath() }
private val INNER by lazy { PathParser().parsePathString("M12 21a2.900 2.900 0 0 0 2.900-3c0-1.800-1.800-2.800-2.900-4.600-1.100 1.800-2.900 2.800-2.900 4.600A2.900 2.900 0 0 0 12 21z").toPath() }

/** How a run of [days] burns: fiercely on every tenth day, a little on the fives between them. */
internal fun heat(days: Int) = if (days <= 0) 0 else if (days % 10 == 0) 2 else if (days % 5 == 0) 1 else 0

/** The sign of a run of [days] in [tint], which catches fire on some of them, see [heat]. Without [lit] it never does. */
@Composable
fun Flame(days: Int, tint: Color, size: Dp, modifier: Modifier = Modifier, lit: Boolean = true) {
    val heat = if (lit) heat(days) else 0
    if (heat == 0) return Icon(FetchIcons.Flame, null, tint = tint, modifier = modifier.size(size))
    val now = if (LocalMotion.current) rememberSlowTicker() else null
    val art = rememberPuffs(heat == 2)
    Canvas(modifier.size(size)) {
        val ms = now?.value ?: 1_700L
        val s = this.size.minDimension
        val beat = 0.86f + 0.09f * sin(ms / 130f) + 0.05f * sin(ms / 53f)
        val at = Offset(center.x, s * 0.62f)
        val far = s * if (heat == 2) 1.75f else 1.05f
        drawCircle(Brush.radialGradient(0f to Color(0xFFFF8A1F).copy(alpha = (if (heat == 2) 0.62f else 0.34f) * beat), 0.45f to Color(0xFFFF5A12).copy(alpha = (if (heat == 2) 0.24f else 0.12f) * beat), 1f to Color.Transparent, center = at, radius = far), far, at)
        if (art.isNotEmpty()) fire(art, ms, s * 0.16f, s * 0.84f, s * 0.86f, s * 1.25f, 26, 0.55f)
        // It stands on its foot and stretches from there.
        val by = s / 24f * if (heat == 2) 1.12f else 1f
        withTransform({ translate(center.x, s * 0.9f); scale(by * (1 + 0.03f * sin(ms / 170f)), by * (1 + 0.05f * sin(ms / 210f)), Offset.Zero); translate(-12f, -21f) }) {
            drawPath(OUTER, Brush.verticalGradient(0f to Color(0xFFF0431A), 0.55f to Color(0xFFFF8A1F), 1f to Color(0xFFFFC857), startY = 6f, endY = 21f))
            drawPath(INNER, Brush.verticalGradient(listOf(Color(0xFFFFD27A), Color(0xFFFFF6D8)), 13f, 21f))
        }
    }
}
