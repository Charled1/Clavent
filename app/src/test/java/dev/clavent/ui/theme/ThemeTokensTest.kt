package dev.clavent.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** Clavent visual language (2.0/Stitch): grey pages, white cards; night surfaces in dark. */
class ThemeTokensTest {
    @Test fun `light uses calm grey page with white cards and indigo accent`() {
        assertEquals(Color(0xFFF3F4F6), LightCp.bgBase)
        assertEquals(Color(0xFFFFFFFF), LightCp.bgLayer1)
        assertEquals(Color(0xFF4F5BD5), LightCp.accent)
        assertEquals(LightCp.bgLayer1, LightCp.bubble)
    }

    @Test fun `dark uses night page surfaces and violet accent`() {
        assertEquals(Color(0xFF0F0E17), DarkCp.bgBase)
        assertEquals(Color(0xFF1A1926), DarkCp.bgLayer1)
        assertEquals(Color(0xFFA78BFA), DarkCp.accent)
        assertEquals(Color(0xFF251E38), DarkCp.bubble)
        assertEquals(Color(0xFF5B21B6), DarkCp.brand)
    }

    @Test fun `warning band colors exist in both themes`() {
        assertEquals(Color(0xFFFFF4E5), LightCp.warnSoft)
        assertEquals(Color(0xFF8A4B00), LightCp.onWarnSoft)
        assertEquals(Color(0xFF3A2A12), DarkCp.warnSoft)
        assertEquals(Color(0xFFF5B860), DarkCp.onWarnSoft)
    }

    /** Hue in degrees and saturation (HSV) of an opaque color. */
    private fun hueSat(c: Color): Pair<Float, Float> {
        val r = c.red
        val g = c.green
        val b = c.blue
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val d = mx - mn
        if (d == 0f) return 0f to 0f
        val h =
            when (mx) {
                r -> 60f * (((g - b) / d) % 6f)
                g -> 60f * (((b - r) / d) + 2f)
                else -> 60f * (((r - g) / d) + 4f)
            }
        return ((h + 360f) % 360f) to (d / mx)
    }

    @Test fun `no orange accent left in palette`() {
        for (t in listOf(LightCp, DarkCp)) {
            for ((name, c) in listOf(
                "accent" to t.accent,
                "accentSoft" to t.accentSoft,
                "accentText" to t.accentText,
                "bubble" to t.bubble,
            )) {
                val (h, s) = hueSat(c)
                assertTrue("$name ${if (t.isDark) "dark" else "light"} is orange (h=$h s=$s)", !(h in 10f..40f && s > 0.15f))
            }
        }
    }

    @Test fun `screens do not hardcode colors`() {
        val offenders =
            File("src/main/java/dev/clavent/ui").walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .filter { "/theme/" !in it.invariantSeparatorsPath && "/futures/" !in it.invariantSeparatorsPath }
                .filter { "Color(0x" in it.readText() }
                .map { it.name }
                .toList()
        assertTrue("hardcoded colors in $offenders", offenders.isEmpty())
    }
}
