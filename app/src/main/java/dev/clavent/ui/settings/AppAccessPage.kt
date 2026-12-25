package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.policy.AccessLevel
import dev.clavent.policy.AccessSpan
import dev.clavent.policy.AppAccess
import dev.clavent.policy.AppAccessStore
import dev.clavent.policy.AppRule
import dev.clavent.policy.Hardline
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.ui.theme.Cp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ADR-0051 · Nereye bakabilirim: per app read / tap / send and how long. Banking apps are locked (hardline) and stand
 * in a fold of their own. A rule can only add a card or a refusal.
 */
@Composable
fun AppAccessPage(app: ClaventApp) {
    val context = LocalContext.current
    val store = remember { AppAccessStore.shared(context) }
    val rules by store.rules.collectAsState()
    val exempt by app.settings.financeExempt.collectAsState()
    val apps by produceState(emptyList<InstalledApps.App>()) {
        value =
            withContext(Dispatchers.IO) { runCatching { InstalledApps(context).launchable() }.getOrDefault(emptyList()) }
                .filter { it.packageName != context.packageName }
    }
    val sorted = remember(apps, rules) { apps.sortedWith(compareBy({ it.packageName !in rules }, { it.label.lowercase() })) }
    var editing by remember { mutableStateOf<InstalledApps.App?>(null) }
    val mode by app.settings.workMode.collectAsState()
    val full by app.approvals.fullActive.collectAsState()
    val standing =
        stringResource(
            when (approvalModeIndex(mode, full)) {
                1 -> R.string.rights_access_weighty
                2 -> R.string.rights_access_full
                else -> R.string.rights_access_ask
            },
        )
    val rows = sorted.map { a -> appAccessRowUi(a, rules[a.packageName], exempt, store) }
    val nav = LocalSettingsNav.current
    if (nav.part == SettingsPart.LOOK_RIGHTS) {
        PhoneRightsPart()
        return
    }
    AppAccessContent(
        standing = standing,
        ruled = rows.filter { it.hasRule && !it.locked },
        others = rows.filter { !it.hasRule && !it.locked },
        onOpen = { row -> editing = apps.firstOrNull { it.packageName == row.packageName } },
        onRights = { nav.openPart(SettingsPart.LOOK_RIGHTS) },
    ) { FinanceExemptions(app) }
    editing?.let { a ->
        AccessEditor(
            a.label,
            rules[a.packageName],
            onSave = { store.set(a.packageName, it) },
            onClear = { store.clear(a.packageName) },
            onClose = { editing = null },
        )
    }
}

@Composable
private fun AccessEditor(
    label: String,
    current: AppRule?,
    onSave: (AppRule) -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
) {
    var rule by remember { mutableStateOf(current ?: AppAccess.DEFAULT_RULE) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                LevelRow(R.string.access_read, rule.read, listOf(AccessLevel.ALLOW, AccessLevel.ASK, AccessLevel.OFF)) { rule = rule.copy(read = it) }
                LevelRow(R.string.access_tap, rule.tap, listOf(AccessLevel.ALLOW, AccessLevel.ASK, AccessLevel.OFF)) { rule = rule.copy(tap = it) }
                LevelRow(R.string.access_send, if (rule.send == AccessLevel.ALLOW) AccessLevel.ASK else rule.send, listOf(AccessLevel.ASK, AccessLevel.OFF)) { rule = rule.copy(send = it) }
                PlainPick(stringResource(R.string.access_span), AccessSpan.entries.map { stringResource(spanText(it)) }, rule.span.ordinal) {
                    rule = rule.copy(span = AccessSpan.entries[it])
                }
                Text(stringResource(R.string.access_span_note), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(rule)
                onClose()
            }) { Text(stringResource(R.string.access_save)) }
        },
        dismissButton = {
            Row {
                if (current != null) {
                    TextButton(onClick = {
                        onClear()
                        onClose()
                    }) { Text(stringResource(R.string.access_clear)) }
                }
                TextButton(onClick = onClose) { Text(stringResource(R.string.dialog_cancel)) }
            }
        },
    )
}

@Composable
private fun LevelRow(
    title: Int,
    value: AccessLevel,
    options: List<AccessLevel>,
    onPick: (AccessLevel) -> Unit,
) {
    PlainPick(stringResource(title), options.map { stringResource(levelText(it)) }, options.indexOfFirst { levelText(it) == levelText(value) }) {
        onPick(options[it])
    }
}

/** What the row shows: an expired rule asks everything; no rule shows the one shared default. */
private fun effectiveRule(
    rule: AppRule?,
    expired: Boolean,
): AppRule = if (expired) AppRule(AccessLevel.ASK, AccessLevel.ASK, AccessLevel.ASK) else rule ?: AppAccess.DEFAULT_RULE

private fun appAccessRowUi(
    a: InstalledApps.App,
    rule: AppRule?,
    exempt: Set<String>,
    store: AppAccessStore,
): AppAccessRowUi {
    val locked = a.packageName !in exempt && Hardline.isFinancialApp(a.packageName, a.label)
    val expired = rule != null && store.expired(rule)
    val eff = effectiveRule(rule, expired)
    return AppAccessRowUi(
        packageName = a.packageName,
        label = a.label,
        locked = locked,
        read = if (locked) null else eff.read,
        tap = if (locked) null else eff.tap,
        send =
            if (locked) {
                null
            } else if (eff.send == AccessLevel.ALLOW) {
                AccessLevel.ASK
            } else {
                eff.send
            },
        spanLabelRes =
            when {
                locked -> R.string.access_hardline
                rule == null -> R.string.access_span_default
                expired -> R.string.access_span_expired
                else -> spanText(rule.span)
            },
        hasRule = rule != null,
        expired = expired,
    )
}

private fun levelText(l: AccessLevel): Int =
    when (l) {
        AccessLevel.ALLOW -> R.string.access_allow
        AccessLevel.ASK, AccessLevel.ASK_OUTWARD -> R.string.access_ask
        AccessLevel.OFF -> R.string.access_off
    }

private fun spanText(s: AccessSpan): Int =
    when (s) {
        AccessSpan.ALWAYS -> R.string.access_span_always
        AccessSpan.SESSION -> R.string.access_span_session
        AccessSpan.HOUR -> R.string.access_span_hour
    }
