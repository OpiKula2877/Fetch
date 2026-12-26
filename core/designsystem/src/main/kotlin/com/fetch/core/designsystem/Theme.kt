package com.fetch.core.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import com.fetch.core.model.Tone

/**
 * Fetch palette. Near-black and monochrome; contrast is checked against WCAG:
 * primary text 17:1, secondary 7.9:1, muted 6.1:1 on #000. #6B6B6B is never used for text.
 */
@Immutable
data class FetchColors(
    val bg: Color = Color(0xFF000000),
    val raised: Color = Color(0xFF050505),
    val surface: Color = Color(0xFF0D0D0D),
    val surfaceHigh: Color = Color(0xFF141414),
    val surfaceHighest: Color = Color(0xFF1C1C1C),
    val hairline: Color = Color(0xFF1A1A1A),
    val stroke: Color = Color(0xFF2A2A2A),
    val strokeStrong: Color = Color(0xFF3A3A3A),
    val text: Color = Color(0xFFEDEDED),
    val textSecondary: Color = Color(0xFFA1A1A1),
    val textMuted: Color = Color(0xFF8A8A8A),
    val icon: Color = Color(0xFF6B6B6B),
    val accent: Color = Color(0xFFEDEDED),
    val onAccent: Color = Color(0xFF050505),
    val danger: Color = Color(0xFFE5484D),
    /** Around somebody who shows something new, as long as the accent is a shade of grey. */
    val live: Color = Color(0xFF3FCF8E),
    /** Where a gradient from [accent] ends, if the accent has two colours. */
    val accent2: Color? = null,
    val glitchA: Color = Color(0xFFFF2A6D),
    val glitchB: Color = Color(0xFF00F0FF),
    /** How much [veil] hides. Over a bright picture it has to be more. */
    val cover: Float = 0.55f,
) {
    /** Under bars that stand still: dark enough to read on, thin enough to let what is behind through. */
    val veil: Color get() = bg.copy(alpha = cover)
}

/** Surfaces per tone. Text greys move along so contrast stays the same. */
fun toneColors(tone: Tone): FetchColors = when (tone) {
    Tone.BLACK -> FetchColors()
    Tone.GRAPHITE -> FetchColors(
        bg = Color(0xFF0B0B0C), raised = Color(0xFF101011), surface = Color(0xFF161617), surfaceHigh = Color(0xFF1C1C1E), surfaceHighest = Color(0xFF252528),
        hairline = Color(0xFF242427), stroke = Color(0xFF343438), strokeStrong = Color(0xFF45454A),
        textSecondary = Color(0xFFABABAE), textMuted = Color(0xFF919195), icon = Color(0xFF75757A),
    )
    Tone.MIDNIGHT -> FetchColors(
        bg = Color(0xFF05070D), raised = Color(0xFF080B13), surface = Color(0xFF0C101A), surfaceHigh = Color(0xFF121724), surfaceHighest = Color(0xFF1A2132),
        hairline = Color(0xFF171D2B), stroke = Color(0xFF29324A), strokeStrong = Color(0xFF3A4562),
        textSecondary = Color(0xFFA7AEBF), textMuted = Color(0xFF8B93A6), icon = Color(0xFF6B748A),
    )
}

/** The palette with another accent. Whatever is picked, it stays readable. */
fun FetchColors.accented(first: Color, second: Color?): FetchColors {
    val a = Contrast.legible(first)
    val b = second?.let { Contrast.legible(it) }
    // Whichever of near-black and near-white reads better on the chosen accent.
    val dark = Color(0xFF050505)
    val light = Color(0xFFF5F5F5)
    return copy(accent = a, accent2 = b, onAccent = if (Contrast.ratio(dark, a) >= Contrast.ratio(light, a)) dark else light)
}

/** Small, precise type. Sizes are deliberately below Material defaults. */
@Immutable
data class FetchType(
    val display: TextStyle = TextStyle(fontFamily = Geist, fontWeight = FontWeight(500), fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.02).em),
    val title: TextStyle = TextStyle(fontFamily = Geist, fontWeight = FontWeight(500), fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.01).em),
    val body: TextStyle = TextStyle(fontFamily = Geist, fontWeight = FontWeight(400), fontSize = 13.sp, lineHeight = 19.sp),
    val bodyStrong: TextStyle = TextStyle(fontFamily = Geist, fontWeight = FontWeight(500), fontSize = 13.sp, lineHeight = 19.sp),
    val small: TextStyle = TextStyle(fontFamily = Geist, fontWeight = FontWeight(400), fontSize = 12.sp, lineHeight = 17.sp),
    val label: TextStyle = TextStyle(fontFamily = Geist, fontWeight = FontWeight(500), fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.01.em),
    val meta: TextStyle = TextStyle(fontFamily = GeistMono, fontWeight = FontWeight(400), fontSize = 10.sp, lineHeight = 13.sp, letterSpacing = 0.02.em),
    val mono: TextStyle = TextStyle(fontFamily = GeistMono, fontWeight = FontWeight(400), fontSize = 12.sp, lineHeight = 17.sp),
    val wordmark: TextStyle = TextStyle(fontFamily = GeistMono, fontWeight = FontWeight(500), fontSize = 12.sp, letterSpacing = 0.3.em),
)

fun FetchType.scaled(by: Float): FetchType {
    if (by == 1f) return this
    fun TextStyle.s() = copy(fontSize = fontSize * by, lineHeight = if (lineHeight.isSpecified) lineHeight * by else lineHeight)
    return FetchType(display.s(), title.s(), body.s(), bodyStrong.s(), small.s(), label.s(), meta.s(), mono.s(), wordmark)
}

/** Whether decorations may move. */
val LocalMotion = staticCompositionLocalOf { true }

/** The app is locked. Sheets and pictures are windows of their own and would lie over the lock, so they wait behind it. */
val LocalLocked = compositionLocalOf { false }

val LocalFetchColors = staticCompositionLocalOf { FetchColors() }
val LocalFetchType = staticCompositionLocalOf { FetchType() }

object Fetch {
    val colors: FetchColors @Composable get() = LocalFetchColors.current
    val type: FetchType @Composable get() = LocalFetchType.current
}

@Composable
fun FetchTheme(
    accent: Color = Color(0xFFEDEDED),
    accent2: Color? = null,
    tone: Tone = Tone.BLACK,
    textScale: Float = 1f,
    motion: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = remember(accent, accent2, tone) { toneColors(tone).accented(accent, accent2) }
    val type = remember(textScale) { FetchType().scaled(textScale) }
    val scheme = remember(colors) {
        darkColorScheme(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            background = colors.bg,
            onBackground = colors.text,
            surface = colors.surface,
            onSurface = colors.text,
            surfaceVariant = colors.surfaceHigh,
            onSurfaceVariant = colors.textSecondary,
            surfaceContainer = colors.surface,
            surfaceContainerHigh = colors.surfaceHigh,
            surfaceContainerHighest = colors.surfaceHighest,
            outline = colors.stroke,
            outlineVariant = colors.hairline,
            error = colors.danger,
        )
    }
    CompositionLocalProvider(LocalFetchColors provides colors, LocalFetchType provides type, LocalMotion provides motion) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** Everything inside wears other colours, for instance those of a server. 0 keeps the app's own. */
@Composable
fun AccentScope(accent: Long, accent2: Long = 0, content: @Composable () -> Unit) {
    if (accent == 0L) return content()
    val c = Fetch.colors
    val mine = remember(c, accent, accent2) { c.accented(Color(accent), accent2.takeIf { it != 0L }?.let { Color(it) }) }
    CompositionLocalProvider(LocalFetchColors provides mine, content = content)
}
