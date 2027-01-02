package dev.clavent.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.clavent.settings.AppSettings.Look

/** One look of the whole app: its colours by night and by day, its corners, its lines and its letters. */
class LookStyle(
    val light: CpColors,
    val dark: CpColors,
    val corners: Corners,
    val type: Typography,
    val line: Dp = 0.5.dp,
    /** Panels stand out by a drawn line, not by their fill alone. */
    val drawn: Boolean = false,
    private val glassLight: Glass? = null,
    private val glassDark: Glass? = null,
) {
    fun colors(dark: Boolean) = if (dark) this.dark else light

    fun glass(dark: Boolean) = if (dark) glassDark else glassLight
}

class Corners(
    sm: Int,
    md: Int,
    lg: Int,
    xl: Int,
    panel: Int,
    /** The corner of the user's bubble that points at the sender. */
    point: Int,
) {
    val sm = RoundedCornerShape(sm.dp)
    val md = RoundedCornerShape(md.dp)
    val lg = RoundedCornerShape(lg.dp)
    val xl = RoundedCornerShape(xl.dp)
    val panel = RoundedCornerShape(panel.dp)
    val sheet = RoundedCornerShape(topStart = panel.dp, topEnd = panel.dp)
    val bubble = RoundedCornerShape(lg.dp, point.dp, lg.dp, lg.dp)
}

/** The look in use. Settings change it; every screen, sheet and overlay follows. */
object Looks {
    var now by mutableStateOf(Look.CLAVENT)

    val style: LookStyle get() = of(now)

    fun of(look: Look): LookStyle =
        when (look) {
            Look.CLAVENT -> clavent
            Look.GLASS -> glass
            Look.PLAIN -> plain
            Look.NOTEBOOK -> notebook
            Look.CONTRAST -> contrast
        }

    /** Matt navy, bone letters and one soft yellow light: calm at night, the same calm on paper by day. */
    private val clavent by lazy {
        LookStyle(
            light =
                LightCp.copy(
                    labelPrimary = Color(0xFF171C33), labelSecondary = Color(0xFF434A63), labelTertiary = Color(0xFF525972), labelCaption = Color(0xFF525972),
                    bgBase = Color(0xFFF1EEE6), bgLayer1 = Color(0xFFFBFAF5), bgLayer2 = Color(0xFFFBFAF5), bgModule = Color(0xFFE7E3D8),
                    bubble = Color(0xFFE3E4EE), input = Color(0xFFFBFAF5), selector = Color(0xFFE7E3D8), codeBlock = Color(0xFFF6F4ED),
                    border = Color(0xFFDDD8CB), brand = Color(0xFF2C3765), accent = Color(0xFF2C3765), onAccent = Color(0xFFF4F0E4),
                    accentSoft = Color(0xFFE3E4EE), accentText = Color(0xFF2C3765), info = Color(0xFF1F4F7A), success = Color(0xFF1F5F4C),
                    warn = Color(0xFF6F4700), error = Color(0xFF9E2A20), warnSoft = Color(0xFFF3E6CC), onWarnSoft = Color(0xFF5E3C00),
                ),
            dark =
                DarkCp.copy(
                    labelPrimary = Color(0xFFE4E0D5), labelSecondary = Color(0xFFC5CADC), labelTertiary = Color(0xFFAFB6CE), labelCaption = Color(0xFFAFB6CE),
                    bgBase = Color(0xFF1B2138), bgLayer1 = Color(0xFF262D4A), bgLayer2 = Color(0xFF2B3352), bgModule = Color(0xFF313A5E),
                    bubble = Color(0xFF333C62), input = Color(0xFF262D4A), selector = Color(0xFF313A5E), codeBlock = Color(0xFF11152A),
                    border = Color(0xFF39426A), brand = Color(0xFF39426A), accent = Color(0xFFE6CF86), onAccent = Color(0xFF11152A),
                    accentSoft = Color(0xFF3A3B4C), accentText = Color(0xFFE6CF86), info = Color(0xFFA3C4DF), success = Color(0xFF8CCBB8),
                    warn = Color(0xFFE8BC6E), error = Color(0xFFF5A79D), warnSoft = Color(0xFF4A3A1E), onWarnSoft = Color(0xFFFFF4DC),
                ),
            corners = Corners(10, 16, 22, 26, 30, 6),
            type =
                CpTypography.each { size, s ->
                    if (size >= TITLE) s.copy(fontFamily = BrandFonts.title, fontWeight = FontWeight(HEAVY), letterSpacing = (-0.01).em) else s.copy(fontFamily = BrandFonts.text)
                },
        )
    }

    /** Coloured light behind clear panels with a lit edge. */
    private val glass by lazy {
        LookStyle(
            light =
                LightCp.copy(
                    labelPrimary = Color(0xFF0E1420), labelSecondary = Color(0xFF3A4352), labelTertiary = Color(0xFF465062), labelCaption = Color(0xFF465062),
                    bgBase = Color(0xFFEFF4FA), bgLayer1 = Color(0xFFFAFCFF), bgLayer2 = Color(0xFFFFFFFF), bgModule = Color(0xFFE4ECF5),
                    bubble = Color(0xFFD5E8FF), input = Color(0xFFFAFCFF), selector = Color(0xFFE4ECF5), codeBlock = Color(0xFFF7FAFD),
                    border = Color(0xFFD6E0EB), brand = Color(0xFF0B5CC4), accent = Color(0xFF0B5CC4), accentSoft = Color(0xFFD9E9FC),
                    accentText = Color(0xFF064A9F), info = Color(0xFF064A9F), success = Color(0xFF07552B), warn = Color(0xFF693D00), error = Color(0xFF9E1218),
                ),
            dark =
                DarkCp.copy(
                    labelPrimary = Color(0xFFF6F9FF), labelSecondary = Color(0xFFDCE4F0), labelTertiary = Color(0xFFC3CEDF), labelCaption = Color(0xFFC3CEDF),
                    bgBase = Color(0xFF080C14), bgLayer1 = Color(0xFF172030), bgLayer2 = Color(0xFF1D283A), bgModule = Color(0xFF223047),
                    bubble = Color(0xFF17406F), input = Color(0xFF172030), selector = Color(0xFF223047), codeBlock = Color(0xFF0B111C),
                    border = Color(0xFF2F3F58), brand = Color(0xFF1268D6), accent = Color(0xFF85C2FF), onAccent = Color(0xFF05101F),
                    accentSoft = Color(0xFF133254), accentText = Color(0xFFA6D3FF), info = Color(0xFFA6D3FF), success = Color(0xFF5BE3B0),
                    warn = Color(0xFFFFC954), error = Color(0xFFFFBAB6),
                ),
            corners = Corners(10, 16, 22, 26, 32, 8),
            type = CpTypography,
            glassLight =
                Glass(
                    listOf(Light(Color(0xA67CC0FF), 0.95f, 0.04f, 1.1f), Light(Color(0x8CFFC9A8), 0f, 0.42f, 0.9f), Light(Color(0x997FE3CF), 0.8f, 1f, 1.1f)),
                    top = Color(0xB3FFFFFF),
                    bottom = Color(0x73FFFFFF),
                    edgeLit = Color.White,
                    edge = Color(0x66A9BBD0),
                ),
            glassDark =
                Glass(
                    listOf(Light(Color(0x731F6BFF), 0.95f, 0.04f, 1.1f), Light(Color(0x4DE0567A), 0f, 0.42f, 0.9f), Light(Color(0x5915A999), 0.8f, 1f, 1.1f)),
                    top = Color(0x1FFFFFFF),
                    bottom = Color(0x12FFFFFF),
                    edgeLit = Color(0x73FFFFFF),
                    edge = Color(0x1FFFFFFF),
                ),
        )
    }

    /** Black or grey pages, one blue, tight letters. */
    private val plain by lazy {
        LookStyle(
            light =
                LightCp.copy(
                    labelPrimary = Color(0xFF1D1D1F), labelSecondary = Color(0xFF515154), labelTertiary = Color(0xFF626267), labelCaption = Color(0xFF626267),
                    bgBase = Color(0xFFF5F5F7), bgModule = Color(0xFFEBEBEF), bubble = Color(0xFFDCEBFC), selector = Color(0xFFEBEBEF),
                    codeBlock = Color(0xFFFAFAFC), border = Color(0xFFE3E3E8), brand = Color(0xFF0068D1), accent = Color(0xFF0062C4),
                    accentSoft = Color(0xFFE3EFFC), accentText = Color(0xFF0058B0), info = Color(0xFF0058B0), success = Color(0xFF0E6E33),
                    warn = Color(0xFF875000), error = Color(0xFFBE1519),
                ),
            dark =
                DarkCp.copy(
                    labelPrimary = Color(0xFFF5F5F7), labelSecondary = Color(0xFFD2D2D7), labelTertiary = Color(0xFFA1A1A6), labelCaption = Color(0xFFA1A1A6),
                    bgBase = Color(0xFF000000), bgLayer1 = Color(0xFF1C1C1E), bgLayer2 = Color(0xFF242426), bgModule = Color(0xFF2A2A2D),
                    bubble = Color(0xFF0C355F), input = Color(0xFF1C1C1E), selector = Color(0xFF2A2A2D), codeBlock = Color(0xFF111113),
                    border = Color(0xFF2E2E31), brand = Color(0xFF0068D1), accent = Color(0xFF5CB0FF), onAccent = Color(0xFF000000),
                    accentSoft = Color(0xFF0C2D4F), accentText = Color(0xFF86C5FF), info = Color(0xFF8CC4FF), error = Color(0xFFFF918A),
                ),
            corners = Corners(8, 12, 18, 22, 26, 6),
            type = CpTypography.each { size, s -> s.copy(letterSpacing = if (size >= BIG) (-0.02).em else (-0.01).em) },
        )
    }

    /** Pale paper, green ink and letters made for reading. */
    private val notebook by lazy {
        LookStyle(
            light =
                LightCp.copy(
                    labelPrimary = Color(0xFF17211B), labelSecondary = Color(0xFF414E46), labelTertiary = Color(0xFF525F57), labelCaption = Color(0xFF525F57),
                    bgBase = Color(0xFFF0F2EC), bgLayer1 = Color(0xFFFBFCF8), bgLayer2 = Color(0xFFFBFCF8), bgModule = Color(0xFFE4E9DF),
                    bubble = Color(0xFFDDEADC), input = Color(0xFFFBFCF8), selector = Color(0xFFE4E9DF), codeBlock = Color(0xFFF6F8F2),
                    border = Color(0xFFD9DFD3), brand = Color(0xFF1F5E43), accent = Color(0xFF1F5E43), accentSoft = Color(0xFFD8E8DB),
                    accentText = Color(0xFF17523A), info = Color(0xFF1C4A9C), success = Color(0xFF145C36), warn = Color(0xFF734400), error = Color(0xFFA81A1A),
                ),
            dark =
                DarkCp.copy(
                    labelPrimary = Color(0xFFEDF1EA), labelSecondary = Color(0xFFCDD5CC), labelTertiary = Color(0xFF9FAAA1), labelCaption = Color(0xFF9FAAA1),
                    bgBase = Color(0xFF101511), bgLayer1 = Color(0xFF191F1A), bgLayer2 = Color(0xFF1F2620), bgModule = Color(0xFF252D27),
                    bubble = Color(0xFF1E3528), input = Color(0xFF191F1A), selector = Color(0xFF252D27), codeBlock = Color(0xFF0C100D),
                    border = Color(0xFF2B342D), brand = Color(0xFF26724E), accent = Color(0xFF86CFA5), onAccent = Color(0xFF0B120D),
                    accentSoft = Color(0xFF1B3125), accentText = Color(0xFFA3DFBC), info = Color(0xFF93BBFF), error = Color(0xFFFF9A92),
                ),
            corners = Corners(4, 6, 8, 10, 16, 2),
            type = CpTypography.each { size, s -> if (size >= READ) s.copy(fontFamily = FontFamily.Serif) else s },
        )
    }

    /** Pure black and white, drawn lines and heavier letters, for the sun and for tired eyes. */
    private val contrast by lazy {
        LookStyle(
            light =
                LightCp.copy(
                    labelPrimary = Color.Black, labelSecondary = Color(0xFF1F1F1F), labelTertiary = Color(0xFF3A3A3A), labelCaption = Color(0xFF3A3A3A),
                    bgBase = Color.White, bgModule = Color(0xFFEFEFEF), bubble = Color(0xFFE8ECFF), selector = Color(0xFFEFEFEF), codeBlock = Color(0xFFF7F7F7),
                    border = Color(0xFF767676), borderStrong = Color.Black, brand = Color.Black, accent = Color(0xFF0030B8), accentSoft = Color(0xFFE0E7FF),
                    accentText = Color(0xFF0030B8), info = Color(0xFF0030B8), success = Color(0xFF005A22), warn = Color(0xFF6B3F00), error = Color(0xFFA00000),
                ),
            dark =
                DarkCp.copy(
                    labelPrimary = Color.White, labelSecondary = Color(0xFFE8E8E8), labelTertiary = Color(0xFFCFCFCF), labelCaption = Color(0xFFCFCFCF),
                    bgBase = Color.Black, bgLayer1 = Color(0xFF0A0A0A), bgLayer2 = Color(0xFF121212), bgModule = Color(0xFF1C1C1C),
                    bubble = Color(0xFF262626), input = Color(0xFF0A0A0A), selector = Color(0xFF1C1C1C), codeBlock = Color.Black,
                    border = Color(0xFF8A8A8A), borderStrong = Color.White, brand = Color(0xFFFFD60A), onBrand = Color.Black,
                    accent = Color(0xFFFFD60A), onAccent = Color.Black, accentSoft = Color(0xFF2E2800), accentText = Color(0xFFFFE04D),
                    info = Color(0xFF9CC8FF), success = Color(0xFF5CF0A0), warn = Color(0xFFFFC34D), error = Color(0xFFFFA39C),
                ),
            corners = Corners(4, 6, 8, 10, 14, 0),
            type = CpTypography.each { _, s -> s.copy(fontWeight = FontWeight(((s.fontWeight?.weight ?: 400) + 100).coerceAtMost(800))) },
            line = 1.5.dp,
            drawn = true,
        )
    }

    private const val BIG = 18f

    /** From this size on the wide brand letters are used; below it they are hard to read. */
    private const val TITLE = 20f
    private const val HEAVY = 700
    private const val READ = 16f
}

/** Every letter size changed by the same rule. */
private fun Typography.each(change: (Float, TextStyle) -> TextStyle): Typography {
    fun TextStyle.by() = change(fontSize.value, this)
    return Typography(
        displayLarge.by(), displayMedium.by(), displaySmall.by(), headlineLarge.by(), headlineMedium.by(), headlineSmall.by(),
        titleLarge.by(), titleMedium.by(), titleSmall.by(), bodyLarge.by(), bodyMedium.by(), bodySmall.by(),
        labelLarge.by(), labelMedium.by(), labelSmall.by(),
    )
}
