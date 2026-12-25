package dev.clavent.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyText
import dev.clavent.policy.Hardline
import dev.clavent.tools.apps.InstalledApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A new token for the phone tools; the old one stops working, so it asks first. */
@Composable
internal fun RotateTokenRow(onConfirm: () -> Unit) {
    PlainAsk(
        stringResource(R.string.rotate_token),
        stringResource(R.string.rotate_token_confirm),
        stringResource(R.string.rights_rotate),
        last = true,
        onConfirm = onConfirm,
    )
}

/** Apps the finance heuristic flags; the user may exempt ones that are not banking (expense trackers…). */
@Composable
internal fun FinanceExemptions(app: ClaventApp) {
    val context = LocalContext.current
    val exempt by app.settings.financeExempt.collectAsState()
    // Listing apps reads every label: off the main thread so the Security page opens without a stutter.
    val flagged by produceState(emptyList<InstalledApps.App>()) {
        value =
            withContext(Dispatchers.IO) {
                InstalledApps(context).launchable()
                    .filter { Hardline.isFinancialApp(it.packageName, it.label) }
            }
    }
    if (flagged.isEmpty()) return
    val closed = flagged.count { it.packageName !in exempt }
    PlainFold(stringResource(R.string.finance_exempt_title), pluralStringResource(R.plurals.look_banks, closed, closed)) {
        MoneyText(stringResource(R.string.finance_exempt_desc))
        flagged.forEachIndexed { i, a ->
            PlainSwitch(a.label, a.packageName, a.packageName in exempt, last = i == flagged.lastIndex) {
                app.settings.setFinanceExempt(a.packageName, it)
            }
        }
    }
}
