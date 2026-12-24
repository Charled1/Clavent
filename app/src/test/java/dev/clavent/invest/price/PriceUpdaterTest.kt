package dev.clavent.invest.price

import dev.clavent.invest.AssetClass
import dev.clavent.invest.InvestMath
import dev.clavent.invest.InvestRepo
import dev.clavent.invest.PortfolioView
import dev.clavent.invest.WriteResult
import dev.clavent.invest.db.AssetRow
import dev.clavent.invest.db.PriceOrigin
import dev.clavent.invest.db.PriceRow
import dev.clavent.invest.db.TradeRow
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/** Only what the updater uses; everything else is not reached. */
internal class MemoryInvestRepo(
    initial: List<AssetRow>,
) : InvestRepo {
    val assets = initial.toMutableList()
    val prices = mutableListOf<PriceRow>()

    override fun view(
        today: LocalDate,
        now: LocalDateTime,
    ): PortfolioView = throw UnsupportedOperationException()

    override fun observe(): Flow<Unit> = emptyFlow()

    override fun addTrade(
        cls: AssetClass,
        symbol: String,
        name: String?,
        side: TradeSide,
        quantity: BigDecimal,
        price: BigDecimal,
        fee: BigDecimal,
        date: LocalDate,
        source: TradeSource,
        entryId: Long?,
    ): WriteResult = throw UnsupportedOperationException()

    override fun setTarget(
        cls: AssetClass,
        percent: Int?,
    ): WriteResult = throw UnsupportedOperationException()

    override fun addDeposit(
        bank: String,
        principal: BigDecimal,
        annualRate: BigDecimal,
        start: LocalDate,
        end: LocalDate,
        net: Boolean,
    ): WriteResult = throw UnsupportedOperationException()

    override fun closeDeposit(
        assetId: Long,
        renewedEnd: LocalDate?,
        renewedRate: BigDecimal?,
    ): WriteResult = throw UnsupportedOperationException()

    override fun recordPrice(
        assetId: Long,
        price: BigDecimal,
        currency: String,
        source: String,
        origin: PriceOrigin,
        at: LocalDateTime,
    ): WriteResult {
        prices += PriceRow(prices.size + 1L, assetId, at, price, currency, source, origin)
        return WriteResult.Ok(prices.size.toLong())
    }

    override fun addNote(
        scope: String,
        text: String,
        at: LocalDateTime,
    ): Long = throw UnsupportedOperationException()

    override fun hideNote(
        id: Long,
        today: LocalDate,
    ) = throw UnsupportedOperationException()

    override fun rename(
        assetId: Long,
        name: String,
    ) {
        assets.replaceAll { if (it.id == assetId) it.copy(name = name) else it }
    }

    var compacted = 0

    override fun compactPrices(now: LocalDateTime) {
        compacted++
    }

    override fun assets(): List<AssetRow> = assets

    override fun latest(assetId: Long): PriceRow? = prices.lastOrNull { it.assetId == assetId }

    override fun history(
        assetId: Long,
        days: Int,
        now: LocalDateTime,
    ): List<PriceRow> = prices.filter { it.assetId == assetId }

    override fun trades(assetId: Long) = emptyList<TradeRow>()

    override fun ensureAsset(
        cls: AssetClass,
        symbol: String,
        currency: String,
        archived: Boolean,
    ): AssetRow =
        assets.firstOrNull { it.cls == cls && it.symbol == symbol }
            ?: AssetRow(assets.size + 100L, cls, symbol, symbol, currency, archived).also { assets += it }
}

class PriceUpdaterTest {
    private val now = LocalDateTime.parse("2026-11-26T11:00")

    private class Fixed(
        override val source: String,
        val quotes: Map<String, Pair<String, String>>,
    ) : PriceReader {
        val asked = mutableListOf<String>()

        override suspend fun read(symbols: List<String>): Map<String, Quote> {
            asked += symbols
            return symbols.mapNotNull { s -> quotes[s]?.let { (p, c) -> s to Quote(s, BigDecimal(p), c, LocalDateTime.parse("2026-11-26T10:55"), source) } }.toMap()
        }
    }

    private val thy = AssetRow(1, AssetClass.BIST, "THYAO", "THYAO", "TRY")
    private val btc = AssetRow(2, AssetClass.CRYPTO, "BTC", "BTC", "USD")
    private val tte = AssetRow(3, AssetClass.FUND, "TTE", "TTE", "TRY")
    private val gram = AssetRow(4, AssetClass.GOLD, "GRAM", "Gram altın", "TRY")

    private fun yahoo() = Fixed("yahoo", mapOf("THYAO.IS" to ("320" to "TRY"), "GC=F" to ("2000" to "USD"), "USDTRY=X" to ("34" to "TRY")))

    @Test fun oneSourceDownOthersUpdate() =
        runBlocking {
            val repo = MemoryInvestRepo(listOf(thy, btc, tte))
            val r =
                PriceUpdater(repo, listOf(yahoo(), Fixed("binance", mapOf("BTC" to ("60000" to "USD"))), Fixed("tefas", emptyMap())))
                    .tick(LocalDateTime.parse("2026-11-26T19:00"))
            assertEquals(setOf("tefas"), r.failedSources)
            assertTrue(repo.prices.any { it.assetId == 1L })
            assertTrue(repo.prices.any { it.assetId == 2L })
            assertTrue(repo.prices.none { it.assetId == 3L })
        }

    @Test fun aFundLearnsItsTitleFromItsPrice() =
        runBlocking {
            val own = tte.copy(id = 6, symbol = "AFT", name = "Çocuğun fonu")
            val market = tte.copy(id = 7, symbol = "TI1", name = "Kenardaki")
            val repo = MemoryInvestRepo(listOf(tte, own, market))
            val titles = mapOf("TTE" to "BİRİNCİ HİSSE FONU", "AFT" to "İKİNCİ HİSSE FONU", "TI1" to "ÜÇÜNCÜ PARA PİYASASI (TL) FONU")
            val tefas =
                object : PriceReader {
                    override val source = "tefas"

                    override suspend fun read(symbols: List<String>) =
                        symbols.associateWith { Quote(it, BigDecimal.ONE, "TRY", now, source, titles[it]) }
                }
            PriceUpdater(repo, listOf(tefas)).tick(LocalDateTime.parse("2026-11-26T19:00"))
            assertEquals(listOf("Birinci Hisse Fonu", "Çocuğun fonu", "Üçüncü Para Piyasası (TL) Fonu"), repo.assets.map { it.name })
        }

    @Test fun gramGoldFromOunceAndRate() =
        runBlocking {
            val repo = MemoryInvestRepo(listOf(gram))
            PriceUpdater(repo, listOf(yahoo())).tick(now)
            val p = repo.prices.single { it.assetId == 4L }
            assertEquals("TRY", p.currency)
            assertEquals(0, InvestMath.gramFromOunce(BigDecimal(2000), BigDecimal(34)).compareTo(p.price))
            val rate = repo.assets.single { it.symbol == PortfolioView.USDTRY }
            assertTrue(rate.archived)
            assertEquals(0, BigDecimal(34).compareTo(repo.latest(rate.id)!!.price))
        }

    // Review minor: gram/çeyrek must not be computed from an old rate when today's rate could not be read.
    @Test fun noGoldFromAnOldRate() =
        runBlocking {
            val rateAsset = AssetRow(5, AssetClass.COMMODITY, PortfolioView.USDTRY, PortfolioView.USDTRY, "TRY", true)
            val repo = MemoryInvestRepo(listOf(gram, rateAsset))
            repo.prices += PriceRow(1, 5, now.minusDays(2), BigDecimal(30), "TRY", "yahoo", PriceOrigin.FEED)
            PriceUpdater(repo, listOf(Fixed("yahoo", mapOf("GC=F" to ("2000" to "USD"))))).tick(now)
            assertTrue(repo.prices.none { it.assetId == 4L })
        }

    @Test fun goldFromTodaysStoredRate() =
        runBlocking {
            val rateAsset = AssetRow(5, AssetClass.COMMODITY, PortfolioView.USDTRY, PortfolioView.USDTRY, "TRY", true)
            val repo = MemoryInvestRepo(listOf(gram, rateAsset))
            repo.prices += PriceRow(1, 5, now.minusMinutes(30), BigDecimal(34), "TRY", "yahoo", PriceOrigin.FEED)
            PriceUpdater(repo, listOf(Fixed("yahoo", mapOf("GC=F" to ("2000" to "USD"))))).tick(now)
            assertEquals(0, InvestMath.gramFromOunce(BigDecimal(2000), BigDecimal(34)).compareTo(repo.prices.single { it.assetId == 4L }.price))
        }

    @Test fun noNetworkNoThrow() =
        runBlocking {
            val repo = MemoryInvestRepo(listOf(thy, btc, tte, gram))
            val r = PriceUpdater(repo, listOf(Fixed("yahoo", emptyMap()), Fixed("binance", emptyMap()), Fixed("tefas", emptyMap()))).tick(now)
            assertEquals(0, r.updated)
        }

    @Test fun notDueNotAsked() =
        runBlocking {
            val repo = MemoryInvestRepo(listOf(btc))
            val binance = Fixed("binance", mapOf("BTC" to ("60000" to "USD")))
            val u = PriceUpdater(repo, listOf(binance))
            u.tick(now)
            u.tick(now.plusMinutes(5))
            assertEquals(listOf("BTC"), binance.asked)
        }
}
