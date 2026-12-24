package dev.clavent.ui.theme

import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The 2.0 type scale (Stitch): every Material slot defined, each family descending, captions smallest. */
class TypographyScaleTest {
    private fun sizes(vararg styles: androidx.compose.ui.text.TextStyle) = styles.map { it.fontSize.value }

    private fun descending(
        name: String,
        vararg styles: androidx.compose.ui.text.TextStyle,
    ) {
        val values = sizes(*styles)
        assertTrue(name, values.zipWithNext().all { (a, b) -> a > b })
    }

    @Test fun `every family descends and lines fit their size`() {
        val t = CpTypography
        descending("display", t.displayLarge, t.displayMedium, t.displaySmall)
        descending("headline", t.headlineLarge, t.headlineMedium, t.headlineSmall)
        descending("title", t.titleLarge, t.titleMedium, t.titleSmall)
        descending("body", t.bodyLarge, t.bodyMedium, t.bodySmall)
        descending("label", t.labelLarge, t.labelMedium, t.labelSmall)
        val all =
            listOf(
                t.displayLarge, t.displayMedium, t.displaySmall,
                t.headlineLarge, t.headlineMedium, t.headlineSmall,
                t.titleLarge, t.titleMedium, t.titleSmall,
                t.bodyLarge, t.bodyMedium, t.bodySmall,
                t.labelLarge, t.labelMedium, t.labelSmall,
            )
        assertTrue("line height below font size", all.all { it.lineHeight.value >= it.fontSize.value })
    }

    @Test fun `display step matches the stitch hero sizes`() {
        assertEquals(40f, CpTypography.displayLarge.fontSize.value)
        assertEquals(48f, CpTypography.displayLarge.lineHeight.value)
        assertEquals(FontWeight.Bold, CpTypography.displayLarge.fontWeight)
        assertEquals(32f, CpTypography.displaySmall.fontSize.value)
        assertEquals(28f, CpTypography.headlineLarge.fontSize.value)
    }

    @Test fun `caption is the smallest text and labels are medium weight`() {
        val t = CpTypography
        assertEquals(11f, t.labelSmall.fontSize.value)
        assertEquals(FontWeight.Normal, t.bodyLarge.fontWeight)
        assertEquals(FontWeight.Medium, t.labelLarge.fontWeight)
        assertEquals(FontWeight.SemiBold, t.headlineMedium.fontWeight)
    }
}
