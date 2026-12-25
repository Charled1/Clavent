package dev.clavent.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.clavent.settings.AppSettings.Look
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * Material widgets (text buttons, text-field focus, spinners, menus) take their colours from the Material scheme,
 * not from [CpColors]. Every pair they paint must be readable on every surface a screen or dialog uses.
 */
class MaterialSchemeContrastTest {
    private fun lum(color: Color): Double {
        val argb = color.toArgb()

        fun ch(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch((argb shr 16) and 0xFF) + 0.7152 * ch((argb shr 8) and 0xFF) + 0.0722 * ch(argb and 0xFF)
    }

    private fun ratio(
        fg: Color,
        bg: Color,
    ): Double {
        val (a, b) = listOf(lum(fg), lum(bg)).sortedDescending()
        return (a + 0.05) / (b + 0.05)
    }

    private fun check(
        name: String,
        colors: CpColors,
    ) {
        val s = schemeOf(colors)
        val surfaces =
            listOf(
                "background" to s.background,
                "surface" to s.surface,
                "surfaceContainerLow" to s.surfaceContainerLow,
                "surfaceContainer" to s.surfaceContainer,
                "surfaceContainerHigh" to s.surfaceContainerHigh,
                "surfaceContainerHighest" to s.surfaceContainerHighest,
            )
        val words = listOf("primary" to s.primary, "onSurface" to s.onSurface, "onSurfaceVariant" to s.onSurfaceVariant, "error" to s.error)
        val pairs =
            words.flatMap { (w, fg) -> surfaces.map { (b, bg) -> Triple("$w/$b", fg, bg) } } +
                listOf(
                    Triple("onPrimary/primary", s.onPrimary, s.primary),
                    Triple("onSecondary/secondary", s.onSecondary, s.secondary),
                    Triple("onTertiary/tertiary", s.onTertiary, s.tertiary),
                    Triple("onError/error", s.onError, s.error),
                    Triple("onPrimaryContainer/primaryContainer", s.onPrimaryContainer, s.primaryContainer),
                    Triple("onSecondaryContainer/secondaryContainer", s.onSecondaryContainer, s.secondaryContainer),
                    Triple("onTertiaryContainer/tertiaryContainer", s.onTertiaryContainer, s.tertiaryContainer),
                    Triple("inverseOnSurface/inverseSurface", s.inverseOnSurface, s.inverseSurface),
                    Triple("inversePrimary/inverseSurface", s.inversePrimary, s.inverseSurface),
                    Triple("onAccent/accent", colors.onAccent, colors.accent),
                )
        val weak = pairs.mapNotNull { (n, fg, bg) -> ratio(fg, bg).takeIf { it < 4.5 }?.let { "$name $n = ${"%.2f".format(it)}" } }
        assertTrue(weak.joinToString("\n"), weak.isEmpty())
    }

    @Test fun `text buttons and other material text are readable in the light theme`() = Look.entries.forEach { check("$it light", Looks.of(it).light) }

    @Test fun `text buttons and other material text are readable in the dark theme`() = Look.entries.forEach { check("$it dark", Looks.of(it).dark) }
}
