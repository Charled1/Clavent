package dev.clavent.futures

/** Why a trade did not go by its plan. */
enum class OffPlan { BY_HAND, FORCED, LOST_MORE, STEP_REFUSED }

data class DayTrade(
    val position: Position,
    val net: Double,
    val off: OffPlan?,
)

/** One day's money, from what the trades moved to what was left. Each cost is negative; null where nothing is recorded. */
data class DayMoney(
    val moved: Double,
    val commission: Double?,
    /** A virtual trade's commission and slippage are booked together. */
    val withSlippage: Boolean,
    val funding: Double?,
    val net: Double,
) {
    val costs: Double get() = (commission ?: 0.0) + (funding ?: 0.0)
}

/** One account's day as the report page draws it: real trades when there were any, else the virtual ones; never both. */
class DayStory(
    val kind: Kind,
    val money: DayMoney,
    val trades: List<DayTrade>,
) {
    companion object {
        /** Null for a day on which no trade ended with a known result. */
        fun of(
            report: DailyReport,
            positions: List<Position>,
        ): DayStory? {
            val section = listOf(Kind.REAL, Kind.PAPER).firstNotNullOfOrNull { k -> report.sections.firstOrNull { it.kind == k && it.net != null } }
            val net = section?.net ?: return null
            val start = DailyReportBuilder.startOf(report.date)
            val end = DailyReportBuilder.startOf(report.date.plusDays(1))
            val trades =
                positions.filter { p ->
                    val at = p.closedAt
                    p.kind == section.kind && at != null && at in start until end && !p.reconciliationUnknown && !p.unfilled
                }.sortedBy { it.closedAt }.mapNotNull { p -> p.pnl?.takeIf { it.isFinite() }?.let { DayTrade(p, it, off(p)) } }
            val c = section.costs
            val commission = listOfNotNull(c.commission, c.commissionEstimated).takeIf { it.isNotEmpty() }?.sum()
            val funding = listOfNotNull(c.funding, c.fundingEstimated).takeIf { it.isNotEmpty() }?.sum()
            val moved = net - (commission ?: 0.0) - (funding ?: 0.0)
            return DayStory(section.kind, DayMoney(moved, commission, section.kind != Kind.REAL, funding, net), trades)
        }

        private fun off(p: Position): OffPlan? {
            val r = p.r
            return when {
                p.exitReason == ExitReason.LIQUIDATION_GUARD -> OffPlan.FORCED
                p.exitReason == ExitReason.MANUAL || p.exitReason == null -> OffPlan.BY_HAND
                r != null && r < DailyReportBuilder.OVER_PLAN_R -> OffPlan.LOST_MORE
                p.planFailure != null -> OffPlan.STEP_REFUSED
                else -> null
            }
        }
    }
}
