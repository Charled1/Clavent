package dev.clavent.ui.theme

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import dev.clavent.R

/** The brand's letters (SIL Open Font License, see NOTICE): Unbounded for titles and large numbers, Onest for the rest. */
@OptIn(ExperimentalTextApi::class)
object BrandFonts {
    private val WEIGHTS = listOf(400, 500, 600, 700, 800)

    private fun family(file: Int) = FontFamily(WEIGHTS.map { Font(file, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) })

    val title = family(R.font.unbounded)
    val text = family(R.font.onest)
}
