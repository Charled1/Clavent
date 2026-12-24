package dev.clavent.invest.db

import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.budget.db.BudgetDatabase
import dev.clavent.invest.AssetClass
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
class InvestDaoTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: BudgetDatabase
    private val dao get() = db.investDao()

    @Before fun open() {
        db = BudgetDatabase.inMemory(context)
    }

    @After fun close() = db.close()

    private fun asset(
        cls: AssetClass = AssetClass.BIST,
        symbol: String = "THYAO",
    ) = dao.insertAsset(AssetRow(cls = cls, symbol = symbol, name = symbol, currency = "TRY"))

    private fun trade(
        assetId: Long,
        entryId: Long? = null,
        qty: String = "10",
    ) = TradeRow(
        assetId = assetId,
        side = TradeSide.BUY,
        quantity = BigDecimal(qty),
        price = BigDecimal("100"),
        fee = BigDecimal.ZERO,
        currency = "TRY",
        date = LocalDate.parse("2026-11-20"),
        source = TradeSource.CHAT,
        entryId = entryId,
    )

    @Test fun sameClassAndSymbolTwiceFails() {
        asset()
        assertThrows(SQLiteConstraintException::class.java) { asset() }
        asset(AssetClass.CRYPTO, "THYAO") // another class may reuse the symbol
        assertEquals(2, dao.assets().size)
    }

    @Test fun entryLinksOnlyOnce() {
        val a = asset()
        dao.insertTrade(trade(a, entryId = 7))
        dao.insertTrade(trade(a)) // unlinked trades are free
        dao.insertTrade(trade(a))
        assertThrows(SQLiteConstraintException::class.java) { dao.insertTrade(trade(a, entryId = 7)) }
        assertEquals(7L, dao.tradeForEntry(7)?.entryId)
    }

    @Test fun latestPricesOnePerAsset() {
        val a = asset()
        val b = asset(AssetClass.CRYPTO, "BTC")
        val t = LocalDateTime.parse("2026-11-26T10:00")
        dao.insertPrice(PriceRow(assetId = a, at = t, price = BigDecimal("1"), currency = "TRY", source = "yahoo", origin = PriceOrigin.FEED))
        dao.insertPrice(PriceRow(assetId = a, at = t.plusHours(1), price = BigDecimal("2"), currency = "TRY", source = "yahoo", origin = PriceOrigin.FEED))
        dao.insertPrice(PriceRow(assetId = b, at = t, price = BigDecimal("3"), currency = "USD", source = "binance", origin = PriceOrigin.FEED))
        val latest = dao.latestPrices().associateBy { it.assetId }
        assertEquals(2, latest.size)
        assertEquals(0, BigDecimal("2").compareTo(latest.getValue(a).price))
    }

    @Test fun decimalsRoundTripExactly() {
        val a = asset(AssetClass.CRYPTO, "BTC")
        dao.insertTrade(trade(a, qty = "0.00012345"))
        val back = dao.trades().single().quantity
        assertEquals("0.00012345", back.toPlainString())
    }
}
