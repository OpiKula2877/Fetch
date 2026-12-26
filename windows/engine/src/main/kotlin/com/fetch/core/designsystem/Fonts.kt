package com.fetch.core.designsystem

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

private fun variable(name: String, weight: Int) =
    Font("font/$name.ttf", FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

val Geist = FontFamily(
    variable("geist", 400),
    variable("geist", 500),
    variable("geist", 600),
)

/** Only for words on a story: thinner and heavier than anything else in Fetch. */
val GeistExtremes = FontFamily(
    variable("geist", 200),
    variable("geist", 900),
)

val GeistMono = FontFamily(
    variable("geist_mono", 400),
    variable("geist_mono", 500),
)

// For words on a story, from what Windows has.
@OptIn(ExperimentalTextApi::class) val Narrow = FontFamily("Bahnschrift")
@OptIn(ExperimentalTextApi::class) val Bookish = FontFamily("Georgia")
@OptIn(ExperimentalTextApi::class) val Handwritten = FontFamily("Segoe Script")
