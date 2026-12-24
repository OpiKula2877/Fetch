package com.fetch.windows

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.PathParser

/** The bubble with three dots, the same drawing as the phone's icon. */
fun DrawScope.bubble(color: Color, left: Float, top: Float, width: Float) = withTransform({
    translate(left, top)
    scale(width / 56f, width / 56f, Offset.Zero)
    translate(-26f, -26.5f)
}) {
    drawPath(OUTLINE, color, style = Stroke(4.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    listOf(42f, 54f, 66f).forEach { drawCircle(color, 3.6f, Offset(it, 50f)) }
}

private val OUTLINE by lazy { PathParser().parsePathString("M40,32 H68 A12,12 0 0 1 80,44 V56 A12,12 0 0 1 68,68 H47 L35,77 V68 A12,12 0 0 1 28,56 V44 A12,12 0 0 1 40,32 Z").toPath() }

/** The app's icon in the taskbar and next to the clock. */
object AppMark : Painter() {
    override val intrinsicSize = Size(256f, 256f)
    override fun DrawScope.onDraw() {
        drawRoundRect(Color.Black, cornerRadius = CornerRadius(size.width * 0.22f))
        bubble(Color.White, size.width * 0.17f, size.width * 0.2f, size.width * 0.66f)
    }
}
