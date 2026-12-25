package dev.clavent.ui.futures

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.futures.FuturesEnv
import dev.clavent.futures.PaperPortfolio
import dev.clavent.futures.Position
import dev.clavent.futures.WalletRead
import dev.clavent.ui.settings.AskSheet
import dev.clavent.ui.settings.PlainAsk
import dev.clavent.ui.settings.PlainState
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What the accounts hold: the real and demo balances read from Binance (only for a saved key), and the virtual
 * account's own result. Virtual trades never reach Binance, so the demo account does not show them.
 */
@Composable
internal fun WalletSheet(
    app: ClaventApp,
    paper: PaperPortfolio,
    refresh: Int,
    useTestnet: Boolean,
    active: WalletRead?,
    onDismiss: () -> Unit,
) {
    // The summary already reads the selected environment. Fetch only the other wallet on expansion.
    val other by key(useTestnet) {
        produceState<WalletRead?>(null, refresh) {
            value =
                withContext(Dispatchers.IO) {
                    val env = if (useTestnet) FuturesEnv.REAL else FuturesEnv.DEMO
                    val url = if (useTestnet) REAL_URL else DEMO_URL
                    app.futures.client.wallet(url, app.futuresSettings.credentials(env))
                }
        }
    }
    AskSheet(stringResource(R.string.futures_wallet_title), onDismiss) {
        WalletLines(if (useTestnet) other else active, if (useTestnet) active else other, paper) { app.futuresSettings.resetPaper(System.currentTimeMillis()) }
    }
}

@Composable
internal fun WalletLines(
    real: WalletRead?,
    demo: WalletRead?,
    paper: PaperPortfolio,
    onReset: () -> Unit,
) {
    val cash = rememberCash()
    AccountLine(stringResource(R.string.futures_wallet_real), real)
    AccountLine(stringResource(R.string.futures_wallet_demo), demo)
    MoneyLine(
        stringResource(R.string.futures_wallet_paper),
        stringResource(R.string.futures_wallet_paper_value, cash.usd(paper.start), cash.usd(paper.free)) + " " +
            stringResource(R.string.futures_wallet_counts, paper.open, paper.pending, paper.closed),
        amount = cash.usd(paper.balance),
    )
    PaperReset(last = true, onReset)
    MoneyNote(stringResource(R.string.futures_wallet_note))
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

/** Starts the virtual account over at its full limit, after one question. */
@Composable
private fun PaperReset(
    last: Boolean,
    onReset: () -> Unit,
) = PlainAsk(
    stringResource(R.string.futures_paper_reset),
    stringResource(R.string.futures_paper_reset_detail),
    stringResource(R.string.futures_paper_reset_do),
    last = last,
    onConfirm = onReset,
)

/** Shown while the virtual account has no room for another trade. */
@Composable
internal fun PaperExhausted(app: ClaventApp) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.xs)) {
        Text(stringResource(R.string.futures_paper_exhausted), style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
        PaperReset(last = true) { app.futuresSettings.resetPaper(System.currentTimeMillis()) }
    }
}

/** An account at Binance: what it is worth, what is free, or why it could not be read. */
@Composable
private fun AccountLine(
    label: String,
    read: WalletRead?,
) {
    val cash = rememberCash()
    when (read) {
        null -> MoneyLine(label, stringResource(R.string.futures_wallet_loading))
        WalletRead.NoKey -> MoneyLine(label, stringResource(R.string.futures_key_status_none))
        WalletRead.Failed -> PlainState(label, stringResource(R.string.futures_wallet_failed), warn = true)
        is WalletRead.Refused ->
            PlainState(label, stringResource(if (read.code == -1022) R.string.futures_key_bad_signature else R.string.futures_key_not_accepted), warn = true)
        is WalletRead.Ok -> {
            val a = read.account
            val open = if (a.totalUnrealizedProfit == 0.0) "" else " " + stringResource(R.string.futures_wallet_running, cash.signed(a.totalUnrealizedProfit))
            MoneyLine(label, stringResource(R.string.futures_wallet_value, cash.usd(a.availableBalance)) + open, amount = cash.usd(a.marginBalance))
        }
    }
}
