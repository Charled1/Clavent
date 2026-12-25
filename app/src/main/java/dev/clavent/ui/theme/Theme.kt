package dev.clavent.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.clavent.settings.AppSettings

/**
 * Clavent design tokens (2.0/Stitch): calm grey page and white cards in light; night #0F0E17 page,
 * #1A1926/#222031 surfaces, #2A2638 borders and violet #A78BFA accent in dark. Label and semantic
 * colours are tuned so every text token meets WCAG 4.5:1 on every surface (see ContrastTest).
 */

private const val LIGHT_LABEL_SECONDARY_HEX = 0xFF585D64L
private const val LIGHT_LABEL_TERTIARY_HEX = 0xFF60656CL
private const val LIGHT_LABEL_CAPTION_HEX = 0xFF666B72L
private const val LIGHT_INFO_HEX = 0xFF1D4ED8L
private const val LIGHT_SUCCESS_HEX = 0xFF127A38L
private const val LIGHT_WARN_HEX = 0xFF9A5B00L
private const val LIGHT_ERROR_HEX = 0xFFC81E1EL
private const val DARK_LABEL_CAPTION_HEX = 0xFF8C889EL
private const val DARK_BG_BASE_HEX = 0xFF0F0E17L
private const val DARK_BG_LAYER1_HEX = 0xFF1A1926L
private const val DARK_BG_LAYER2_HEX = 0xFF222031L
private const val DARK_BORDER_HEX = 0xFF2A2638L
private const val DARK_ACCENT_HEX = 0xFFA78BFAL
private const val DARK_ACCENT_SOFT_HEX = 0xFF282036L
private const val DARK_ACCENT_TEXT_HEX = 0xFFC4B5FDL

@Immutable
data class CpColors(
    val isDark: Boolean,
    val labelPrimary: Color,
    val labelSecondary: Color,
    val labelTertiary: Color,
    val labelCaption: Color,
    val bgBase: Color,
    val bgLayer1: Color,
    val bgLayer2: Color,
    val bgModule: Color,
    val bubble: Color,
    val input: Color,
    val selector: Color,
    val codeBlock: Color,
    val border: Color,
    val borderStrong: Color,
    val brand: Color,
    val onBrand: Color,
    val accent: Color,
    /** Text and icons on an [accent] fill: white on the light indigo, near-black on the dark theme's light violet. */
    val onAccent: Color,
    val accentSoft: Color,
    val accentText: Color,
    val info: Color,
    val success: Color,
    val warn: Color,
    val error: Color,
    /** Health band (Settings) background and text. */
    val warnSoft: Color,
    val onWarnSoft: Color,
)

val LightCp =
    CpColors(
        isDark = false,
        labelPrimary =
            Color(
                0xFF0F1115,
            ),
        labelSecondary = Color(LIGHT_LABEL_SECONDARY_HEX), labelTertiary = Color(LIGHT_LABEL_TERTIARY_HEX),
        labelCaption = Color(LIGHT_LABEL_CAPTION_HEX),
        bgBase = Color(0xFFF3F4F6), bgLayer1 = Color(0xFFFFFFFF), bgLayer2 = Color(0xFFFFFFFF), bgModule = Color(0xFFEEF0F2),
        bubble = Color(0xFFFFFFFF), input = Color(0xFFFFFFFF), selector = Color(0xFFEEF0F2), codeBlock = Color(0xFFF9FAFB),
        border = Color(0xFFEEF0F2), borderStrong = Color(0x29000000),
        brand =
            Color(
                0xFF0F1115,
            ),
        onBrand = Color(0xFFFFFFFF), accent = Color(0xFF4F5BD5), onAccent = Color(0xFFFFFFFF),
        accentSoft = Color(0xFFECEEFF), accentText = Color(0xFF3A44B0),
        info = Color(LIGHT_INFO_HEX), success = Color(LIGHT_SUCCESS_HEX),
        warn = Color(LIGHT_WARN_HEX), error = Color(LIGHT_ERROR_HEX),
        warnSoft = Color(0xFFFFF4E5), onWarnSoft = Color(0xFF8A4B00),
    )

private const val DARK_PRIMARY_HEX = 0xFFF3F2F8L
private const val DARK_SECONDARY_HEX = 0xFFD6D3E3L
private const val DARK_TERTIARY_HEX = 0xFF8C889EL
private const val DARK_BUBBLE_HEX = 0xFF251E38L
private const val DARK_BRAND_HEX = 0xFF5B21B6L
private const val DARK_SUCCESS_HEX = 0xFF34D399L
private const val DARK_WARN_HEX = 0xFFFBBF24L
private const val DARK_ERROR_HEX = 0xFFF87171L

val DarkCp =
    CpColors(
        isDark = true,
        labelPrimary =
            Color(
                DARK_PRIMARY_HEX,
            ),
        labelSecondary = Color(DARK_SECONDARY_HEX), labelTertiary = Color(DARK_TERTIARY_HEX),
        labelCaption = Color(DARK_LABEL_CAPTION_HEX),
        bgBase = Color(DARK_BG_BASE_HEX), bgLayer1 = Color(DARK_BG_LAYER1_HEX),
        bgLayer2 = Color(DARK_BG_LAYER2_HEX), bgModule = Color(DARK_BG_LAYER2_HEX),
        bubble = Color(DARK_BUBBLE_HEX), input = Color(DARK_BG_LAYER1_HEX),
        selector = Color(DARK_BG_LAYER2_HEX), codeBlock = Color(DARK_BG_BASE_HEX),
        border = Color(DARK_BORDER_HEX), borderStrong = Color(0x33FFFFFF),
        brand =
            Color(
                DARK_BRAND_HEX,
            ),
        onBrand = Color(0xFFFFFFFF), accent = Color(DARK_ACCENT_HEX), onAccent = Color(DARK_BG_BASE_HEX),
        accentSoft = Color(DARK_ACCENT_SOFT_HEX), accentText = Color(DARK_ACCENT_TEXT_HEX),
        info = Color(0xFF7AAAFF), success = Color(DARK_SUCCESS_HEX),
        warn = Color(DARK_WARN_HEX), error = Color(DARK_ERROR_HEX),
        warnSoft = Color(0xFF3A2A12), onWarnSoft = Color(0xFFF5B860),
    )

/** The corners of the look in use ([Looks]). */
object Radius {
    val sm get() = Looks.style.corners.sm
    val md get() = Looks.style.corners.md
    val lg get() = Looks.style.corners.lg
    val xl get() = Looks.style.corners.xl
    val panel get() = Looks.style.corners.panel

    /** A sheet that rises from the bottom. */
    val sheet get() = Looks.style.corners.sheet

    /** The user's chat bubble: a sharp top-end corner points at the sender. */
    val bubbleUser get() = Looks.style.corners.bubble
}

/** Text or icon colour for an arbitrary opaque [fill]: whichever of near-black and white gives at least 4.5:1. */
fun readableOn(fill: Color): Color = if (fill.luminance() > READABLE_SPLIT) DarkCp.bgBase else Color.White

private const val READABLE_SPLIT = 0.18f

/** A thin line, as thin as the look draws it. */
val Hairline get() = Looks.style.line

val LocalCp = staticCompositionLocalOf { LightCp }

object Cp {
    val colors: CpColors @Composable get() = LocalCp.current
}

private fun style(
    size: Int,
    line: Int,
    weight: Int = 400,
) = TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight))

// Display step of the 2.0 scale (Stitch hero numbers and screen titles), as constants (MagicNumber).
private const val DISPLAY_LARGE_SIZE = 40
private const val DISPLAY_LARGE_LINE = 48
private const val DISPLAY_MEDIUM_SIZE = 36
private const val DISPLAY_MEDIUM_LINE = 44
private const val DISPLAY_SMALL_LINE = 40
private const val HEADLINE_LARGE_LINE = 36
private const val BOLD_WEIGHT = 700

/**
 * One scale for every Material slot (2.0/Stitch): display = hero numbers and screen titles,
 * headline = section titles, title = row/card titles, body = reading text,
 * label = buttons and chips, labelSmall = captions. Existing slots keep their sizes.
 */
internal val CpTypography =
    Typography(
        displayLarge = style(DISPLAY_LARGE_SIZE, DISPLAY_LARGE_LINE, BOLD_WEIGHT),
        displayMedium = style(DISPLAY_MEDIUM_SIZE, DISPLAY_MEDIUM_LINE, BOLD_WEIGHT),
        displaySmall = style(32, DISPLAY_SMALL_LINE, BOLD_WEIGHT),
        headlineLarge = style(28, HEADLINE_LARGE_LINE, 600),
        headlineMedium = style(24, 32, 600),
        headlineSmall = style(20, 28, 600),
        titleLarge = style(18, 26, 600),
        titleMedium = style(16, 24, 500),
        titleSmall = style(14, 20, 500),
        bodyLarge = style(16, 26),
        bodyMedium = style(14, 22),
        bodySmall = style(13, 20),
        labelLarge = style(14, 20, 500),
        labelMedium = style(12, 16, 500),
        labelSmall = style(11, 14, 500),
    )

/** extraSmall shapes text fields, menus and snackbars: 12 dp, so a field matches the cards around it. */
private fun shapesOf() =
    Shapes(extraSmall = Radius.md, small = Radius.sm, medium = Radius.md, large = Radius.lg, extraLarge = Radius.panel)

/**
 * The Material scheme built from the Cp tokens. [CpColors.accent] is the primary colour, because Material paints
 * *text* with it (text buttons, focused field labels); the dark brand violet is far too dark for words.
 */
internal fun schemeOf(c: CpColors) =
    if (c.isDark) {
        darkColorScheme(
            primary = c.accent, onPrimary = c.onAccent, primaryContainer = c.accentSoft, onPrimaryContainer = c.labelPrimary,
            secondary = c.accent, onSecondary = c.onAccent, secondaryContainer = c.accentSoft, onSecondaryContainer = c.labelPrimary,
            tertiary = c.accent, onTertiary = c.onAccent, tertiaryContainer = c.accentSoft, onTertiaryContainer = c.labelPrimary,
            background = c.bgBase, onBackground = c.labelPrimary, surface = c.bgBase, onSurface = c.labelPrimary,
            surfaceVariant = c.bgModule, onSurfaceVariant = c.labelSecondary, surfaceContainer = c.bgLayer1,
            surfaceContainerLow = c.bgLayer1, surfaceContainerHigh = c.bgLayer2, surfaceContainerHighest = c.bgModule,
            outline = c.borderStrong, outlineVariant = c.border, error = c.error, onError = c.bgBase,
            inverseSurface = LightCp.bgLayer1, inverseOnSurface = LightCp.labelPrimary, inversePrimary = LightCp.accent,
        )
    } else {
        lightColorScheme(
            primary = c.accent, onPrimary = c.onAccent, primaryContainer = c.accentSoft, onPrimaryContainer = c.labelPrimary,
            secondary = c.accent, onSecondary = c.onAccent, secondaryContainer = c.accentSoft, onSecondaryContainer = c.labelPrimary,
            tertiary = c.accent, onTertiary = c.onAccent, tertiaryContainer = c.accentSoft, onTertiaryContainer = c.labelPrimary,
            background = c.bgBase, onBackground = c.labelPrimary, surface = c.bgBase, onSurface = c.labelPrimary,
            surfaceVariant = c.bgModule, onSurfaceVariant = c.labelSecondary, surfaceContainer = c.bgLayer1,
            surfaceContainerLow = c.bgLayer1, surfaceContainerHigh = c.bgLayer2, surfaceContainerHighest = c.bgModule,
            outline = c.borderStrong, outlineVariant = c.border, error = c.error, onError = Color.White,
            inverseSurface = DarkCp.bgLayer2, inverseOnSurface = DarkCp.labelPrimary, inversePrimary = DarkCp.accent,
        )
    }

@Composable
fun ClaventTheme(
    theme: AppSettings.Theme,
    content: @Composable () -> Unit,
) {
    val dark =
        when (theme) {
            AppSettings.Theme.DARK -> true
            AppSettings.Theme.LIGHT -> false
            AppSettings.Theme.SYSTEM -> isSystemInDarkTheme()
        }
    val look = Looks.style
    val colors = look.colors(dark)
    CompositionLocalProvider(LocalCp provides colors) {
        MaterialTheme(colorScheme = schemeOf(colors), typography = look.type, shapes = shapesOf()) {
            // Text outside a Surface (overlays, bare dialogs) must not fall back to black on the night page.
            CompositionLocalProvider(LocalContentColor provides colors.labelPrimary, content = content)
        }
    }
}
