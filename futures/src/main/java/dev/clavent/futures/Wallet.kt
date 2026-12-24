package dev.clavent.futures

/** One environment's wallet as the Futures screen shows it. */
sealed interface WalletRead {
    data class Ok(val account: FuturesAccount) : WalletRead

    /** Binance refused the key; [code] is its error code (-1022 bad signature, -2015 unknown key / IP / permission). */
    data class Refused(val code: Int) : WalletRead

    /** No key saved for that environment: nothing was asked. */
    data object NoKey : WalletRead

    /** Network, rate limit or an unreadable answer. */
    data object Failed : WalletRead
}

/**
 * The virtual portfolio: its limit [start], what its closed trades made and the margin its open and waiting ones hold.
 * Paper and experiment trades only, and only those of the current portfolio (a reset starts a new one).
 */
data class PaperPortfolio(
    val start: Double,
    val realized: Double,
    val used: Double,
    val closed: Int,
    val open: Int,
    val pending: Int = 0,
) {
    val balance: Double get() = start + realized
    val free: Double get() = balance - used

    /** No room for one more trade. */
    val exhausted: Boolean get() = free + 1e-9 < start * TRADE_PCT / 100.0

    /** Every trade uses the same share of the limit, so results compare and one loss does not shrink the next. */
    fun sizing(
        entry: Double,
        stop: Double,
        tp: Double,
        rules: RuleSet,
        qtyStep: Double,
        plan: PositionPlan? = null,
    ): Sizing = Sizing.compute(entry, stop, tp, start, rules.copy(h3MarginPct = TRADE_PCT), qtyStep, plan)

    companion object {
        const val TRADE_PCT = 10.0

        fun of(
            positions: List<Position>,
            start: Double,
            resetAt: Long,
            leverage: Int = 5,
        ): PaperPortfolio {
            val own = positions.filter { (it.kind == Kind.PAPER || it.kind == Kind.EXPERIMENT) && it.portfolio == resetAt }
            val (closed, open) = own.partition { it.closedAt != null }
            return PaperPortfolio(
                start = start,
                realized = closed.sumOf { it.pnl ?: it.realizedPnl } + open.sumOf { it.realizedPnl },
                used = open.sumOf { it.margin ?: (it.qty * it.entry / leverage) },
                closed = closed.size,
                open = open.count { it.pendingUntil == null },
                pending = open.count { it.pendingUntil != null },
            )
        }
    }
}
