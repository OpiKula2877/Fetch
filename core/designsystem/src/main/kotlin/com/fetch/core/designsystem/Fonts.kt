package com.fetch.core.designsystem

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, weight: Int) =
    Font(res, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

val Geist = FontFamily(
    variable(R.font.geist, 400),
    variable(R.font.geist, 500),
    variable(R.font.geist, 600),
)

/** Only for words on a story: thinner and heavier than anything else in Fetch. */
val GeistExtremes = FontFamily(
    variable(R.font.geist, 200),
    variable(R.font.geist, 900),
)

val GeistMono = FontFamily(
    variable(R.font.geist_mono, 400),
    variable(R.font.geist_mono, 500),
)

// For words on a story. They end up in a picture, so every device may use what it has.
val Narrow = FontFamily(Font(DeviceFontFamilyName("sans-serif-condensed"), FontWeight.Bold))
val Bookish: FontFamily = FontFamily.Serif
val Handwritten: FontFamily = FontFamily.Cursive
