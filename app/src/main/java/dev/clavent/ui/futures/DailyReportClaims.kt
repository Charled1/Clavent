package dev.clavent.ui.futures

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import dev.clavent.R
import dev.clavent.futures.Hypothesis
import dev.clavent.futures.HypothesisCheck
import dev.clavent.futures.HypothesisState
import dev.clavent.futures.HypothesisType
import dev.clavent.futures.MissedReport
import dev.clavent.futures.TradingDay
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

@Composable
internal fun MissedCard(
    missed: MissedReport?,
    undecided: Int,
) = CardColumn {
    if (missed == null) {
        ReportNote(stringResource(R.string.daily_missed_none))
    } else {
        val all = missed.total
        val avg = fmtR(all.avgR)
        ReportBody(stringResource(R.string.daily_missed_numbers, all.trades, all.missedWins, all.avoidedLosses, avg))
        missed.groups.take(GROUPS).forEach {
            ReportNote(stringResource(R.string.missed_group, declinedReason(it.reason), it.trades, fmtR(it.avgR)))
        }
    }
    if (undecided > 0) ReportNote(stringResource(R.string.daily_undecided, undecided))
}

/** Names the rules behind a group such as `R1+R8b`; a learned rule keeps its code. */
@Composable
private fun declinedReason(reason: String): String =
    when (reason) {
        "SKIPPED" -> stringResource(R.string.missed_skipped)
        "EXPIRED" -> stringResource(R.string.missed_expired)
        else ->
            reason
                .split("+")
                .map { code -> RULE_NAME_RES[code]?.let { stringResource(it) } ?: code }
                .joinToString(" + ")
    }

@Composable
internal fun CheckCard(
    check: HypothesisCheck,
    demo: Boolean,
    margin: Dp = Space.page,
) = CardColumn(margin = margin) {
    val c = Cp.colors
    val claim = check.hypothesis
    val mean = fmtR(check.avgR ?: 0.0)
    val (label, tint) =
        when (check.state) {
            HypothesisState.OPEN ->
                stringResource(R.string.daily_check_open, check.trades, claim.needed) to c.labelSecondary
            HypothesisState.SUPPORTED -> stringResource(R.string.daily_check_supported, check.trades, mean) to c.success
            HypothesisState.REFUTED -> stringResource(R.string.daily_check_refuted, check.trades, mean) to c.error
            HypothesisState.EXPIRED ->
                stringResource(R.string.daily_check_expired, check.trades, claim.needed) to c.labelSecondary
        }
    val open = check.state == HypothesisState.OPEN
    ReportNote(stringResource(if (open) R.string.daily_claim_goes_on else R.string.daily_claim_before))
    ReportBody(claimText(claim, demo))
    Text(label, style = MaterialTheme.typography.labelMedium, color = tint)
    if (open) ClaimTerms(claim)
}

@Composable
internal fun ClaimCard(
    claim: Hypothesis,
    demo: Boolean,
    margin: Dp = Space.page,
) = CardColumn(margin = margin) {
    ReportNote(stringResource(R.string.daily_claim_next))
    Text(claimText(claim, demo), style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
    ClaimTerms(claim)
}

@Composable
private fun ClaimTerms(claim: Hypothesis) {
    val test = if (claim.type.expectsGain) R.string.daily_test_above else R.string.daily_test_below
    ReportNote(stringResource(test, reportDay(TradingDay.dayOf(claim.from), "d MMM"), claim.needed))
    claim.basisR?.let {
        ReportNote(pluralStringResource(R.plurals.daily_basis, claim.basisTrades, claim.basisTrades, fmtR(it)))
    }
}

@Composable
private fun claimText(
    claim: Hypothesis,
    demo: Boolean,
): String {
    val kind = reportKind(claim.kind, demo)
    return when (claim.type) {
        HypothesisType.SETUP_LOSES -> stringResource(R.string.daily_claim_setup, kind, humanSetup(claim.setup))
        HypothesisType.REENTRY_LOSES -> stringResource(R.string.daily_claim_reentry, kind)
        HypothesisType.DECLINED_WOULD_WIN -> stringResource(R.string.daily_claim_declined_win)
        HypothesisType.DECLINED_WOULD_LOSE -> stringResource(R.string.daily_claim_declined_lose)
        HypothesisType.TRADES_WIN -> stringResource(R.string.daily_claim_trades, kind)
    }
}

private const val GROUPS = 3
