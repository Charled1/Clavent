package dev.clavent.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.LocalSettingsFocus
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.searchAnchor
import java.text.DateFormat
import java.util.Date

/** The theme choices in the order the appearance page shows them: night, day, system (Stitch 29). */
val APPEARANCE_THEME_ORDER: List<AppSettings.Theme> =
    listOf(AppSettings.Theme.DARK, AppSettings.Theme.LIGHT, AppSettings.Theme.SYSTEM)

/** The label of one theme choice (the existing theme strings). */
fun appearanceThemeLabelRes(theme: AppSettings.Theme): Int =
    when (theme) {
        AppSettings.Theme.DARK -> R.string.theme_dark
        AppSettings.Theme.LIGHT -> R.string.theme_light
        AppSettings.Theme.SYSTEM -> R.string.theme_system
    }

private const val THUMB_DARK_BG_VALUE = 0xFF0F0E16L
private const val THUMB_DARK_BAR_VALUE = 0xFF1E1B29L
private const val THUMB_DARK_ACCENT_VALUE = 0xFFA78BFAL
private const val THUMB_LIGHT_BG_VALUE = 0xFFFFFFFFL
private const val THUMB_LIGHT_BAR_VALUE = 0xFFE7E7EC
private const val THUMB_LIGHT_ACCENT_VALUE = 0xFF4F5BD5

private val THUMB_DARK_BG = Color(THUMB_DARK_BG_VALUE)
private val THUMB_DARK_BAR = Color(THUMB_DARK_BAR_VALUE)
private val THUMB_DARK_ACCENT = Color(THUMB_DARK_ACCENT_VALUE)
private val THUMB_LIGHT_BG = Color(THUMB_LIGHT_BG_VALUE)
private val THUMB_LIGHT_BAR = Color(THUMB_LIGHT_BAR_VALUE)
private val THUMB_LIGHT_ACCENT = Color(THUMB_LIGHT_ACCENT_VALUE)

/** The words of the page's sentence. */
internal enum class LookWord { THEME, STYLE, LAUNCH }

/** The screens the app can open on, in the order they are offered. */
internal val LAUNCH_SCREENS = listOf(AppSettings.LaunchScreen.PERSONAL_AGENT, AppSettings.LaunchScreen.HOME)

/**
 * Görünüm ve yedek (maketler-13): the theme and the screen the app opens on as the words of one sentence, whether a
 * screen is shown before it is sent, and the doors to the backup and the export.
 */
@Composable
fun AppearancePage(app: ClaventApp) {
    val nav = LocalSettingsNav.current
    val theme by app.settings.theme.collectAsState()
    val look by app.settings.look.collectAsState()
    val launchScreen by app.settings.launchScreen.collectAsState()
    val showPreview by app.settings.screenLookShowPreview.collectAsState()
    val backupAt by app.settings.lastBackupAt.collectAsState()
    LookView(
        LookUi(theme, launchScreen, showPreview, backupAt, look),
        LookActs(app.settings::setTheme, app.settings::setLaunchScreen, app.settings::setScreenLookShowPreview, app::setLook) { nav.open(it) },
    )
}

internal class LookUi(
    val theme: AppSettings.Theme,
    val launch: AppSettings.LaunchScreen,
    /** A screen is shown to the user before it is sent. */
    val preview: Boolean,
    /** When the last backup was made here, 0 for never. */
    val backupAt: Long,
    val look: AppSettings.Look = AppSettings.Look.CLAVENT,
)

internal class LookActs(
    val theme: (AppSettings.Theme) -> Unit = {},
    val launch: (AppSettings.LaunchScreen) -> Unit = {},
    val preview: (Boolean) -> Unit = {},
    val look: (AppSettings.Look) -> Unit = {},
    val page: (SettingsPage) -> Unit = {},
)

/** The day of the last backup, or that there is none. */
@Composable
internal fun backupLine(at: Long): String =
    if (at == 0L) {
        stringResource(R.string.look_no_backup)
    } else {
        stringResource(R.string.look_backup_at, DateFormat.getDateInstance(DateFormat.LONG, LocalConfiguration.current.locales[0]).format(Date(at)))
    }

@Composable
internal fun LookView(
    ui: LookUi,
    acts: LookActs,
) {
    val launchTitle = stringResource(R.string.settings_launch_screen)
    val sought = LocalSettingsFocus.current == launchTitle
    var open by rememberSaveable { mutableStateOf(LookWord.LAUNCH.takeIf { sought }) }
    val close = { open = null }
    Column {
        PageSaid(
            listOf(
                said(stringResource(R.string.look_theme), stringResource(lookThemeWord(ui.theme))) { open = LookWord.THEME },
                said(stringResource(R.string.look_style), stringResource(lookName(ui.look))) { open = LookWord.STYLE },
                said(stringResource(R.string.look_launch), stringResource(lookLaunchWord(ui.launch))) { open = LookWord.LAUNCH },
            ),
            Modifier.searchAnchor(launchTitle),
        )
        PlainSwitch(stringResource(R.string.screen_look_preview_label), stringResource(R.string.screen_look_preview_desc), ui.preview, onChange = acts.preview)
        PlainDoor(stringResource(R.string.backup_page_title), backupLine(ui.backupAt)) { acts.page(SettingsPage.BACKUP) }
        PlainDoor(stringResource(R.string.export_title), stringResource(R.string.export_subtitle), last = true) { acts.page(SettingsPage.EXPORT) }
    }
    when (open) {
        LookWord.THEME -> AskSheet(stringResource(R.string.set_appearance), close) { ThemeChoiceRow(ui.theme, acts.theme) }
        LookWord.STYLE -> AskSheet(stringResource(R.string.look_style_title), close) { LookChoices(ui.look, Cp.colors.isDark, acts.look) }
        LookWord.LAUNCH -> AskSheet(launchTitle, close) { LaunchWays(ui.launch) {
            close()
            acts.launch(it)
        } }
        null -> Unit
    }
}

/** The screens the app can open on. */
@Composable
internal fun LaunchWays(
    chosen: AppSettings.LaunchScreen,
    onPick: (AppSettings.LaunchScreen) -> Unit,
) = LAUNCH_SCREENS.forEachIndexed { i, launch ->
    AskChoice(stringResource(lookLaunchWord(launch)).replaceFirstChar { it.uppercase() }, null, launch == chosen, last = i == LAUNCH_SCREENS.lastIndex) { onPick(launch) }
}

/** The theme as it stands in the sentence. */
internal fun lookThemeWord(theme: AppSettings.Theme): Int =
    when (theme) {
        AppSettings.Theme.DARK -> R.string.look_word_dark
        AppSettings.Theme.LIGHT -> R.string.look_word_light
        AppSettings.Theme.SYSTEM -> R.string.look_word_system
    }

/** The launch screen as it stands in the sentence. */
internal fun lookLaunchWord(launch: AppSettings.LaunchScreen): Int =
    when (launch) {
        AppSettings.LaunchScreen.PERSONAL_AGENT -> R.string.look_word_agent
        AppSettings.LaunchScreen.HOME -> R.string.look_word_home
    }

/** The page's one drawing: the three themes in small; the chosen one carries the accent border and label. */
@Composable
internal fun ThemeChoiceRow(
    selected: AppSettings.Theme,
    onPick: (AppSettings.Theme) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().selectableGroup().padding(vertical = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        APPEARANCE_THEME_ORDER.forEach { theme ->
            val label = stringResource(appearanceThemeLabelRes(theme))
            val isSelected = theme == selected
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.fillMaxWidth().height(64.dp).clip(Radius.lg).background(Cp.colors.bgModule)
                        .border(
                            if (isSelected) 2.dp else Hairline,
                            if (isSelected) Cp.colors.accent else Cp.colors.border,
                            Radius.lg,
                        )
                        .selectable(isSelected, role = Role.RadioButton) { onPick(theme) }
                        .searchAnchor(label),
                ) {
                    ThemeThumbArt(theme)
                }
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected) Cp.colors.accentText else Cp.colors.labelSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = Space.sm),
                )
            }
        }
    }
}

/** A miniature of the theme: the dark card, the light card, or the split system card. */
@Composable
private fun ThemeThumbArt(theme: AppSettings.Theme) {
    when (theme) {
        AppSettings.Theme.DARK -> Box(Modifier.fillMaxSize().background(THUMB_DARK_BG)) { ThumbBars(dark = true) }
        AppSettings.Theme.LIGHT -> Box(Modifier.fillMaxSize().background(THUMB_LIGHT_BG)) { ThumbBars(dark = false) }
        AppSettings.Theme.SYSTEM ->
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxSize().background(THUMB_DARK_BG)) { ThumbBars(dark = true) }
                Box(Modifier.weight(1f).fillMaxSize().background(THUMB_LIGHT_BG)) { ThumbBars(dark = false) }
            }
    }
}

@Composable
private fun ThumbBars(dark: Boolean) {
    val bar = if (dark) THUMB_DARK_BAR else THUMB_LIGHT_BAR
    val accent = if (dark) THUMB_DARK_ACCENT else THUMB_LIGHT_ACCENT
    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(20.dp).height(6.dp).clip(CircleShape).background(accent))
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(8.dp).clip(CircleShape).background(bar))
        }
        Box(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(bar))
        Box(Modifier.width(48.dp).height(10.dp).clip(CircleShape).background(bar))
    }
}
