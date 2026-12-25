package dev.clavent.futures

import kotlin.math.abs

object PaperEngine {
    const val SLIPPAGE = 0.0005

    /**
     * A waiting virtual limit fills only when the price really reached it (user report 2026-12-05: an instant fill was a
     * near-certain win and faked the lessons). [minutes] are 1-minute candles since the order was placed ([Position.openedAt]
     * while waiting), so a touch between two checks is not missed. The minute the order was placed in counts only by its
     * close (its low/high may be older than the order). The target reached before any touch drops it; so does the end of
     * the wait. A fill opens at the limit price at that minute; its exit is judged by [advance] from there.
     */
    fun fill(
        p: Position,
        minutes: List<Candle>,
        now: Long,
    ): Position {
        val until = p.pendingUntil ?: return p
        val placed = p.openedAt
        for (c in minutes.sortedBy { it.openTime }) {
            if (c.openTime + MINUTE <= placed) continue
            if (c.openTime >= until || c.openTime > now) break
            // After expiry a whole-minute range may include a later touch. Its timing cannot be proven.
            if (now >= until && c.openTime + MINUTE > until) break
            val partial = c.openTime <= placed
            val low = if (partial) c.close else c.low
            val high = if (partial) c.close else c.high
            val touched = if (p.side == Side.LONG) low <= p.entry else high >= p.entry
            if (touched) {
                val at = maxOf(c.openTime, placed)
                return p.copy(pendingUntil = null, openedAt = at, lastCandleTime = at)
            }
            val target = if (p.side == Side.LONG) high >= p.tp else low <= p.tp
            if (target) return p.copy(closedAt = maxOf(c.openTime, placed), unfilled = true)
        }
        return if (now >= until) p.copy(closedAt = until, unfilled = true) else p
    }

    private const val MINUTE = 60_000L

    /**
     * Advance over candles after lastCandleTime. The newest candle may still be forming, so it is looked at every time and
     * never marked as done. In the candle the position opened in only the live price counts: its high and low may be older
     * than the entry. A candle that touches both stop and TP closes at the stop.
     */
    fun advance(
        p: Position,
        candles: List<Candle>,
        feeRoundTrip: Double,
    ): Position {
        require(feeRoundTrip >= 0.0)
        if (p.closedAt != null || p.pendingUntil != null) return p

        var current = p
        val sorted = candles.sortedBy { it.openTime }
        for (candle in sorted) {
            val forming = candle === sorted.last()
            val seen = candle.openTime <= current.lastCandleTime
            if (seen && !forming) continue
            if (!forming) current = current.copy(lastCandleTime = candle.openTime)

            val low = if (seen) candle.close else candle.low
            val high = if (seen) candle.close else candle.high
            val open = candle.open.takeIf { !seen && candle.openTime >= p.openedAt }
            Fills.exit(p.side, p.stop, p.tp, open, low, high)?.let {
                val reason = if (it.target) ExitReason.TP else ExitReason.STOP
                return settle(current, it.price, maxOf(candle.openTime, p.openedAt), reason, feeRoundTrip)
            }
            // For an exit candle only the trigger is certain to precede the close.
            current = current.observe(low).observe(high)
        }
        return current
    }

    /** Apply actions at the observed price, after checking existing protection. Never replay an old candle against a new stop. */
    internal fun manage(
        p: Position,
        bars: List<Candle>,
        now: Long,
        fee: Double,
    ): Position {
        if (p.kind == Kind.REAL) return p
        if (p.timeExit(now) != null) {
            val last = bars.lastOrNull()?.takeIf { now - it.openTime in 0 until 3_600_000L && it.close.isFinite() && it.close > 0 } ?: return p
            return settle(p, last.close, now, ExitReason.TIME, fee)
        }
        val plan = p.management ?: return p
        var current = p
        repeat(4) {
            val decision = plan.decision(current, bars, now, fee) ?: return current
            val candle = bars.last()
            val sized =
                current.copy(
                    originalQty = current.originalQty ?: current.qty,
                    initialRisk = current.initialRisk ?: current.qty * abs(current.entry - current.stop),
                    lastCandleTime = maxOf(current.lastCandleTime, candle.openTime),
                )
            when (decision) {
                is Management.Stop -> current = sized.copy(stop = decision.price)
                is Management.Exit -> return settle(sized, candle.close, now, decision.reason, fee)
                is Management.Trim -> {
                    val qty = sized.qty * decision.fraction
                    val part = simulate(sized.entry, candle.close, qty, sized.side, fee)
                    val costs = carry(sized, now) * decision.fraction
                    current =
                        sized.copy(
                            planStep = decision.step,
                            qty = sized.qty - qty,
                            margin = sized.margin?.times(1 - decision.fraction),
                            realizedPnl = sized.realizedPnl + part.pnl - costs,
                        )
                }
            }
        }
        return current
    }

    internal data class Fill(val exit: Double, val pnl: Double)

    internal fun simulate(
        entry: Double,
        exit: Double,
        qty: Double,
        side: Side,
        feeRoundTrip: Double,
    ): Fill {
        val direction = if (side == Side.LONG) 1.0 else -1.0
        val entryFill = entry * (1.0 + direction * SLIPPAGE)
        val exitFill = exit * (1.0 - direction * SLIPPAGE)
        val fees = (entry + exit) * qty * feeRoundTrip / 2.0
        return Fill(exitFill, (exitFill - entryFill) * qty * direction - fees)
    }

    /** The plan's own estimate of the holding cost, unless the real payments are charged by [fund]. */
    private fun carry(
        p: Position,
        now: Long,
    ): Double = if (p.fundedUntil != null) 0.0 else p.management?.estimatedCarry(p, now) ?: 0.0

    /** From now on the real payments are charged; a trade that already paid estimates keeps them. */
    fun funded(p: Position): Position =
        if (p.kind == Kind.REAL || p.pendingUntil != null || p.closedAt != null || p.planStep > 0 || p.realizedPnl != 0.0) p else p.copy(fundedUntil = p.fundedUntil ?: p.openedAt)

    /**
     * Charges what the exchange took between the last look and now, on the size held [before] this look. Unknown payments wait
     * for the next look; a trade that closed meanwhile pays the usual rate instead, since nobody looks at it again.
     */
    fun fund(
        before: Position,
        after: Position,
        rates: FundingRates?,
        now: Long,
    ): Position {
        val since = before.fundedUntil ?: return after
        val until = after.closedAt ?: now
        if (after.unfilled || until <= since) return after
        val usual = PositionPlan.DEFAULT_FUNDING_BPS / 10_000 * (until - since) / FUNDING_PERIOD_MS
        val share =
            rates?.paid(after.side, since, until)
                ?: if (after.closedAt == null) {
                    return after
                } else if (after.side == Side.LONG) {
                    usual
                } else {
                    0.0
                }
        val paid = before.entry * before.qty * share
        val pnl = after.pnl?.minus(paid)
        val risk = after.initialRisk ?: before.initialRisk ?: (before.qty * abs(before.entry - before.stop))
        return after.copy(
            fundedUntil = until,
            fundingNet = after.fundingNet - paid,
            realizedPnl = after.realizedPnl - paid,
            pnl = pnl,
            r = if (pnl != null && risk > 0.0) pnl / risk else after.r,
        )
    }

    private fun settle(
        p: Position,
        rawExit: Double,
        at: Long,
        reason: ExitReason,
        fee: Double,
    ): Position {
        val (exitFill, lastPnl) = simulate(p.entry, rawExit, p.qty, p.side, fee)
        val pnl = p.realizedPnl + lastPnl - carry(p, at)
        val initialRisk = p.initialRisk ?: (p.qty * abs(p.entry - p.stop))
        val r = if (initialRisk > 0.0) pnl / initialRisk else null

        return p.observe(rawExit).copy(
            closedAt = at,
            exit = exitFill,
            exitReason = reason,
            pnl = pnl,
            r = r,
            realizedPnl = pnl,
        )
    }
}
