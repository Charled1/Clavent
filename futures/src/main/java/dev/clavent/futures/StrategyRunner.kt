package dev.clavent.futures

import dev.clavent.diag.DiagLog
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Follows the active strategies on live prices. It works from closed candles only, so a phone that slept catches up with
 * the trades it would have made, each judged once. Nothing here calls a model or sends an order.
 */
class StrategyRunner(
    private val store: FuturesStore,
    private val lab: StrategyLab,
    private val history: CandleHistory,
    private val fee: () -> Double,
    private val clock: () -> Long,
    /** A proven strategy opened a trade just now. */
    private val onSignal: suspend (Strategy, StrategyTrade) -> Unit = { _, _ -> },
) {
    private val running = Mutex()

    /** Judges every candle that closed since the last look. Costs nothing while no strategy's candle has closed. */
    suspend fun tick() =
        running.withLock {
            // A variant that takes over on this candle ends its incumbent first, so one signal is not offered twice.
            for (strategy in store.strategies().filter { it.active }.sortedByDescending { it.racing }) {
                try {
                    follow(strategy)
                } catch (error: BinanceError) {
                    // The candles stay unjudged, so the next tick picks them up.
                    DiagLog.error("futures-strategy", "strategy ${strategy.id} could not read candles", error)
                    return@withLock
                }
            }
        }

    private suspend fun follow(strategy: Strategy) {
        val tf = strategy.plan.timeframe
        val lastClosed = lastClosed(clock(), tf)
        val start = lastClosed(strategy.createdAt, tf)
        val due = strategy.symbols.filter { (strategy.judged[it] ?: start) < lastClosed }
        if (due.isEmpty()) return
        val code = StrategyCode.of(strategy.plan)
        val open = store.strategyTrades(strategy.id).filter { it.open }.associateBy { it.symbol }
        val judged = mutableMapOf<String, Long>()
        val trades = mutableListOf<StrategyTrade>()
        val fresh = mutableListOf<StrategyTrade>()
        for (symbol in due) {
            val after = strategy.judged[symbol] ?: start
            val held = open[symbol]
            val since = minOf(after, held?.entryAt ?: after)
            val count = ((lastClosed - since) / tf.millis).coerceAtMost(MAX_CATCH_UP).toInt() + maxOf(SETTLED, code.warmUp)
            val run = history.load(symbol, tf, count) ?: continue
            val forming = run.forming ?: continue
            val bitcoin = if (code.readsBitcoin) history.load(StrategyLab.BITCOIN, tf, count)?.bars ?: continue else null
            val newest = run.bars.time.last()
            // Without Bitcoin's newest candle the rule would read "unknown" and the signal would be lost for good.
            if (bitcoin != null && bitcoin.time.last() < newest) continue
            val found =
                StrategySimulator.run(
                    strategy.id,
                    strategy.plan,
                    run.bars,
                    Signals.of(code, run.bars, bitcoin),
                    fee(),
                    after = after,
                    held = held,
                    forming = forming,
                )
            trades += found
            judged[symbol] = newest
            fresh += found.filter { it.open && it.entryAt == forming.openTime && it.id != held?.id }
        }
        if (judged.isEmpty()) return
        val now = lab.judge(strategy.id, judged, trades) ?: return
        if (now.status == StrategyStatus.PROVEN) {
            fresh.filter { clock() - it.entryAt <= FRESH_MS }.forEach { onSignal(now, it) }
        }
    }

    companion object {
        /** A signal older than this is no longer offered as a trade: the price has moved on. */
        const val FRESH_MS = 10 * 60_000L
        private const val MAX_CATCH_UP = 5_000L

        /**
         * Averages remember where they started. With this many candles before the first judged one, a look after an hour
         * and a look after a week place the same stop.
         */
        private const val SETTLED = 1_200

        /** The open time of the last candle that is closed at [at]. */
        fun lastClosed(
            at: Long,
            timeframe: Timeframe,
        ): Long = Math.floorDiv(at, timeframe.millis) * timeframe.millis - timeframe.millis
    }
}
