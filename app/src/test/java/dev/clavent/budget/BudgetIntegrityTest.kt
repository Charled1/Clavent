package dev.clavent.budget

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.clavent.budget.db.BudgetDatabase
import dev.clavent.budget.db.MainMoneyPrefs
import dev.clavent.budget.db.RoomBudgetStore
import dev.clavent.budget.db.RoomMainMoneyData
import dev.clavent.invest.AssetClass
import dev.clavent.invest.FundPlacesPrefs
import dev.clavent.invest.RoomInvestRepo
import dev.clavent.invest.WriteResult
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class BudgetIntegrityTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val date = LocalDate.of(2026, 12, 19)
    private val ym = YearMonth.from(date)

    private fun withDatabase(block: (BudgetDatabase) -> Unit) {
        val db = BudgetDatabase.inMemory(context)
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    @Test fun duplicateAndNextMonthDoNotChangeThisMonthsBalance() {
        withDatabase { db ->
            val store = RoomBudgetStore(db)
            val money = RoomMainMoneyData({ db }, MainMoneyPrefs(context)) { null }
            val record = Entry(date, 45_050, Kind.INCOME, "Maaş", "", "")
            store.insertChecked(record)
            assertThrows(DuplicateEntry::class.java) { store.insertChecked(record.copy(source = EntrySource.RECEIPT)) }
            store.insertChecked(record.copy(date = date.plusMonths(1)))
            store.insertChecked(record.copy(kind = Kind.TRANSFER, category = "Hesaplar arası"))
            assertEquals(2, store.read(ym).entries.size)
            val start = ym.atDay(1)
            assertEquals(45_050L, MainMoney.split(money.carried(start), money.month(start)).balance)
        }
    }

    @Test fun theBudgetsFundLeavesThePortfolioAndComesBackWhenAsked() {
        withDatabase { db ->
            val repo = RoomInvestRepo({ db }, FundPlacesPrefs(context), pocket = { "FIL" })
            repo.addTrade(AssetClass.FUND, "FIL", null, TradeSide.BUY, BigDecimal(100), BigDecimal.ONE, BigDecimal.ZERO, date, TradeSource.CHAT, null)
            assertEquals(listOf("FIL"), repo.view(date).cash.map { it.asset.name })
            assertTrue(repo.view(date).classes.isEmpty())
            // A saving goal tied to it keeps seeing its value.
            assertEquals("FIL", RoomMainMoneyData({ db }, MainMoneyPrefs(context)) { repo }.assetName(repo.assets().single().id))
            repo.placeFund("FIL", true)
            repo.rename(repo.assets().single().id, "Örnek Para Piyasası Fonu")
            val again = RoomInvestRepo({ db }, FundPlacesPrefs(context), pocket = { "FIL" }).view(date)
            assertEquals(listOf("Örnek Para Piyasası Fonu"), again.classes.single().assets.map { it.asset.name })
            assertTrue(again.cash.isEmpty())
        }
    }

    @Test fun removingBudgetRecordKeepsTradeWithoutDanglingReference() {
        withDatabase { db ->
            val store = RoomBudgetStore(db)
            val repo = RoomInvestRepo(db)
            val entry = store.insertChecked(Entry(date, 30000, Kind.INVEST, "Yatırım", "", "")).entries.single()

            fun trade(side: TradeSide) =
                repo.addTrade(
                    AssetClass.BIST, "TEST", null, side, BigDecimal.ONE,
                    BigDecimal(300), BigDecimal.ZERO, date, TradeSource.BUDGET, entry.id,
                )
            assertTrue(trade(TradeSide.SELL) is WriteResult.Rejected)
            assertTrue(trade(TradeSide.BUY) is WriteResult.Ok)
            assertTrue(trade(TradeSide.BUY) is WriteResult.Rejected)
            store.update(ym) { it.copy(entries = emptyList()) }
            assertNull(db.investDao().trades().single().entryId)
        }
    }
}
