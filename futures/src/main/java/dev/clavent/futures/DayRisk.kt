package dev.clavent.futures

/** What today made, what the open trades may still take, and what the daily limit leaves: the gate's own numbers (H4). */
data class DayRisk(
    /** The most a day may lose, in USDT. */
    val limit: Double,
    /** Since the day began, open trades at their present price included. */
    val result: Double,
    /** What each open or waiting trade still loses from here at its stop. */
    val bets: List<OpenBet>,
) {
    val lost: Double get() = (-result).coerceAtLeast(0.0)
    val risk: Double get() = bets.sumOf { it.risk }

    /** The day when every stop is hit now. */
    val worst: Double get() = result - risk

    /** What a new trade may still put at risk today. */
    val free: Double get() = limit - lost - risk

    /** Too little to speak of: half a dollar, and less on a small account, where half a dollar can be most of the day's limit. */
    val small: Double get() = minOf(0.5, limit * 0.05)

    companion object {
        /** Null while the account or its value at the start of the day is unknown. */
        fun of(
            account: AccountState?,
            rules: RuleSet,
        ): DayRisk? {
            val start = account?.dayStartEquity?.takeIf { it.isFinite() && it > 0.0 } ?: return null
            val equity = account.equity?.takeIf { it.isFinite() } ?: return null
            return DayRisk(start * rules.h4DailyLossPct / 100.0, equity - start, account.openBets)
        }
    }
}

/**
 * About where the exchange would close [p] by force, from the leverage in force and the free account: the same estimate the
 * gate makes before an entry (H10). Null when the account is unknown or it is too far away to happen.
 */
fun forcedPrice(
    p: Position,
    account: AccountState?,
    rules: RuleSet,
): Double? {
    val equity = account?.equity ?: return null
    if (p.kind != Kind.REAL || p.entry <= 0 || p.qty <= 0) return null
    val way = Liquidation.distance(p.entry * p.qty, equity - account.openRisk, rules)
    if (way >= 0.95) return null
    return p.entry * (1 - way * if (p.side == Side.LONG) 1 else -1)
}
