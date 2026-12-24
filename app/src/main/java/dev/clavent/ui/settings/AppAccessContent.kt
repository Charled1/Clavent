package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyText
import dev.clavent.policy.AccessLevel
import dev.clavent.ui.theme.Space

/**
 * Nereye bakabilirim (maketler-13): what happens in an app without a rule, the apps with one, and behind the rows the
 * other apps, the ones taken for a bank ([banks]) and the phone's own data. Stateless — [AppAccessPage] owns the store,
 * the editor dialog and the finance-exempt check.
 */
@Composable
internal fun AppAccessContent(
    standing: String,
    ruled: List<AppAccessRowUi>,
    others: List<AppAccessRowUi>,
    onOpen: (AppAccessRowUi) -> Unit,
    onRights: () -> Unit = {},
    banks: @Composable () -> Unit = {},
) {
    val openPage = LocalOpenSettingsPage.current
    Column {
        PageSaid(listOf(said(stringResource(R.string.rights_access), standing) { openPage(SettingsPage.SECURITY) }))
        MoneyText(stringResource(R.string.access_hint))
        Column(Modifier.padding(top = Space.md)) {
            ruled.forEach { row -> PlainLine(row.label, ruleSummary(row), stringResource(R.string.rights_edit)) { onOpen(row) } }
            if (others.isNotEmpty()) {
                PlainFold(stringResource(R.string.access_section_other), pluralStringResource(R.plurals.look_others, others.size, others.size)) {
                    others.forEachIndexed { i, row ->
                        PlainLine(row.label, null, stringResource(R.string.rights_rule), i == others.lastIndex) { onOpen(row) }
                    }
                }
            }
            banks()
            PlainDoor(stringResource(R.string.look_part_rights), stringResource(R.string.look_part_rights_text), last = true, onClick = onRights)
        }
    }
}

/** One app row as the App access screen shows it (Stitch 09). */
internal data class AppAccessRowUi(
    val packageName: String,
    val label: String,
    val locked: Boolean,
    val read: AccessLevel?,
    val tap: AccessLevel?,
    val send: AccessLevel?,
    val spanLabelRes: Int?,
    val hasRule: Boolean,
    val expired: Boolean,
)

@Composable
private fun ruleSummary(row: AppAccessRowUi): String {
    val parts =
        listOfNotNull(
            row.read?.let { stringResource(R.string.access_summary_read) + " " + levelWord(it) },
            row.tap?.let { stringResource(R.string.access_summary_tap) + " " + levelWord(it) },
            row.send?.let { stringResource(R.string.access_summary_send) + " " + levelWord(it) },
        )
    val span =
        if (row.spanLabelRes != null && row.spanLabelRes != R.string.access_span_default) {
            stringResource(row.spanLabelRes)
        } else {
            null
        }
    val locale = LocalConfiguration.current.locales[0]
    return (parts + listOfNotNull(span)).joinToString(", ") { it.lowercase(locale) }.replaceFirstChar { it.titlecase(locale) }
}

@Composable
private fun levelWord(l: AccessLevel): String =
    stringResource(
        when (l) {
            AccessLevel.ALLOW -> R.string.access_allow
            AccessLevel.ASK, AccessLevel.ASK_OUTWARD -> R.string.access_ask
            AccessLevel.OFF -> R.string.access_off
        },
    )
