package dev.clavent.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.futures.VadeliSwitch
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.Space

/** The nightly window in which nothing makes a sound. */
internal data class QuietNight(
    val on: Boolean,
    val from: String,
    val to: String,
)

/** The one thing in the settings that waits for the user: what is wrong, what that means, and what solves it. */
internal class SettingsTrouble(
    val title: String,
    val text: String?,
    val action: String,
    val onAction: () -> Unit,
)

/** One subject of the settings home: how it stands now, and whether that needs a look. */
internal class HomeRow(
    val group: SettingsGroup,
    val detail: String?,
    val warn: Boolean = false,
)

internal class SettingsHomeUi(
    val trouble: SettingsTrouble?,
    val rows: List<HomeRow>,
    val paused: Boolean,
)

internal class SettingsHomeActs(
    val subject: (SettingsGroup) -> Unit = {},
    val area: (SettingsPage) -> Unit = {},
    val pause: (Boolean) -> Unit = {},
)

/** One sentence with one changeable word in it. */
internal class Said(
    val template: String,
    val word: SentenceWord,
)

/** [said] one after the other as one template: each sentence's own `%1$s` gets its place in the whole. */
internal fun inOneBreath(said: List<Said>): String = said.mapIndexed { i, s -> s.template.replace("%1\$s", "%${i + 1}\$s") }.joinToString(" ")

/**
 * Ayarlar (maketler-13): what waits for the user, the search, and one plain list of eight subjects, each saying how it
 * stands. While something is searched, [found] takes the list's place.
 */
@Composable
internal fun SettingsHomeView(
    ui: SettingsHomeUi,
    acts: SettingsHomeActs,
    found: (@Composable ColumnScope.() -> Unit)? = null,
    search: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (found == null) ui.trouble?.let { Trouble(it) }
        Column(Modifier.padding(top = Space.md, bottom = Space.sm)) { search() }
        if (found != null) {
            found()
        } else {
            ui.rows.forEachIndexed { i, row ->
                DoorLine(stringResource(row.group.title), row.detail, warn = row.warn, last = i == ui.rows.lastIndex) { acts.subject(row.group) }
            }
            Areas(acts.area)
            Column(Modifier.padding(top = Space.lg, bottom = Space.lg)) {
                VadeliSwitch(
                    stringResource(R.string.home_pause),
                    stringResource(if (ui.paused) R.string.home_paused else R.string.home_pause_desc),
                    ui.paused,
                    true,
                    acts.pause,
                )
            }
        }
    }
}

@Composable
private fun Trouble(trouble: SettingsTrouble) {
    Column(Modifier.testTag("settings-trouble").padding(bottom = Space.md)) {
        MoneyHeadline(trouble.title)
        if (trouble.text != null) MoneyText(trouble.text, Modifier.padding(bottom = Space.md))
        CpButton(trouble.action, trouble.onAction, primary = true)
    }
}

/** An area keeps its settings with itself; from here they are one word away. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Areas(onArea: (SettingsPage) -> Unit) =
    MoneySection(stringResource(R.string.home_areas)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
            SettingsPage.entries.filter { it.group == SettingsGroup.AREAS }.forEach { page ->
                MoneyGo(stringResource(areaName(page)), Modifier) { onArea(page) }
            }
        }
    }

/** An area's own name; its page may be called "... settings". */
internal fun areaName(page: SettingsPage): Int =
    when (page) {
        SettingsPage.FUTURES -> R.string.nav_futures
        SettingsPage.HEALTH -> R.string.thread_health
        SettingsPage.SPORTS -> R.string.thread_sports
        SettingsPage.AUTOMATION -> R.string.home_area_jobs
        else -> page.title
    }

/** One way in: its name, what is behind it, and the arrow. [warn] says something behind it needs a look. */
@Composable
internal fun DoorLine(
    title: String,
    detail: String?,
    warn: Boolean = false,
    last: Boolean = false,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = Space.sm)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = if (warn) c.warn else c.labelTertiary)
        }
        Icon(CpIcons.ChevronRight, null, Modifier.padding(start = Space.md).size(18.dp), tint = c.labelTertiary)
    }
    if (!last) HorizontalDivider(color = c.border)
}
