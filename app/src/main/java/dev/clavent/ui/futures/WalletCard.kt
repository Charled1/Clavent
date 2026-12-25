package dev.clavent.ui.futures

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.futures.FuturesEnv
import dev.clavent.futures.PaperPortfolio
import dev.clavent.futures.Position
import dev.clavent.futures.WalletRead
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Wallet card on the Futures screen: the real and demo balances read from Binance (only for a saved key), and the
 * paper engine's own result. Paper trades never reach Binance, so the demo wallet does not show them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WalletCard(
    app: ClaventApp,
    paper: PaperPortfolio,
    refresh: Int,
    useTestnet: Boolean,
    active: WalletRead?,
    onDismiss: () -> Unit,
) {
    // The summary already reads the selected environment. Fetch only the other wallet on expansion.
    val other by androidx.compose.runtime.key(useTestnet) {
        produceState<WalletRead?>(null, refresh) {
            value = withContext(Dispatchers.IO) {
                val env = if (useTestnet) FuturesEnv.REAL else FuturesEnv.DEMO
                val url = if (useTestnet) REAL_URL else DEMO_URL
                app.futures.client.wallet(url, app.futuresSettings.credentials(env))
            }
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Cp.colors.bgBase,
    ) {
        WalletDetails(if (useTestnet) other else active, if (useTestnet) active else other, paper) {
            PaperResetButton(app)
        }
    }
}

@Composable
internal fun WalletDetails(
    real: WalletRead?,
    demo: WalletRead?,
    paper: PaperPortfolio,
    reset: @Composable () -> Unit,
) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.page, vertical = Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Text(stringResource(R.string.futures_wallet_title), style = MaterialTheme.typography.titleLarge, color = c.labelPrimary)
        WalletLine(stringResource(R.string.futures_wallet_real), real)
        WalletLine(stringResource(R.string.futures_wallet_demo), demo)
        WalletSection(stringResource(R.string.futures_wallet_paper), usdt(paper.balance)) {
            Text(
                stringResource(R.string.futures_wallet_paper_value, usdt(paper.start), usdt(paper.free)),
                style = MaterialTheme.typography.bodyMedium,
                color = if (paper.exhausted) c.warn else c.labelSecondary,
            )
            Text(
                stringResource(R.string.futures_wallet_counts, paper.open, paper.pending, paper.closed),
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelSecondary,
            )
        }
        Text(stringResource(R.string.futures_wallet_note), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        reset()
    }
}

@Composable
private fun WalletSection(
    label: String,
    amount: String?,
    content: @Composable () -> Unit,
) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().clip(Radius.lg).panelFill().panelLine(Radius.lg).padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, Modifier.padding(end = Space.sm), style = MaterialTheme.typography.titleMedium, color = c.accentText)
            if (amount != null) Text(amount, style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        }
        content()
    }
}

@Composable
internal fun rememberPaperPortfolio(
    app: ClaventApp,
    positions: List<Position>,
): PaperPortfolio {
    val start by app.futuresSettings.paperStart.collectAsState()
    val resetAt by app.futuresSettings.paperResetAt.collectAsState()
    val leverage = app.futuresSettings.rules.value.leverage
    return remember(positions, start, resetAt, leverage) { PaperPortfolio.of(positions, start.toDouble(), resetAt, leverage) }
}

/** Starts the virtual portfolio over at its full limit, after one question. */
@Composable
internal fun PaperResetButton(app: ClaventApp) {
    var asking by remember { mutableStateOf(false) }
    TextButton(onClick = { asking = true }) { Text(stringResource(R.string.futures_paper_reset)) }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(R.string.futures_paper_reset)) },
        text = { Text(stringResource(R.string.futures_paper_reset_detail)) },
        confirmButton = {
            TextButton(
                onClick = {
                    app.futuresSettings.resetPaper(System.currentTimeMillis())
                    asking = false
                },
            ) { Text(stringResource(R.string.futures_paper_reset)) }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.cockpit_dismiss)) } },
    )
}

/** Shown while the virtual portfolio has no room for another trade. */
@Composable
internal fun PaperExhausted(app: ClaventApp) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.xs)) {
        Text(stringResource(R.string.futures_paper_exhausted), style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
        PaperResetButton(app)
    }
}

@Composable
private fun WalletLine(
    label: String,
    read: WalletRead?,
) {
    val c = Cp.colors
    val (text, error) =
        when (read) {
            null -> stringResource(R.string.futures_wallet_loading) to false
            is WalletRead.Ok ->
                stringResource(
                    R.string.futures_wallet_value,
                    usdt(read.account.availableBalance),
                    usdt(read.account.totalUnrealizedProfit, signed = true),
                ) to false
            WalletRead.NoKey -> stringResource(R.string.futures_key_status_none) to false
            is WalletRead.Refused ->
                stringResource(if (read.code == -1022) R.string.futures_key_bad_signature else R.string.futures_key_not_accepted) to true
            WalletRead.Failed -> stringResource(R.string.futures_wallet_failed) to true
        }
    WalletSection(label, (read as? WalletRead.Ok)?.account?.let { usdt(it.marginBalance) }) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = if (error) c.error else c.labelSecondary)
    }
}

private fun usdt(
    value: Double,
    signed: Boolean = false,
): String = (if (signed && value > 0) "+" else "") + "%.2f".format(value)

/** The same hosts FuturesSettings uses for each environment. */
