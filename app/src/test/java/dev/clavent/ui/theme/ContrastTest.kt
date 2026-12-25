package dev.clavent.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import dev.clavent.settings.AppSettings.Look
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * WCAG contrast of every text token on every surface it can sit on, in both themes.
 * Body/caption text (including the faint labelCaption and the semantic info/success/warn/error
 * colours when they carry words) needs 4.5:1; accent used as an icon or ring needs 3:1.
 * warnSoft, brand, accent and error are dedicated surfaces with their own on-colour, so they
 * are checked as pairs instead of generic surfaces.
 */
class ContrastTest {
    private fun lum(argb: Int): Double {
        fun ch(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch((argb shr 16) and 0xFF) + 0.7152 * ch((argb shr 8) and 0xFF) + 0.0722 * ch(argb and 0xFF)
    }

    private fun ratio(
        fg: Int,
        bg: Int,
    ): Double {
        val (a, b) = listOf(lum(fg), lum(bg)).sortedDescending()
        return (a + 0.05) / (b + 0.05)
    }

    private fun c(color: Color) = color.toArgb() and 0xFFFFFF

    private fun checkAll(
        theme: String,
        pairs: List<Triple<String, Color, Color>>,
        min: Double,
    ) {
        val failures =
            pairs.mapNotNull { (name, fg, bg) ->
                val r = ratio(c(fg), c(bg))
                if (r < min) "$theme $name = ${"%.2f".format(r)} < $min" else null
            }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** Surfaces copy can sit on; accentSoft included because the active chip paints text on it. */
    private fun surfaces(t: CpColors) =
        listOf(
            "bgBase" to t.bgBase,
            "bgLayer1" to t.bgLayer1,
            "bgLayer2" to t.bgLayer2,
            "bgModule" to t.bgModule,
            "bubble" to t.bubble,
            "input" to t.input,
            "selector" to t.selector,
            "codeBlock" to t.codeBlock,
            "accentSoft" to t.accentSoft,
        )

    /** Every token that carries words somewhere: labels, accent text and the semantic colours. */
    private fun textColors(t: CpColors) =
        listOf(
            "labelPrimary" to t.labelPrimary,
            "labelSecondary" to t.labelSecondary,
            "labelTertiary" to t.labelTertiary,
            "labelCaption" to t.labelCaption,
            "accentText" to t.accentText,
            "info" to t.info,
            "success" to t.success,
            "warn" to t.warn,
            "error" to t.error,
        )

    /** Filled-button and band pairs: on-colour on its own surface (the CpButton rules). */
    private fun dedicated(t: CpColors) =
        listOf(
            Triple("onBrand/brand", t.onBrand, t.brand),
            Triple("onWarnSoft/warnSoft", t.onWarnSoft, t.warnSoft),
            Triple("pillText/accent", t.onAccent, t.accent),
            Triple("dangerText/error", if (t.isDark) Color.Black else Color.White, t.error),
        )

    private fun checkTheme(
        theme: String,
        t: CpColors,
    ) {
        val textPairs =
            textColors(t).flatMap { (textName, fg) ->
                surfaces(t).map { (surfaceName, bg) -> Triple("$textName/$surfaceName", fg, bg) }
            }
        checkAll(theme, textPairs, 4.5)
        checkAll(theme, dedicated(t), 4.5)
        checkAll(theme, surfaces(t).map { (surfaceName, bg) -> Triple("accent/$surfaceName", t.accent, bg) }, 3.0)
    }

    /** Every light at its brightest, alone and between two, bare and under a panel's thickest and thinnest fill. */
    @Test fun `words stay readable where the glass look shines`() {
        for (dark in listOf(false, true)) {
            val style = Looks.of(Look.GLASS)
            val t = style.colors(dark)
            val glass = style.glass(dark)!!

            // No light reaches another's centre; halfway between two each has less than half its strength left.
            fun half(l: Light) = l.color.copy(alpha = l.color.alpha * 0.45f)
            val pages = glass.lights.map { it.color.compositeOver(t.bgBase) } + glass.lights.zipWithNext { a, b -> half(a).compositeOver(half(b).compositeOver(t.bgBase)) }
            val grounds = pages.flatMap { listOf(it, glass.top.compositeOver(it), glass.bottom.compositeOver(it)) }
            checkAll("glass dark=$dark", textColors(t).flatMap { (n, fg) -> grounds.map { Triple("$n on ${Integer.toHexString(c(it))}", fg, it) } }, 4.5)
        }
    }

    @Test fun `text pairs of every look meet wcag by day`() = Look.entries.forEach { checkTheme("$it light", Looks.of(it).light) }

    @Test fun `text pairs of every look meet wcag by night`() = Look.entries.forEach { checkTheme("$it dark", Looks.of(it).dark) }
}
