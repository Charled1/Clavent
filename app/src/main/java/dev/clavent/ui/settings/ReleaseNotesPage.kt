package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import dev.clavent.BuildConfig
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.searchAnchor

/**
 * Settings → Release notes: which release is installed, and the bundled notes (see [parseReleaseNotes]), the newest
 * open and the older ones folded under it.
 */
@Composable
fun ReleaseNotesPage() {
    val lines = stringArrayResource(R.array.release_notes_lines)
    val entries = remember { parseReleaseNotes(lines.toList()) }
    ReleaseNotesView(entries, BuildConfig.VERSION_NAME)
}

@Composable
internal fun ReleaseNotesView(
    entries: List<ReleaseEntry>,
    versionName: String,
) {
    val locale = LocalConfiguration.current.locales[0]
    val base = installedBaseVersion(versionName)
    val installed = releaseEntryForInstalled(entries, versionName)
    Column {
        MoneyHeadline(stringResource(R.string.release_notes_app_version, stringResource(R.string.app_name), base))
        val word = stringResource(R.string.release_notes_installed)
        val date = installed?.date?.let { formatReleaseDate(it, locale) }
        MoneyText(if (date == null) word else stringResource(R.string.rel_dated, word, date), Modifier.searchAnchor(word))
        entries.firstOrNull()?.let { newest ->
            val latest = stringResource(R.string.release_notes_latest)
            val day = newest.date?.let { formatReleaseDateShort(it, locale) }
            val said =
                when {
                    newest.version != base -> day
                    day == null -> latest
                    else -> stringResource(R.string.rel_dated, latest, day)
                }
            PlainSection(newest.version, said) { ReleaseNoteLines(newest.groups) }
        }
        val older = entries.drop(1)
        if (older.isNotEmpty()) {
            PlainSection(stringResource(R.string.rel_older)) {
                older.forEach { entry ->
                    DiagFold(entry.version, entry.date?.let { formatReleaseDateShort(it, locale) }, last = entry == older.last()) {
                        ReleaseNoteLines(entry.groups)
                    }
                }
            }
        }
    }
}

/** The notes under the word they belong to: what is new, what was fixed, what got safer. */
@Composable
private fun ReleaseNoteLines(groups: List<ReleaseNoteGroup>) {
    val c = Cp.colors
    groups.forEach { group ->
        val label = releaseCategoryLabel(group.category)
        Text(
            label,
            Modifier.searchAnchor(label).padding(top = Space.md, bottom = Space.xs),
            style = MaterialTheme.typography.labelLarge,
            color = c.labelSecondary,
        )
        group.notes.forEachIndexed { i, note ->
            Text(
                note,
                Modifier.searchAnchor(note).padding(vertical = Space.md),
                style = MaterialTheme.typography.bodyLarge,
                color = c.labelPrimary,
            )
            if (i < group.notes.lastIndex) HorizontalDivider(color = c.border)
        }
    }
}

/** The word a category goes by. */
@Composable
private fun releaseCategoryLabel(category: ReleaseNoteCategory): String =
    stringResource(
        when (category) {
            ReleaseNoteCategory.NEW -> R.string.release_notes_new
            ReleaseNoteCategory.FIXED -> R.string.release_notes_fixed
            ReleaseNoteCategory.SECURITY -> R.string.release_notes_security
        },
    )
