package dev.clavent.futures

import java.time.Instant

/** Shapes shared by the read-only futures tools: ISO times, close reasons and the fixed gate rules as text. */
internal object FuturesReadModel {
    fun iso(ms: Long?): String? = ms?.let { Instant.ofEpochMilli(it).toString() }

    /** STOP | TP | LIQUIDATED | MANUAL | TIME | INVALIDATION | MOMENTUM | NOT_FILLED. The liquidation guard's close is reported as LIQUIDATED. */
    fun closeReason(p: Position): String? =
        when {
            p.unfilled -> "NOT_FILLED"
            else ->
                when (p.exitReason) {
                    ExitReason.LIQUIDATION_GUARD -> "LIQUIDATED"
                    else -> p.exitReason?.name
                }
        }

    /** The user's fixed R/H gate rules with today's thresholds, so the agent can quote them (they are not learned rules). */
    fun gateRules(r: RuleSet): List<Pair<String, String>> =
        listOf(
            "R1" to "BTC trend must agree: BTC move at least ${r.r1BtcMinPct}% in the trade's direction",
            "R2" to "stop must sit beyond the invalidation level by at least ${r.r2BufferPct}%",
            "R4" to "take-profit within ${r.r4TpAtr3dMult}× the 3-day ATR",
            "R5" to "after ${r.r5Losses} consecutive losses, no new trade for ${r.r5PauseHours} hours",
            "R6" to "risk per trade at most ${r.r6RiskPct}% of equity",
            "R7a" to "stop must be beyond the 12-hour extreme wick (×${r.r7aWickMult} buffer)",
            "R7b" to "stop distance at least 1h ATR × ${r.r7bAtrMult}",
            "R8a" to "at most ${r.r8aTradesPerDay} trade(s) per Istanbul day",
            "R8b" to "reward/risk at least ${r.r8bMinRr}",
            "R9" to "move stop to breakeven at ${r.r9BreakevenRoi}% ROI or ${r.r9BreakevenPricePct}% price; partial close at ${r.r9PartialRoi}% ROI",
            "H1" to "at most ${r.h1OpenPositions} position(s) and waiting entries at once, one per symbol; together within H3 and H4",
            "H3" to "margin use at most ${r.h3MarginPct}% of equity",
            "H4" to "daily loss limit ${r.h4DailyLossPct}% of the day's starting equity",
            "H5" to "order notional at least ${r.h5MinNotional} USDT",
            "H9" to "real entries stop while the account stands ${r.h9DrawdownPct}% or more below its highest point",
            "H10" to "the forced close of the exchange must lie at least ${(FuturesCaps.LIQUIDATION_MARGIN * 100).toInt()}% of the stop distance beyond the stop",
            "H11" to "trades that move together may lose at most ${FuturesCaps.SAME_BET_TRADES} times one trade's risk; the next one is made smaller to fit",
        )
}
