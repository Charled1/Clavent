package dev.clavent.futures

/** An open trade after the price went somewhere: what is left of it, where its stop stands and what is already kept. */
data class PlayedTrade(
    val qty: Double,
    val stop: Double,
    /** Result of the parts already sold. */
    val banked: Double,
    /** Partial targets taken. */
    val step: Int,
    val end: PlayEnd? = null,
)

enum class PlayEnd { STOP, TARGET }

/**
 * Plays an open trade's own plan for a price it has not seen yet, so that a screen can say what happens there before it
 * happens (ADR-0103). The same steps as [PositionPlan.decision] and the same costs as a real or virtual close; it reads
 * the trade and changes nothing.
 */
class PlanPlay(
    val position: Position,
    /** The price now. */
    val now: Double,
    private val fee: Double,
    /** Hourly range; without it the stop is not shown following the price. */
    private val atr: Double? = null,
) {
    private val p = position
    private val d = if (p.side == Side.LONG) 1 else -1
    val start = PlayedTrade(p.qty, p.stop, p.realizedPnl, p.planStep)

    /** The trade if the price goes straight from [now] to [price]. With [gap] it jumps over the stop and is sold there. */
    fun to(
        price: Double,
        gap: Boolean = false,
    ): PlayedTrade {
        if (d * (price - p.stop) <= 0) {
            val paid = if (gap) price else p.stop
            return start.copy(qty = 0.0, banked = start.banked + sold(start.qty, paid), end = PlayEnd.STOP)
        }
        var s = start
        if (d * (price - now) > 0) p.management?.let { s = climb(s, it, price) }
        if (p.tpKnown && d * (price - p.tp) >= 0) s = s.copy(qty = 0.0, banked = s.banked + sold(s.qty, p.tp), end = PlayEnd.TARGET)
        return s
    }

    private fun climb(
        from: PlayedTrade,
        plan: PositionPlan,
        price: Double,
    ): PlayedTrade {
        var s = from
        for ((step, way) in listOf(1 to plan.first, 2 to plan.second)) {
            val level = plan.level(p.entry, p.tp, way)
            if (s.step >= step || d * (price - level) < 0) continue
            val part = s.qty * plan.trim
            s = s.copy(qty = s.qty - part, banked = s.banked + sold(part, level), step = step, stop = tighter(s.stop, plan.breakeven(p, fee)))
        }
        val far = if (d * (price - p.tp) > 0) p.tp else price
        return if (s.step > 0 && atr != null && atr > 0) s.copy(stop = tighter(s.stop, far - d * plan.trailAtr * atr)) else s
    }

    private fun tighter(
        old: Double,
        new: Double,
    ): Double = if (d * (new - old) > 0) new else old

    /** What the whole trade makes when what is left in [s] is sold at [price]. */
    fun result(
        s: PlayedTrade,
        price: Double,
    ): Double = s.banked + sold(s.qty, price)

    /** What the whole trade makes when the price turns and the stop is hit. */
    fun worst(s: PlayedTrade): Double = if (s.end != null) s.banked else result(s, s.stop)

    /** Lost from here when the stop is hit, never below zero. */
    val risk: Double get() = (result(start, now) - worst(start)).coerceAtLeast(0.0)

    private fun sold(
        qty: Double,
        price: Double,
    ): Double {
        if (qty <= 0.0) return 0.0
        if (p.kind != Kind.REAL) return PaperEngine.simulate(p.entry, price, qty, p.side, fee).pnl
        // A real entry price is what was paid, and its commission is in the result as soon as the exchange reported it.
        val entryFee = if (p.commissionNet == 0.0) p.entry * qty * fee / 2 else 0.0
        return d * (price - p.entry) * qty - price * qty * (fee / 2 + PaperEngine.SLIPPAGE) - entryFee
    }
}
