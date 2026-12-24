package dev.clavent.futures

import kotlinx.serialization.Serializable
import kotlin.math.max

/**
 * How one trade is run after its entry fills (ADR-0088). The agent writes it together with the setup; the app then
 * follows it without asking. Every step lowers the risk the trade started with.
 *
 * [first] and [second] are fractions of the way from the entry to the target, [trim] is the part of what is left that is
 * sold at each. [trailAtr] is how far the stop follows the price, in hourly ATRs. [weakCloses] hourly closes in a row
 * against the trade end it while it is in profit. [holdMinutes] is its time limit after the fill. [fundingBps8h] is what
 * holding it costs; the app measures that.
 */
@Serializable
data class PositionPlan(
    val first: Double,
    val second: Double,
    val trim: Double,
    val trailAtr: Double,
    val weakCloses: Int,
    val holdMinutes: Int,
    val fundingBps8h: Double = DEFAULT_FUNDING_BPS,
) {
    init {
        require(first > 0 && first < second && second < 1) { "0 < first < second < 1" }
        require(trim in 0.1..0.8) { "trim is 0.1..0.8" }
        require(trailAtr in 0.5..6.0) { "trail_atr is 0.5..6" }
        require(weakCloses in 2..24) { "weak_closes is 2..24" }
        require(holdMinutes > 0) { "hold_minutes is above 0" }
        require(fundingBps8h in 0.0..1000.0) { "funding is 0..1000" }
    }

    /** The price [fraction] of the way from the entry to the target. */
    fun level(
        entry: Double,
        target: Double,
        fraction: Double,
    ): Double = entry + (target - entry) * fraction

    /**
     * What one unit earns when the price goes all the way: a part is sold at each step on the way, so this is well below
     * the full distance. Costs and the holding cost up to the time limit are paid.
     */
    internal fun bestCase(
        entry: Double,
        target: Double,
        side: Side,
        fee: Double,
    ): Double {
        val parts = listOf(first to trim, second to (1 - trim) * trim, 1.0 to (1 - trim) * (1 - trim))
        val carry = entry * fundingBps8h / 10_000 * holdMinutes * 60_000.0 / FUNDING_PERIOD_MS
        return parts.sumOf { (way, part) -> PaperEngine.simulate(entry, level(entry, target, way), part, side, fee).pnl } - carry
    }

    fun estimatedCarry(
        p: Position,
        now: Long,
    ): Double = p.entry * p.qty * fundingBps8h / 10_000 * (now - p.openedAt).coerceAtLeast(0) / FUNDING_PERIOD_MS

    /** The price that pays both fees, the slippage and the holding cost up to the time limit. */
    internal fun breakeven(
        p: Position,
        fee: Double,
    ): Double {
        val d = if (p.side == Side.LONG) 1 else -1
        // A real entry price is what was paid; a virtual one still lacks its slippage.
        val entryCost = fee / 2 + if (p.kind == Kind.REAL) 0.0 else PaperEngine.SLIPPAGE
        val exitCost = fee / 2 + PaperEngine.SLIPPAGE
        val carry = p.entry * fundingBps8h / 10_000 * holdMinutes * 60_000.0 / FUNDING_PERIOD_MS
        return (p.entry * (1 + d * entryCost) + d * carry) / (1 - d * exitCost)
    }

    /**
     * The one thing to do now, or null. [bars] are hourly candles, the last one still forming: its close is the price.
     * Stops are rounded to [tick] so that they never give away what they were meant to keep.
     */
    internal fun decision(
        p: Position,
        bars: List<Candle>,
        now: Long,
        fee: Double,
        tick: Double = 0.0,
    ): Management? {
        if (p.closedAt != null || p.pendingUntil != null || p.unfilled || p.reconciliationUnknown) return null
        if (p.entry <= 0 || p.qty <= 0 || now < p.openedAt) return null
        val current = bars.lastOrNull()?.takeIf { now - it.openTime in 0 until HOUR } ?: return null
        val price = current.close
        val d = if (p.side == Side.LONG) 1 else -1
        val target = d * (p.tp - p.entry)
        if (!price.isFinite() || price <= 0 || target <= 0) return null

        // A level the exchange holds an order for is the exchange's to close.
        if (d * (price - p.stop) <= 0) return if (p.stopKnown) null else Management.Exit(ExitReason.STOP)
        if (d * (price - p.tp) >= 0) return if (p.tpKnown) null else Management.Exit(ExitReason.TP)
        if (!p.stopKnown) return Management.Stop(p.stop, Management.GUARD)

        val closed = bars.dropLast(1)
        val paid = breakeven(p, fee)
        exit(p, closed, current, now, d, paid)?.let { return Management.Exit(it) }

        val progress = d * (price - p.entry) / target
        if (p.planStep == 0 && progress < first) return null
        val breakeven = LimitEntry.tpToTick(paid, tick, p.side)
        if (d * (breakeven - p.stop) > p.entry * 1e-9) {
            // Too close to the price it would close the trade on noise; nothing is sold before it stands.
            val room = d * (price - breakeven) > max(price * MIN_GAP, tick)
            return if (room) Management.Stop(breakeven, "BREAKEVEN") else null
        }
        if (p.planStep == 0) return Management.Trim(trim, 1)
        if (p.planStep == 1 && progress >= second) return Management.Trim(trim, 2)

        val atr = Indicators.atr(closed).lastOrNull() ?: return null
        val trail = LimitEntry.stopToTick(price - d * trailAtr * atr, tick, p.side)
        val worthIt = atr > 0 && trail > 0 && d * (trail - p.stop) >= max(atr / 4, tick)
        return if (worthIt) Management.Stop(trail, "TRAIL") else null
    }

    /** Why the trade is over before its stop or target, or null. */
    private fun exit(
        p: Position,
        closed: List<Candle>,
        current: Candle,
        now: Long,
        d: Int,
        breakeven: Double,
    ): ExitReason? {
        val price = current.close
        val level = p.invalidation
        val last = closed.lastOrNull()?.takeIf { it.openTime + HOUR == current.openTime && current.openTime >= p.openedAt }
        val broken =
            level != null && last != null && d * (p.entry - level) > 0 &&
                d * (last.close - level) < 0 && d * (price - level) < 0
        return when {
            broken -> ExitReason.INVALIDATION
            now - p.openedAt >= holdMinutes * 60_000L -> ExitReason.TIME
            d * (price - breakeven) > 0 && weakening(p, closed, current, d) -> ExitReason.MOMENTUM
            else -> null
        }
    }

    /** [weakCloses] hourly closes in a row went against the trade since it opened, and the price has not turned. */
    private fun weakening(
        p: Position,
        closed: List<Candle>,
        current: Candle,
        d: Int,
    ): Boolean {
        val tail = closed.takeLast(weakCloses + 1)
        return tail.size == weakCloses + 1 && tail.first().openTime + HOUR >= p.openedAt &&
            (tail + current).zipWithNext().all { (a, b) -> b.openTime == a.openTime + HOUR } &&
            tail.zipWithNext().all { (a, b) -> d * (b.close - a.close) < 0 } &&
            d * (current.close - tail.last().close) <= 0
    }

    companion object {
        /** Binance's usual funding: 0.01% every eight hours. */
        const val DEFAULT_FUNDING_BPS = 1.0

        /**
         * The usual plan keeps this much of the way to the target. The gate asks a planned trade for this share of the
         * reward it asks of one that waits for its full target, so an honest number does not make the gate stricter by
         * itself; a plan that sells earlier has to earn it elsewhere (ADR-0103).
         */
        const val USUAL_SHARE = 0.62
        private const val MIN_GAP = 0.0005
        private val HOUR = Timeframe.H1.millis
    }
}

/** One step of a plan. [key] names it in the journal. */
internal sealed class Management(
    val key: String,
) {
    class Stop(
        val price: Double,
        key: String,
    ) : Management(key)

    /** Sells [fraction] of what is left; [step] is the partial target it belongs to, 1 or 2. */
    class Trim(
        val fraction: Double,
        val step: Int,
    ) : Management("TP$step")

    class Exit(
        val reason: ExitReason,
    ) : Management(reason.name)

    companion object {
        /** The stop the exchange no longer holds, put back at its level. */
        const val GUARD = "GUARD"
    }
}
