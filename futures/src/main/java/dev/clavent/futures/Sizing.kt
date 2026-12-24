package dev.clavent.futures

import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.abs

/**
 * The size of a trade and what it stands to lose and gain, everything paid (ADR-0103): both commissions and the slippage
 * [PaperEngine] charges a virtual trade, so ten units of risk are ten units lost when the stop is hit.
 */
@Serializable
data class Sizing(
    val qty: Double,
    val notional: Double,
    val margin: Double,
    /** Lost at the stop, costs included. */
    val risk: Double,
    /** Kept when the price reaches the target and the trade was run by its plan, costs paid. */
    val reward: Double,
    /** The part of [risk] that is commission and slippage. */
    val fees: Double,
    /** [reward] for each unit of [risk]. */
    val netRr: Double,
) {
    companion object {
        /**
         * Size from the risk budget, capped by H3 margin. Quantity is floored with decimal arithmetic so a step such as
         * 0.01 can never round up into a larger risk than the budget.
         */
        fun compute(
            entry: Double,
            stop: Double,
            tp: Double,
            equity: Double,
            rules: RuleSet,
            qtyStep: Double,
            plan: PositionPlan? = null,
        ): Sizing {
            require(entry > 0.0 && stop > 0.0 && tp > 0.0 && equity >= 0.0 && qtyStep > 0.0)
            require(rules.leverage > 0 && rules.r6RiskPct >= 0.0 && rules.h3MarginPct >= 0.0 && rules.feeRoundTrip >= 0.0)

            val side = if (tp >= entry) Side.LONG else Side.SHORT
            val fee = rules.feeRoundTrip
            val unitRisk = -PaperEngine.simulate(entry, stop, 1.0, side, fee).pnl
            val unitReward = plan?.bestCase(entry, tp, side, fee) ?: PaperEngine.simulate(entry, tp, 1.0, side, fee).pnl
            val budget = equity * rules.r6RiskPct / 100.0
            val marginCap = equity * rules.leverage * rules.h3MarginPct / 100.0
            val riskCap = if (stop != entry && unitRisk > 0.0) budget / unitRisk else 0.0

            val step = BigDecimal.valueOf(qtyStep)
            val marginQty = BigDecimal.valueOf(marginCap).divide(BigDecimal.valueOf(entry), MathContext.DECIMAL128)
            val rawQty = minOf(BigDecimal.valueOf(riskCap), marginQty)
            val qty = rawQty.divide(step, 0, RoundingMode.DOWN).multiply(step).toDouble()
            val notional = qty * entry
            return Sizing(
                qty = qty,
                notional = notional,
                margin = notional / rules.leverage,
                risk = qty * unitRisk,
                reward = qty * unitReward,
                fees = qty * (unitRisk - abs(stop - entry)),
                netRr = if (unitRisk > 0.0) unitReward / unitRisk else 0.0,
            )
        }
    }
}
