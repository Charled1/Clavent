package dev.clavent.invest

import dev.clavent.budget.Money
import dev.clavent.invest.db.DepositRow
import dev.clavent.invest.db.TradeRow
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** What a list of trades adds up to. Amounts are in the trades' own currency. */
data class Holding(
    val quantity: BigDecimal,
    val avgCost: BigDecimal,
    val realized: BigDecimal,
    val realizedThisYear: BigDecimal,
)

/** Portfolio arithmetic (spec "Hesaplar"): average-cost method, conversions, deposit interest, allocation. */
object InvestMath {
    private val MC = MathContext.DECIMAL64
    private val OUNCE_GRAMS = BigDecimal("31.1035")

    /** A çeyrek weighs 1.75 g of 22 carat gold; the gram price is for pure gold, so only 916 parts in a thousand of it count. */
    private val CEYREK_GRAMS = BigDecimal("1.75").multiply(BigDecimal("0.916"))
    private val DAYS_IN_YEAR = BigDecimal(365)
    private val HUNDRED = BigDecimal(100)

    /**
     * Average cost: a buy (fee included in its cost) moves the average, a sell does not; realized profit of a sell is
     * quantity × (price − average) − fee.
     */
    fun holding(
        trades: List<TradeRow>,
        year: Int,
    ): Holding {
        var qty = BigDecimal.ZERO
        var avg = BigDecimal.ZERO
        var realized = BigDecimal.ZERO
        var thisYear = BigDecimal.ZERO
        for (t in trades.sortedWith(compareBy({ it.date }, { it.id }))) {
            when (t.side) {
                TradeSide.BUY -> {
                    val cost = qty.multiply(avg, MC).add(t.quantity.multiply(t.price, MC), MC).add(t.fee, MC)
                    qty = qty.add(t.quantity, MC)
                    avg = if (qty.signum() == 0) BigDecimal.ZERO else cost.divide(qty, MC)
                }
                TradeSide.SELL -> {
                    val gain = t.quantity.multiply(t.price.subtract(avg, MC), MC).subtract(t.fee, MC)
                    realized = realized.add(gain, MC)
                    if (t.date.year == year) thisYear = thisYear.add(gain, MC)
                    qty = qty.subtract(t.quantity, MC)
                    if (qty.signum() <= 0) {
                        qty = BigDecimal.ZERO
                        avg = BigDecimal.ZERO
                    }
                }
            }
        }
        return Holding(qty, avg, realized, thisYear)
    }

    /**
     * Whether a sell of [qty] on [date] keeps the holding at or above zero at every point when the trades are replayed by
     * date, so a backdated sell cannot borrow from a later buy or starve a later sell.
     */
    fun canSell(
        trades: List<TradeRow>,
        qty: BigDecimal,
        date: LocalDate,
    ): Boolean {
        val probe =
            TradeRow(id = Long.MAX_VALUE, assetId = 0, side = TradeSide.SELL, quantity = qty, price = BigDecimal.ZERO, fee = BigDecimal.ZERO, currency = "", date = date, source = TradeSource.MANUAL, entryId = null)
        var held = BigDecimal.ZERO
        for (t in (trades + probe).sortedWith(compareBy({ it.date }, { it.id }))) {
            held = if (t.side == TradeSide.BUY) held.add(t.quantity, MC) else held.subtract(t.quantity, MC)
            if (held.signum() < 0) return false
        }
        return true
    }

    /** Whether replaying [trades] by date never takes the holding below zero (checked before a trade is removed or edited). */
    fun consistent(trades: List<TradeRow>): Boolean {
        var held = BigDecimal.ZERO
        for (t in trades.sortedWith(compareBy({ it.date }, { it.id }))) {
            held = if (t.side == TradeSide.BUY) held.add(t.quantity, MC) else held.subtract(t.quantity, MC)
            if (held.signum() < 0) return false
        }
        return true
    }

    /** A price in TRY; a USD price needs the rate, and without it the answer is unknown (null), never zero. */
    fun toTry(
        price: BigDecimal,
        currency: String,
        usdTry: BigDecimal?,
    ): BigDecimal? =
        when (currency) {
            Money.code -> price
            "USD" -> usdTry?.let { price.multiply(it, MC) }
            else -> null
        }

    fun gramFromOunce(
        ounceUsd: BigDecimal,
        usdTry: BigDecimal,
    ): BigDecimal = ounceUsd.multiply(usdTry, MC).divide(OUNCE_GRAMS, MC)

    fun ceyrekFromGram(g: BigDecimal): BigDecimal = g.multiply(CEYREK_GRAMS, MC)

    /** Principal plus simple interest accrued so far; interest stops at maturity and never goes below zero. */
    fun depositValue(
        d: DepositRow,
        today: LocalDate,
    ): BigDecimal {
        val until = if (today.isAfter(d.end)) d.end else today
        val days = ChronoUnit.DAYS.between(d.start, until).coerceAtLeast(0)
        return d.principal.add(interest(d, days), MC)
    }

    fun depositMaturity(d: DepositRow): BigDecimal = d.principal.add(interest(d, ChronoUnit.DAYS.between(d.start, d.end).coerceAtLeast(0)), MC)

    private fun interest(
        d: DepositRow,
        days: Long,
    ): BigDecimal = d.principal.multiply(d.annualRate, MC).divide(HUNDRED, MC).multiply(BigDecimal(days), MC).divide(DAYS_IN_YEAR, MC)

    /** Share of each class in percent; an empty or all-zero portfolio has no shares. */
    fun allocation(values: Map<AssetClass, BigDecimal>): Map<AssetClass, Double> {
        val total = values.values.fold(BigDecimal.ZERO) { a, b -> a.add(b, MC) }
        if (total.signum() <= 0) return emptyMap()
        return values.mapValues { (_, v) -> v.divide(total, MC).toDouble() * 100 }
    }

    /** Points above (+) or below (−) the target; no target, no deviation. */
    fun deviation(
        share: Double,
        target: Int?,
    ): Double? = target?.let { share - it }
}
