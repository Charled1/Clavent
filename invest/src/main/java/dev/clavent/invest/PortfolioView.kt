package dev.clavent.invest

import dev.clavent.budget.Money
import dev.clavent.budget.db.EntryRow
import dev.clavent.invest.db.AssetRow
import dev.clavent.invest.db.DepositRow
import dev.clavent.invest.db.NoteRow
import dev.clavent.invest.db.PriceRow
import dev.clavent.invest.db.TargetRow
import dev.clavent.invest.db.TradeRow
import dev.clavent.invest.price.PriceSchedule
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * One holding as the screen and the agent see it. [valueTry] is null when it cannot be priced in TRY (no price yet, or a
 * USD price without the USD/TRY rate); such an asset is left out of the totals and marks its class [ClassView.hasStale].
 */
data class AssetView(
    val asset: AssetRow,
    val holding: Holding,
    val lastPrice: PriceRow?,
    val valueTry: BigDecimal?,
    val costTry: BigDecimal,
    val stale: Boolean,
    val deposit: DepositRow?,
    /** All-time realized profit in TRY; null for a USD asset while the rate is unknown. */
    val realizedTry: BigDecimal? = null,
)

data class ClassView(
    val cls: AssetClass,
    val valueTry: BigDecimal,
    val costTry: BigDecimal,
    val share: Double,
    val target: Int?,
    val deviation: Double?,
    val assets: List<AssetView>,
    val hasStale: Boolean,
) {
    /** Some holding has no lira value, so the totals cover only the priced ones. */
    val partial: Boolean get() = assets.any { it.valueTry == null }

    /** Nothing here has a lira value: the zero totals mean "unknown", not "worth nothing". */
    val unknown: Boolean get() = assets.isNotEmpty() && assets.all { it.valueTry == null }
}

data class PortfolioView(
    val totalTry: BigDecimal,
    val costTry: BigDecimal,
    val realizedThisYear: BigDecimal,
    val classes: List<ClassView>,
    val notes: List<NoteRow>,
    val pendingEntries: List<EntryRow>,
    val incompleteRealized: Boolean = false,
    /** Money market funds: held, but not an investment ([CashFunds]); in none of the numbers above. */
    val cash: List<AssetView> = emptyList(),
    /** The one of [cash] the budget counts. */
    val pocket: String? = null,
) {
    val incompleteValue: Boolean get() = classes.any { it.partial }

    /** Not one holding has a lira value (see [ClassView.unknown]). */
    val unknownValue: Boolean get() = classes.filter { it.assets.isNotEmpty() }.let { held -> held.isNotEmpty() && held.all { it.unknown } }

    companion object {
        /** The archived COMMODITY asset that carries the dollar's rate in the country's money (written by the price updater, never listed). */
        val USDTRY: String get() = "USD" + Money.code
        private val MC = MathContext.DECIMAL64

        fun build(
            assets: List<AssetRow>,
            trades: List<TradeRow>,
            deposits: List<DepositRow>,
            latest: List<PriceRow>,
            targets: List<TargetRow>,
            notes: List<NoteRow>,
            investEntries: List<EntryRow>,
            today: LocalDate,
            now: LocalDateTime,
            cashFunds: CashFunds = CashFunds(),
        ): PortfolioView {
            val prices = latest.associateBy { it.assetId }
            val rateRow =
                assets.firstOrNull { it.cls == AssetClass.COMMODITY && it.symbol == USDTRY }
                    ?.let { prices[it.id] }?.takeIf { it.currency == Money.code && it.price.signum() > 0 }
            val rate = if (Money.code == "USD") BigDecimal.ONE else rateRow?.price
            val staleRate = Money.code != "USD" && PriceSchedule.stale(AssetClass.COMMODITY, rateRow?.at, now)
            val byAsset = trades.groupBy { it.assetId }
            val depositOf = deposits.associateBy { it.assetId }

            fun realizedTry(
                h: Holding,
                a: AssetRow,
            ) = InvestMath.toTry(h.realized, a.currency, rate)
            val (cash, views) =
                assets.filter { !it.archived }.map { a ->
                    val d = depositOf[a.id]
                    val h = InvestMath.holding(byAsset[a.id].orEmpty(), today.year)
                    if (d != null) {
                        AssetView(a, h, null, InvestMath.depositValue(d, today), d.principal, false, d, BigDecimal.ZERO)
                    } else {
                        val p = prices[a.id]
                        val cost = InvestMath.toTry(h.quantity.multiply(h.avgCost, MC), a.currency, rate)
                        // A TRY quote with an unavailable USD cost must not turn the entire holding into profit.
                        val value =
                            p?.takeIf { cost != null && it.price.signum() > 0 }
                                ?.let { InvestMath.toTry(h.quantity.multiply(it.price, MC), it.currency, rate) }
                        val stale =
                            value == null || PriceSchedule.stale(a.cls, p?.at, now) ||
                                (staleRate && (a.currency == "USD" || p?.currency == "USD"))
                        AssetView(a, h, p, value, if (value == null) BigDecimal.ZERO else requireNotNull(cost), stale, null, realizedTry(h, a))
                    }
                }.partition { cashFunds.hides(it.asset) }
            val targetOf = targets.associate { it.cls to it.percent }
            val grouped = views.groupBy { it.asset.cls }
            val values = grouped.mapValues { (_, list) -> sum(list.mapNotNull { it.valueTry }) }
            val shares = InvestMath.allocation(values)
            val classes =
                AssetClass.entries.filter { it in grouped || it in targetOf }.map { cls ->
                    val list = grouped[cls].orEmpty()
                    val share = shares[cls] ?: 0.0
                    ClassView(
                        cls = cls,
                        valueTry = values[cls] ?: BigDecimal.ZERO,
                        costTry = sum(list.map { it.costTry }),
                        share = share,
                        target = targetOf[cls],
                        deviation = InvestMath.deviation(share, targetOf[cls]),
                        assets = list,
                        hasStale = list.any { it.stale },
                    )
                }
            // O-11: realized profit is summed over every asset, archived ones included — selling
            // everything archives the asset (InvestRepo), and its closed profit must stay in the
            // year's total even though the position itself leaves the screen. The archived USDTRY
            // rate asset has no trades, so it contributes zero.
            var incompleteRealized = false
            val realized =
                sum(
                    assets.filterNot(cashFunds::hides).mapNotNull { a ->
                        val profit = InvestMath.holding(byAsset[a.id].orEmpty(), today.year).realizedThisYear
                        val converted = InvestMath.toTry(profit, a.currency, rate)
                        if (profit.signum() != 0 && converted == null) incompleteRealized = true
                        converted
                    },
                )
            val linked = trades.mapNotNull { it.entryId }.toSet()
            return PortfolioView(
                totalTry = sum(classes.map { it.valueTry }),
                costTry = sum(classes.map { it.costTry }),
                realizedThisYear = realized,
                classes = classes,
                notes = notes.filter { it.hiddenUntil == null || it.hiddenUntil.isBefore(today) },
                incompleteRealized = incompleteRealized,
                pendingEntries = investEntries.filter { it.id !in linked },
                cash = cash,
                pocket = cashFunds.pocket,
            )
        }

        private fun sum(values: List<BigDecimal>): BigDecimal = values.fold(BigDecimal.ZERO) { a, b -> a.add(b, MC) }
    }
}
