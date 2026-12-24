package dev.clavent.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyChoice
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

/**
 * Settings → Open-source licences (About): the bundled `assets/licenses.json` list grouped by licence.
 * A component opens where it stands with its licence and project address; the address leaves for the browser
 * (ACTION_VIEW) only from its own action. No WebView, no network while browsing the list.
 */
@Composable
fun LicensesPage() {
    val context = LocalContext.current
    val entries =
        remember {
            val json =
                runCatching {
                    context.assets.open("licenses.json").bufferedReader().use { it.readText() }
                }.getOrDefault("")
            parseLicenses(json)
        }
    LicensesContent(entries) { entry ->
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(entry.url))) }
    }
}

/** How many parts the app stands on, and one fold per licence with its components. */
@Composable
internal fun LicensesContent(
    entries: List<LicenseEntry>,
    onOpenUrl: (LicenseEntry) -> Unit,
) {
    val groups = remember(entries) { groupLicenses(entries) }
    Column {
        MoneyHeadline(pluralStringResource(R.plurals.lic_said, entries.size, entries.size))
        MoneyText(stringResource(R.string.licences_intro), Modifier.padding(bottom = Space.md))
        groups.forEach { group ->
            val count = group.entries.size
            DiagFold(group.license, pluralStringResource(R.plurals.lic_count, count, count), last = group == groups.last()) {
                group.entries.forEach { entry -> LicenseLine(entry) { onOpenUrl(entry) } }
            }
        }
    }
}

/** One component: its version, and its licence and project address once it is asked for. */
@Composable
private fun LicenseLine(
    entry: LicenseEntry,
    onOpenUrl: () -> Unit,
) {
    var open by remember(entry) { mutableStateOf(false) }
    val word = stringResource(if (open) R.string.lic_close else R.string.lic_look)
    MoneyLine(entry.name, entry.version, action = word, onAction = { open = !open }, onClick = { open = !open }, last = true)
    if (open) {
        MoneyChoice(stringResource(R.string.licences_license), entry.license)
        Text(entry.url, Modifier.padding(top = Space.xs), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
        MoneyGo(stringResource(R.string.licences_open_url), Modifier, onClick = onOpenUrl)
    }
    HorizontalDivider(color = Cp.colors.border)
}
