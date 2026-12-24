package dev.clavent.futures

import kotlinx.serialization.Serializable

/** User-controlled R/H thresholds. Only [RuleKey] entries may be varied by an experiment. */
@Serializable
data class RuleSet(
    val r1BtcMinPct: Double = 0.0,
    val r2BufferPct: Double = 0.5,
    val r4TpAtr3dMult: Double = 1.5,
    val r5Losses: Int = 2,
    val r5PauseHours: Int = 24,
    val r6RiskPct: Double = FuturesCaps.START_RISK_PCT,
    val r7aWickMult: Double = 0.002,
    val r7bAtrMult: Double = 1.2,
    val r8aTradesPerDay: Int = 1,
    val r8bMinRr: Double = 2.5,
    val feeRoundTrip: Double = 0.001,
    val r9BreakevenRoi: Double = 15.0,
    val r9BreakevenPricePct: Double = 2.0,
    val r9PartialRoi: Double = 20.0,
    val h3MarginPct: Double = 60.0,
    val h4DailyLossPct: Double = FuturesCaps.START_DAILY_LOSS_PCT,
    val h5MinNotional: Double = 5.0,
    val leverage: Int = 5,
    val marginMode: String = "cross",
    /** Positions and waiting entries the real account may hold at once (ADR-0096). */
    val h1OpenPositions: Int = 1,
    /** How far the account may fall from its highest point; real entries stop while it is lower than that (ADR-0103). */
    val h9DrawdownPct: Double = FuturesCaps.START_DRAWDOWN_PCT,
    val leverageCeiling: Int = FuturesCaps.START_LEVERAGE_CEILING,
) {
    /** What orders are opened with: never more leverage than the ceiling in force. */
    fun inForce(): RuleSet = if (leverage > leverageCeiling) copy(leverage = leverageCeiling) else this

    companion object {
        /**
         * Fail-closed sentinel for unreadable stored rules (G1/D6): `r8aTradesPerDay = 0`
         * fails OrderGate's threshold validation, so every gate check blocks with RULE
         * until the user re-saves a valid daily limit. Never persisted as-is by loaders;
         * saves always go through the validated setters.
         */
        val BLOCKED: RuleSet = RuleSet(r8aTradesPerDay = 0)
    }

    fun withValue(
        key: RuleKey,
        value: Double,
    ): RuleSet =
        when (key) {
            RuleKey.R1 -> copy(r1BtcMinPct = value)
            RuleKey.R2 -> copy(r2BufferPct = value)
            RuleKey.R4 -> copy(r4TpAtr3dMult = value)
            RuleKey.R6 -> copy(r6RiskPct = value)
            RuleKey.R7A -> copy(r7aWickMult = value)
            RuleKey.R7B -> copy(r7bAtrMult = value)
            RuleKey.R8B -> copy(r8bMinRr = value)
            RuleKey.R9_BREAKEVEN_ROI -> copy(r9BreakevenRoi = value)
            RuleKey.R9_BREAKEVEN_PRICE_PCT -> copy(r9BreakevenPricePct = value)
            RuleKey.R9_PARTIAL_ROI -> copy(r9PartialRoi = value)
        }

    fun value(key: RuleKey): Double =
        when (key) {
            RuleKey.R1 -> r1BtcMinPct
            RuleKey.R2 -> r2BufferPct
            RuleKey.R4 -> r4TpAtr3dMult
            RuleKey.R6 -> r6RiskPct
            RuleKey.R7A -> r7aWickMult
            RuleKey.R7B -> r7bAtrMult
            RuleKey.R8B -> r8bMinRr
            RuleKey.R9_BREAKEVEN_ROI -> r9BreakevenRoi
            RuleKey.R9_BREAKEVEN_PRICE_PCT -> r9BreakevenPricePct
            RuleKey.R9_PARTIAL_ROI -> r9PartialRoi
        }
}

/** Numeric R thresholds an EXPERIMENT position may change exactly one of. */
enum class RuleKey(
    val id: String,
    val tightenIsLower: Boolean,
) {
    R1("R1", false),
    R2("R2", false),
    R4("R4", true),
    R6("R6", true),
    R7A("R7a", false),
    R7B("R7b", false),
    R8B("R8b", false),
    R9_BREAKEVEN_ROI("R9", true),
    R9_BREAKEVEN_PRICE_PCT("R9", true),
    R9_PARTIAL_ROI("R9", true),
}
