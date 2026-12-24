package dev.clavent.ui.theme

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Screens draw switches, buttons, filter chips and cards through the shared Cp components, so one change restyles the
 * whole app and no screen drifts back to the Material defaults (square chips, purple switches, borderless cards).
 */
class OneDesignLanguageTest {
    private val raw =
        listOf(
            "Switch", "Button", "OutlinedButton", "FilledTonalButton", "ElevatedButton",
            "FilterChip", "AssistChip", "InputChip", "SuggestionChip",
            "Card", "ElevatedCard", "OutlinedCard", "Slider",
        )

    private fun screens() =
        File("src/main/java/dev/clavent").walkTopDown()
            .filter { it.isFile && it.extension == "kt" && "/ui/theme/" !in it.invariantSeparatorsPath }

    @Test fun `screens use the shared controls instead of raw material ones`() {
        val use = Regex("""androidx\.compose\.material3\.(${raw.joinToString("|")})\b(?!\w)""")
        val offenders =
            screens().flatMap { file ->
                use.findAll(file.readText()).map { "${file.name}: ${it.groupValues[1]}" }.distinct()
            }.toList()
        assertTrue("raw Material controls:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    @Test fun `a card's heading never stands alone in a spaced column`() {
        // A bare SectionHeader adds the column's gap to its own, so headings sat at different distances from their cards.
        val offenders =
            File("src/main/java/dev/clavent/ui/settings").walkTopDown()
                .filter { it.isFile && it.name != "StitchLayout.kt" && Regex("""(?<!fun )SectionHeader\(""").containsMatchIn(it.readText()) }
                .map { it.name }.toList()
        assertTrue("use Group or TitledSection in $offenders", offenders.isEmpty())
    }

    @Test fun `text on the accent colour uses the accent's own on-colour`() {
        // White on the dark theme's light violet is 2.7:1; onAccent is dark there and white in the light theme.
        val wrong = Regex("""c\.accent\b[^\n]*\n?[^\n]*onBrand|-> c\.accent to c\.onBrand|background\(Cp\.colors\.accent\)[^\n]*\n[^\n]*\n\s*color = Cp\.colors\.onBrand""")
        val offenders = screens().filter { wrong.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertTrue("onBrand painted on accent in $offenders", offenders.isEmpty())
    }
}
