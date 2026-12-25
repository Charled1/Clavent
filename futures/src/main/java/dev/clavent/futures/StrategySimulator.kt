package dev.clavent.futures

import kotlin.math.abs

/** Only the signal candle and its predecessors are available when deciding exits. */
enum class MarketRegime {
    UNKNOWN,
    RANGE,
    UP,
    DOWN,
    SHOCK,
    ;

    companion object {
        private const val PERIOD = 20

        fun at(
            bars: Bars,
            i: Int,
        ): MarketRegime {
            if (i < PERIOD || !bars.atr[i - 1].isFinite() || bars.atr[i - 1] <= 0) return UNKNOWN
            val previous = bars.close[i - 1]
            val range = maxOf(bars.high[i], previous) - minOf(bars.low[i], previous)
            if (range >= 2 * bars.atr[i - 1]) return SHOCK
            val move = bars.close[i] - bars.close[i - PERIOD]
            val path = (i - PERIOD + 1..i).sumOf { abs(bars.close[it] - bars.close[it - 1]) }
            if (path == 0.0 || abs(move) < 0.4 * path || abs(move) < bars.atr[i]) return RANGE
            return if (move > 0) UP else DOWN
        }
    }
}

/** Where a strategy would enter: one flag per candle and side. Candle i's flag uses candles up to i. */
internal class Signals(
    val long: BooleanArray?,
    val short: BooleanArray?,
) {
    /** A candle on which both rules fire says nothing about direction and is skipped. */
    fun at(i: Int): Side? {
        val up = long?.get(i) == true
        val down = short?.get(i) == true
        return if (up == down) {
            null
        } else if (up) {
            Side.LONG
        } else {
            Side.SHORT
        }
    }

    companion object {
        fun of(
            code: StrategyCode,
            bars: Bars,
            bitcoin: Bars?,
        ) = Signals(code.long?.signals(bars, bitcoin), code.short?.signals(bars, bitcoin))

        /** Enters whenever it can: what the exits earn without the rule's timing. */
        fun always(
            side: Side,
            bars: Bars,
        ) = BooleanArray(bars.size) { true }.let { if (side == Side.LONG) Signals(it, null) else Signals(null, it) }
    }
}

/**
 * Plays a strategy over closed candles, the same way in a test and live. A signal on a closed candle opens at the next
 * candle's open, one trade per coin at a time. When one candle touches both stop and target the stop counts, a gap over
 * the stop fills at the open ([Fills]), and commission, slippage and the funding that was really paid are counted.
 */
internal object StrategySimulator {
    /** Where the real payments are unknown: the usual funding per hour, charged to longs, never credited to shorts. */
    private const val FUNDING_PER_HOUR = 0.0001 / 8
    private const val HOUR = 60 * 60_000L

    /**
     * @param after judge signals of candles opened after this time only
     * @param held a trade left open by an earlier run; it is followed to its end first
     * @param forming the candle after the last closed one, when live: a signal on the last closed candle opens on it
     */
    fun run(
        strategyId: String,
        plan: StrategyPlan,
        bars: Bars,
        signals: Signals,
        fee: Double,
        after: Long = Long.MIN_VALUE,
        held: StrategyTrade? = null,
        forming: Candle? = null,
    ): List<StrategyTrade> {
        val out = mutableListOf<StrategyTrade>()
        var i = bars.time.indexOfFirst { it > after }.let { if (it < 0) bars.size else it }
        if (held != null) {
            val (trade, exitBar) = follow(held, plan, bars, fee, forming)
            out += trade
            if (exitBar == null) return out
            i = maxOf(i, exitBar)
        }
        while (i < bars.size) {
            val opened = signals.at(i)?.let { open(strategyId, plan, bars, i, it, forming) }
            if (opened == null) {
                i++
                continue
            }
            val (trade, exitBar) = follow(opened, plan, bars, fee, forming)
            out += trade
            i = exitBar ?: return out
        }
        return out
    }

    private fun open(
        strategyId: String,
        plan: StrategyPlan,
        bars: Bars,
        i: Int,
        side: Side,
        forming: Candle?,
    ): StrategyTrade? {
        val next = bars.candles.getOrNull(i + 1) ?: forming ?: return null
        val regime = MarketRegime.at(bars, i)
        if (plan.regimes.isNotEmpty() && regime !in plan.regimes) return null
        val aligned = (regime == MarketRegime.UP && side == Side.LONG) || (regime == MarketRegime.DOWN && side == Side.SHORT)
        val stopFactor =
            if (plan.adaptiveExits && regime == MarketRegime.SHOCK) {
                minOf(StrategyCode.STOP_ATR.endInclusive, plan.stopAtr * 1.25)
            } else {
                plan.stopAtr
            }
        val reward =
            if (plan.adaptiveExits && aligned) minOf(StrategyCode.TARGET_R.endInclusive, plan.targetR * 1.25) else plan.targetR
        val distance = stopFactor * bars.atr[i]
        if (!distance.isFinite() || distance <= 0 || distance >= next.open) return null
        val direction = if (side == Side.LONG) 1 else -1
        val target = next.open + direction * reward * distance
        if (target <= 0) return null
        return StrategyTrade(strategyId, bars.symbol, side, next.openTime, next.open, next.open - direction * distance, target, r = 0.0, regime = regime)
    }

    /** The trade at its end and the index of the candle it ended in, or still open with its current result. */
    private fun follow(
        trade: StrategyTrade,
        plan: StrategyPlan,
        bars: Bars,
        fee: Double,
        forming: Candle?,
    ): Pair<StrategyTrade, Int?> {
        val first = bars.time.binarySearch(trade.entryAt)
        if (first < 0) {
            if (bars.size == 0 || trade.entryAt > bars.time.last()) return running(trade, forming?.close ?: trade.entry, fee, forming?.openTime, bars) to null
            return trade.copy(exitAt = trade.entryAt, reason = StrategyExit.UNKNOWN, r = 0.0) to 0
        }
        for (j in first until bars.size) {
            val hit = Fills.exit(trade.side, trade.stop, trade.target, bars.open[j], bars.low[j], bars.high[j])
            val end =
                when {
                    hit != null -> hit.price to if (hit.target) StrategyExit.TARGET else StrategyExit.STOP
                    j - first + 1 >= plan.maxBars -> bars.close[j] to StrategyExit.TIME
                    else -> continue
                }
            val exitAt = bars.time[j] + bars.timeframe.millis
            return trade.copy(exitAt = exitAt, exit = end.first, reason = end.second, r = result(trade, end.first, exitAt, fee, bars.funding)) to j
        }
        val price = forming?.close ?: bars.close.last()
        return running(trade, price, fee, forming?.openTime ?: (bars.time.last() + bars.timeframe.millis), bars) to null
    }

    private fun running(
        trade: StrategyTrade,
        price: Double,
        fee: Double,
        at: Long?,
        bars: Bars,
    ) = trade.copy(r = result(trade, price, at ?: trade.entryAt, fee, bars.funding))

    fun result(
        trade: StrategyTrade,
        exit: Double,
        exitAt: Long,
        fee: Double,
        rates: FundingRates? = null,
    ): Double {
        val pnl = PaperEngine.simulate(trade.entry, exit, 1.0, trade.side, fee).pnl
        val hours = (exitAt - trade.entryAt).coerceAtLeast(0) / HOUR.toDouble()
        val usual = if (trade.side == Side.LONG) FUNDING_PER_HOUR * hours else 0.0
        val funding = trade.entry * (rates?.paid(trade.side, trade.entryAt, exitAt) ?: usual)
        return (pnl - funding) / abs(trade.entry - trade.stop)
    }
}
