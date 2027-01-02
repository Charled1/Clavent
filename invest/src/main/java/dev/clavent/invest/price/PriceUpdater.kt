package dev.clavent.invest.price

import dev.clavent.budget.Money
import dev.clavent.country.Home
import dev.clavent.invest.AssetClass
import dev.clavent.invest.CashFunds
import dev.clavent.invest.InvestMath
import dev.clavent.invest.InvestRepo
import dev.clavent.invest.PortfolioView
import dev.clavent.invest.db.AssetRow
import dev.clavent.invest.db.PriceOrigin
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

data class TickResult(
    val updated: Int,
    val failedSources: Set<String>,
)

/**
 * Model-free price refresh (spec "Fiyatlar", ADR-0004 principle). Crypto from Binance, funds from TEFAS, everything else
 * from Yahoo. Gram and çeyrek gold are computed from the ounce price and USD/TRY; the rate itself is kept on a hidden
 * (archived) COMMODITY asset [PortfolioView.USDTRY]. A row's time is when it was fetched, so a market that is closed
 * today still counts as up to date once its last close was read today.
 */
class PriceUpdater(
    private val repo: InvestRepo,
    readers: List<PriceReader>,
) {
    private val bySource = readers.associateBy { it.source }
    private var compactedOn: LocalDate? = null

    suspend fun tick(now: LocalDateTime): TickResult {
        val live = repo.assets().filter { !it.archived && it.cls != AssetClass.DEPOSIT && it.symbol != PortfolioView.USDTRY }
        val needsRate = Money.code != "USD" && live.any { it.currency == "USD" || it.isDerivedGold() }
        val rateAsset = if (needsRate) repo.ensureAsset(AssetClass.COMMODITY, PortfolioView.USDTRY, Money.code, archived = true) else null
        val due = live.filter { PriceSchedule.due(it.cls, repo.latest(it.id)?.at, now) }
        val rateDue = rateAsset != null && (PriceSchedule.due(AssetClass.COMMODITY, repo.latest(rateAsset.id)?.at, now) || due.any { it.isDerivedGold() })
        var updated = 0
        val failed = mutableSetOf<String>()

        fun record(
            asset: AssetRow,
            price: BigDecimal,
            currency: String,
            source: String,
        ) {
            repo.recordPrice(asset.id, price, currency, source, PriceOrigin.FEED, now)
            updated++
        }

        suspend fun ask(
            source: String,
            symbols: List<String>,
        ): Map<String, Quote> {
            if (symbols.isEmpty()) return emptyMap()
            val reader = bySource[source] ?: return emptyMap<String, Quote>().also { failed += source }
            val quotes = runCatching { reader.read(symbols.distinct()) }.getOrDefault(emptyMap())
            if (symbols.any { it !in quotes }) failed += source
            return quotes
        }

        val crypto = due.filter { it.cls == AssetClass.CRYPTO }
        val cq = ask("binance", crypto.map { it.symbol })
        crypto.forEach { a -> cq[a.symbol]?.let { record(a, it.price, it.currency, it.source) } }

        val funds = due.filter { it.cls == AssetClass.FUND }
        val tefas = Home.now.code == "TR"
        val fq = ask(if (tefas) "tefas" else "yahoo", funds.map { it.symbol })
        funds.forEach { a ->
            fq[a.symbol]?.let { q ->
                record(a, q.price, q.currency, q.source)
                // A fund written down by its code only gets its title, which also tells a money market fund; a name the user gave stays otherwise.
                val title = q.title ?: return@let
                if (a.name == a.symbol || (CashFunds.isMarket(title) && !CashFunds.isMarket(a.name))) repo.rename(a.id, CashFunds.title(title))
            }
        }

        val gold = due.filter { it.isDerivedGold() }
        val yahooAssets = due.filter { it.cls in YAHOO && !it.isDerivedGold() }
        val tickers = yahooAssets.map { YahooReader.ticker(it.cls, it.symbol) }.toMutableList()
        if (rateDue) tickers += USDTRY_TICKER
        if (gold.isNotEmpty()) tickers += OUNCE_TICKER
        val yq = ask("yahoo", tickers)
        yahooAssets.forEach { a -> yq[YahooReader.ticker(a.cls, a.symbol)]?.let { record(a, it.price, it.currency, it.source) } }
        if (rateAsset != null) yq[USDTRY_TICKER]?.let { record(rateAsset, it.price, Money.code, it.source) }
        // Only today's rate: an old one would price gram/çeyrek wrongly when today's read failed.
        val rate = if (Money.code == "USD") BigDecimal.ONE else rateAsset?.let { repo.latest(it.id) }?.takeIf { it.at.toLocalDate() == now.toLocalDate() }?.price
        val ounce = yq[OUNCE_TICKER]
        if (rate != null && ounce != null) {
            val g = InvestMath.gramFromOunce(ounce.price, rate)
            gold.forEach { a -> record(a, if (a.symbol == "CEYREK") InvestMath.ceyrekFromGram(g) else g, Money.code, ounce.source) }
        }

        if (compactedOn != now.toLocalDate()) {
            runCatching { repo.compactPrices(now) }
            compactedOn = now.toLocalDate()
        }
        return TickResult(updated, failed)
    }

    private fun AssetRow.isDerivedGold() = cls == AssetClass.GOLD && (symbol == "GRAM" || symbol == "CEYREK")

    private companion object {
        val YAHOO = setOf(AssetClass.BIST, AssetClass.GOLD, AssetClass.COMMODITY)
        val USDTRY_TICKER: String get() = "USD${Money.code}=X"
        const val OUNCE_TICKER = "GC=F"
    }
}
