package dev.clavent.ui.futures

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import dev.clavent.R
import dev.clavent.futures.OpportunityScore
import dev.clavent.futures.RankReason
import dev.clavent.futures.ScanCoin
import dev.clavent.futures.ScanOutcome

internal fun scanOutcomeRes(outcome: ScanOutcome): Int =
    when (outcome) {
        ScanOutcome.NO_DATA -> R.string.scan_outcome_no_data
        ScanOutcome.TREND_FLAT -> R.string.scan_outcome_trend_flat
        ScanOutcome.BTC_DOWN -> R.string.scan_outcome_btc_down
        ScanOutcome.FAR_FROM_EMA -> R.string.scan_outcome_far_from_ema
        ScanOutcome.NO_ATR -> R.string.scan_outcome_no_atr
        ScanOutcome.BAD_EMA -> R.string.scan_outcome_bad_ema
        ScanOutcome.PROPOSED -> R.string.scan_outcome_proposed
        ScanOutcome.PAPER -> R.string.scan_outcome_paper
        ScanOutcome.BLOCKED -> R.string.scan_outcome_blocked
        ScanOutcome.NO_SETUP -> R.string.scan_outcome_no_setup
        ScanOutcome.FAILED -> R.string.scan_outcome_failed
        ScanOutcome.LIMIT -> R.string.scan_outcome_limit
    }

/** Placeholders each outcome's sentence takes; rule lists (paper, rejected) are joined into one. */
internal fun scanOutcomeArgs(coin: ScanCoin): List<String> =
    when (coin.outcome) {
        ScanOutcome.PAPER, ScanOutcome.BLOCKED -> listOf(coin.args.joinToString(", "))
        else -> coin.args
    }

/** "SOL · candidate → opened on paper (R8a)"; the limit line has no coin. */
internal fun rankText(
    context: Context,
    rank: OpportunityScore,
): String {
    val reason =
        when (rank.reason) {
            RankReason.SELECTED -> R.string.rank_selected
            RankReason.LOWER -> R.string.rank_lower
            RankReason.SAMPLE -> R.string.rank_sample
            RankReason.DEPTH -> R.string.rank_depth
            RankReason.REGIME -> R.string.rank_regime
            RankReason.EDGE -> R.string.rank_edge
            RankReason.EXPIRED -> R.string.rank_expired
            RankReason.INACTIVE -> R.string.rank_inactive
            RankReason.VOTED_DOWN -> R.string.rank_voted_down
        }
    val sample = rank.evidence?.let { context.getString(tradeKindLabel(it)) }.orEmpty()
    val label = context.getString(reason)
    val line = if (rank.evidence == null) label else "$label · $sample (${rank.samples})"
    val score = rank.scoreR ?: return line
    return line + "\n" +
        context.getString(
            R.string.rank_numbers, rank.place?.toString() ?: "—", fmtR(score), fmtR(rank.estimatedNetR ?: 0.0),
            fmtR(rank.uncertaintyR ?: 0.0), fmtR(rank.costR ?: 0.0),
        )
}

internal fun scanCoinText(
    context: Context,
    coin: ScanCoin,
): String {
    val locale = context.resources.configuration.locales[0]
    val named = if (coin.outcome == ScanOutcome.PAPER || coin.outcome == ScanOutcome.BLOCKED) coin.copy(args = coin.args.map { ruleLabel(context, it) }) else coin
    val args = scanOutcomeArgs(named).map { localizeNumber(it, locale) }
    val res = scanOutcomeRes(coin.outcome)
    val whole = if (args.isEmpty()) context.getString(res) else context.getString(res, *args.toTypedArray())
    // Nothing to list: no empty brackets either.
    val sentence = whole.removeSuffix(" ()")
    return if (coin.symbol.isEmpty()) sentence else coin.symbol.removeSuffix("USDT") + " · " + sentence
}
