package com.fetch.windows

import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.fetch.core.designsystem.Fetch

/** A few words next to the mouse when it rests on something. [aside] puts them to the right of it instead of below. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier, aside: Boolean = false, content: @Composable () -> Unit) {
    TooltipArea(
        tooltip = {
            val c = Fetch.colors
            val shape = RoundedCornerShape(8.dp)
            Text(text, style = Fetch.type.label, color = c.text, modifier = Modifier.clip(shape).background(c.surfaceHighest).border(0.5.dp, c.stroke, shape).padding(horizontal = 9.dp, vertical = 6.dp))
        },
        modifier = modifier, delayMillis = if (aside) 250 else 500,
        tooltipPlacement = if (aside) TooltipPlacement.ComponentRect(Alignment.CenterEnd, Alignment.CenterEnd, DpOffset(8.dp, 0.dp)) else TooltipPlacement.ComponentRect(Alignment.BottomCenter, Alignment.BottomCenter, DpOffset(0.dp, 4.dp)),
        content = content,
    )
}
