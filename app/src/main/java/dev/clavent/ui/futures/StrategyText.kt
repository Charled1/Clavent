package dev.clavent.ui.futures

import android.content.Context
import dev.clavent.R
import dev.clavent.futures.MarketRegime
import dev.clavent.futures.StrategyChange
import dev.clavent.futures.StrategyExit
import dev.clavent.futures.StrategyPlan
import dev.clavent.futures.StrategyStatus
import dev.clavent.futures.StrategyStep
import dev.clavent.futures.StrategyStepKind
import dev.clavent.futures.StrategyTrade
import dev.clavent.futures.Timeframe
import dev.clavent.futures.TradingDay
import java.text.NumberFormat
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun Context.locale(): Locale = resources.configuration.locales[0]

/** "Gece kırılımı sınavı geçti": one step of a strategy's life, the same in the notebook and in a notice. */
internal fun strategyStepTitle(
    context: Context,
    name: String,
    step: StrategyStep,
): String =
    context.getString(
        when (step.kind) {
            StrategyStepKind.PASSED -> R.string.strategy_said_passed
            StrategyStepKind.PROVEN -> R.string.strategy_said_proven
            StrategyStepKind.WEAKENED -> R.string.strategy_said_weakened
            StrategyStepKind.FAILED_FEW, StrategyStepKind.FAILED_LOSS, StrategyStepKind.FAILED_NO_EDGE -> R.string.strategy_said_failed
            StrategyStepKind.TOOK_OVER -> R.string.strategy_said_took_over
            StrategyStepKind.INHERITED -> R.string.strategy_said_inherited
            StrategyStepKind.OUTRACED -> R.string.strategy_said_outraced
            StrategyStepKind.REPLACED -> R.string.strategy_said_replaced
            else -> R.string.strategy_said_retired
        },
        name,
    )

/** Why, with the numbers the decision was made on. */
internal fun strategyStepWhy(
    context: Context,
    step: StrategyStep,
): String {
    val average = fmtR(step.avgR, context.locale())
    val res = context.resources
    return when (step.kind) {
        StrategyStepKind.PASSED -> res.getQuantityString(R.plurals.strategy_why_passed, step.trades, step.trades, average)
        StrategyStepKind.PROVEN -> res.getQuantityString(R.plurals.strategy_why_proven, step.trades, step.trades, average)
        StrategyStepKind.WEAKENED -> context.getString(R.string.strategy_why_weakened)
        StrategyStepKind.FAILED_FEW -> res.getQuantityString(R.plurals.strategy_why_few, step.trades, step.trades)
        StrategyStepKind.FAILED_LOSS -> context.getString(R.string.strategy_why_loss, average)
        StrategyStepKind.FAILED_NO_EDGE -> context.getString(R.string.strategy_why_no_edge, average)
        StrategyStepKind.RETIRED_LOSS -> context.getString(R.string.strategy_why_retired_loss)
        StrategyStepKind.RETIRED_DRAWDOWN -> context.getString(R.string.strategy_why_retired_drop)
        StrategyStepKind.RETIRED_UNDECIDED -> context.getString(R.string.strategy_why_retired_time)
        StrategyStepKind.RETIRED_BY_AGENT -> step.note ?: context.getString(R.string.strategy_why_retired_agent)
        StrategyStepKind.RETIRED_BY_USER -> context.getString(R.string.strategy_why_retired_user)
        StrategyStepKind.TOOK_OVER -> context.getString(R.string.strategy_why_took_over)
        StrategyStepKind.INHERITED -> context.getString(R.string.strategy_why_inherited)
        StrategyStepKind.OUTRACED -> context.getString(R.string.strategy_why_outraced)
        StrategyStepKind.REPLACED ->
            step.note?.let { context.getString(R.string.strategy_why_replaced, it) } ?: context.getString(R.string.strategy_why_replaced_plain)
    }
}

internal fun strategyStatusRes(status: StrategyStatus): Int =
    when (status) {
        StrategyStatus.TRIAL -> R.string.strategy_status_trial
        StrategyStatus.PROVEN -> R.string.strategy_status_proven
        StrategyStatus.RETIRED -> R.string.strategy_status_retired
        StrategyStatus.REFUSED -> R.string.strategy_status_refused
    }

/** "giriş koşulu, çıkışlar": what a variant does differently. */
internal fun changesText(
    context: Context,
    changes: Set<StrategyChange>,
): String =
    changes.joinToString(", ") {
        context.getString(
            when (it) {
                StrategyChange.ENTRY -> R.string.race_change_entry
                StrategyChange.EXIT -> R.string.race_change_exit
                StrategyChange.REGIME -> R.string.race_change_regime
            },
        )
    }

/** "Yükseliş"; null when the candles before the entry did not tell. */
internal fun regimeText(
    context: Context,
    regime: MarketRegime,
): String? =
    when (regime) {
        MarketRegime.RANGE -> R.string.strategy_range
        MarketRegime.UP -> R.string.strategy_up
        MarketRegime.DOWN -> R.string.strategy_down
        MarketRegime.SHOCK -> R.string.strategy_shock
        MarketRegime.UNKNOWN -> null
    }?.let(context::getString)

/** "%54" in Turkish, "54%" in English. */
internal fun wholePercent(
    share: Double,
    locale: Locale,
): String = NumberFormat.getPercentInstance(locale).format(share)

/** "1,5": a plain factor without trailing zeros. */
internal fun factorText(
    value: Double,
    locale: Locale,
): String = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }.format(value)

/** How long a trade may last: hours up to two days, whole days beyond that. */
internal fun holdText(
    context: Context,
    plan: StrategyPlan,
): String {
    val minutes = plan.maxBars * plan.timeframe.millis / 60_000
    val res = context.resources
    val hours = ((minutes + 30) / 60).coerceAtLeast(1).toInt()
    return if (hours <= MAX_HOURS) {
        res.getQuantityString(R.plurals.strategy_hours, hours, hours)
    } else {
        val days = ((hours + 12) / 24)
        res.getQuantityString(R.plurals.days, days, days)
    }
}

/** "1 saatlik mum" */
internal fun candlesText(
    context: Context,
    timeframe: Timeframe,
): String {
    val minutes = (timeframe.millis / 60_000).toInt()
    return when {
        minutes < 60 -> context.getString(R.string.strategy_candles_minutes, minutes)
        minutes < 24 * 60 -> context.getString(R.string.strategy_candles_hours, minutes / 60)
        else -> context.getString(R.string.strategy_candles_day)
    }
}

/** "12 Ara 2026": the history behind an exam can reach over a year back. */
internal fun yearDateText(
    at: Long,
    locale: Locale,
): String = Instant.ofEpochMilli(at).atZone(TradingDay.ZONE).format(DateTimeFormatter.ofPattern("d MMM yyyy", locale))

/** "hedef · 18 Ara 14:00" */
internal fun tradeStateText(
    context: Context,
    trade: StrategyTrade,
): String {
    val at = historyDateText(trade.exitAt ?: trade.entryAt, context.locale())
    return context.getString(
        when (trade.reason) {
            null -> R.string.strategy_trade_open
            StrategyExit.TARGET -> R.string.strategy_trade_target
            StrategyExit.STOP -> R.string.strategy_trade_stop
            StrategyExit.TIME -> R.string.strategy_trade_time
            StrategyExit.UNKNOWN -> R.string.strategy_trade_unknown
        },
        at,
    )
}

/** "ETH": the coin without the currency every contract here is settled in. */
internal fun coinName(symbol: String): String = symbol.removeSuffix("USDT")

private const val MAX_HOURS = 48
