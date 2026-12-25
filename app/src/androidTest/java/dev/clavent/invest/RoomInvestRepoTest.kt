package dev.clavent.invest

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import dev.clavent.budget.db.BudgetDatabase
import dev.clavent.budget.db.EntryRow
import dev.clavent.invest.db.NoteRow
import dev.clavent.invest.db.PriceOrigin
import dev.clavent.invest.db.PriceRow
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
class RoomInvestRepoTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: BudgetDatabase
    private lateinit var repo: RoomInvestRepo
    private val today = LocalDate.parse("2026-11-26")
    private val now = LocalDateTime.parse("2026-11-26T12:00")

    @Before fun open() {
        db = BudgetDatabase.inMemory(context)
        repo = RoomInvestRepo(db)
    }

    @After fun close() = db.close()

    private fun trade(
        side: TradeSide,
        qty: Int,
        symbol: String = "THYAO",
        entryId: Long? = null,
    ) = repo.addTrade(AssetClass.BIST, symbol, null, side, BigDecimal(qty), BigDecimal(300), BigDecimal.ZERO, today, TradeSource.CHAT, entryId)

    @Test fun buyCreatesAssetOnce() {
        assertTrue(trade(TradeSide.BUY, 10) is WriteResult.Ok)
        assertTrue(trade(TradeSide.BUY, 5) is WriteResult.Ok)
        assertEquals(1, repo.assets().size)
        assertEquals(2, db.investDao().trades().size)
    }

    @Test fun tradesOfOneAssetNewestFirst() {
        trade(TradeSide.BUY, 10)
        trade(TradeSide.BUY, 3, symbol = "ASELS")
        trade(TradeSide.SELL, 4)
        val thy = repo.assets().single { it.symbol == "THYAO" }.id
        assertEquals(listOf(TradeSide.SELL, TradeSide.BUY), repo.trades(thy).map { it.side })
    }

    // Review #4: the brake is measured against the last feed price, so agent writes cannot ratchet; one agent write a day.
    @Test fun agentPriceCannotRatchet() {
        trade(TradeSide.BUY, 1)
        val id = repo.assets().single().id
        repo.recordPrice(id, BigDecimal(100), "TRY", "yahoo", PriceOrigin.FEED, now.minusHours(3))
        assertTrue(repo.recordPrice(id, BigDecimal(119), "TRY", "agent", PriceOrigin.AGENT_WEB, now.minusHours(2)) is WriteResult.Ok)
        assertEquals(WriteResult.Rejected(Reason.PRICE_JUMP), repo.recordPrice(id, BigDecimal(110), "TRY", "agent", PriceOrigin.AGENT_WEB, now))
        assertTrue(repo.recordPrice(id, BigDecimal(141), "TRY", "agent", PriceOrigin.AGENT_WEB, now.plusDays(1)) is WriteResult.Rejected)
    }

    // Review minor #2 (re-graded): selling everything archives the asset, so it stops being priced and reported.
    @Test fun sellOutArchives() {
        trade(TradeSide.BUY, 10)
        trade(TradeSide.SELL, 10)
        assertTrue(repo.assets().single().archived)
        trade(TradeSide.BUY, 2)
        assertFalse(repo.assets().single().archived)
    }

    // Review #1 at the repository: a backdated sell before the covering buy is rejected and nothing is written.
    @Test fun backdatedSellRejected() {
        trade(TradeSide.BUY, 10)
        val r = repo.addTrade(AssetClass.BIST, "THYAO", null, TradeSide.SELL, BigDecimal(5), BigDecimal(300), BigDecimal.ZERO, today.minusDays(30), TradeSource.CHAT, null)
        assertEquals(WriteResult.Rejected(Reason.OVERSELL), r)
        assertEquals(1, db.investDao().trades().size)
    }

    // portfolio_remove_trade / portfolio_edit_trade: a fix that would leave a sell unbacked is refused and nothing changes.
    @Test fun removeAndEditKeepHistoryConsistent() {
        trade(TradeSide.BUY, 10)
        trade(TradeSide.SELL, 6)
        val (buy, sell) = repo.allTrades()
        assertEquals(WriteResult.Rejected(Reason.OVERSELL), repo.removeTrade(buy.id))
        assertEquals(WriteResult.Rejected(Reason.OVERSELL), repo.editTrade(buy.id, BigDecimal(5), null, null, null))
        assertEquals(2, repo.allTrades().size)
        assertTrue(repo.editTrade(buy.id, BigDecimal(6), BigDecimal(310), null, null) is WriteResult.Ok)
        assertEquals(0, BigDecimal(310).compareTo(repo.allTrades().first { it.id == buy.id }.price))
        assertTrue("sold out after the edit", repo.assets().single().archived)
        assertTrue(repo.removeTrade(sell.id) is WriteResult.Ok)
        assertFalse(repo.assets().single().archived)
        assertEquals(WriteResult.Rejected(Reason.UNKNOWN_ASSET), repo.removeTrade(9_999))
    }

    @Test fun oversellRejectedNothingWritten() {
        trade(TradeSide.BUY, 30)
        assertEquals(WriteResult.Rejected(Reason.OVERSELL), trade(TradeSide.SELL, 40))
        assertEquals(1, db.investDao().trades().size)
    }

    private fun budgetEntry(kind: Kind): Long =
        db.dao().insertEntry(
            EntryRow(
                date = today,
                amount = 3000,
                kind = kind,
                categoryId = db.dao().categories().first().id,
                note = "",
                method = "",
                source = EntrySource.CHAT,
                createdAt = 1,
                updatedAt = 1,
            ),
        )

    @Test fun sameEntryTwiceRejected() {
        val e = budgetEntry(Kind.INVEST)
        assertTrue(trade(TradeSide.BUY, 10, entryId = e) is WriteResult.Ok)
        assertEquals(WriteResult.Rejected(Reason.ENTRY_USED), trade(TradeSide.BUY, 10, entryId = e))
    }

    // Review minor: entry_id must name an existing budget "Yatırım" record.
    @Test fun entryMustBeAnInvestRecord() {
        assertEquals(WriteResult.Rejected(Reason.BAD_INPUT), trade(TradeSide.BUY, 1, entryId = 999))
        assertEquals(WriteResult.Rejected(Reason.BAD_INPUT), trade(TradeSide.BUY, 1, entryId = budgetEntry(Kind.VARIABLE)))
        assertTrue(repo.assets().isEmpty())
    }

    // Review minor: USDTRY is the hidden rate asset; a trade on it would un-archive it.
    @Test fun rateAssetCannotBeTraded() {
        repo.ensureAsset(AssetClass.COMMODITY, PortfolioView.USDTRY, "TRY", archived = true)
        val r = repo.addTrade(AssetClass.COMMODITY, "usdtry", null, TradeSide.BUY, BigDecimal(1), BigDecimal(34), BigDecimal.ZERO, today, TradeSource.CHAT, null)
        assertEquals(WriteResult.Rejected(Reason.BAD_INPUT), r)
        assertTrue(repo.assets().single().archived)
    }

    // Review minor: compaction keeps the last row of each old day without passing every id as a query variable.
    @Test fun compactManyOldDays() {
        trade(TradeSide.BUY, 1)
        val id = repo.assets().single().id
        val dao = db.investDao()
        val start = now.minusDays(DAYS + 400L)
        db.runInTransaction {
            for (d in 0 until DAYS) {
                for (h in 0..1) {
                    dao.insertPrice(
                        PriceRow(assetId = id, at = start.plusDays(d.toLong()).plusHours(h.toLong()), price = BigDecimal(h + 1), currency = "TRY", source = "yahoo", origin = PriceOrigin.FEED),
                    )
                }
            }
        }
        repo.compactPrices(now)
        val all = dao.pricesFor(id, now.minusYears(200))
        assertEquals(DAYS, all.size)
        assertTrue(all.all { BigDecimal(2).compareTo(it.price) == 0 })
    }

    @Test fun sellUnknownAsset() {
        assertEquals(WriteResult.Rejected(Reason.UNKNOWN_ASSET), trade(TradeSide.SELL, 1, symbol = "ASELS"))
        assertTrue(repo.assets().isEmpty())
    }

    @Test fun badInputRejected() {
        assertEquals(WriteResult.Rejected(Reason.BAD_INPUT), trade(TradeSide.BUY, 0))
    }

    @Test fun agentWebPriceBrake() {
        trade(TradeSide.BUY, 1)
        val id = repo.assets().single().id
        repo.recordPrice(id, BigDecimal(100), "TRY", "yahoo", PriceOrigin.FEED, now.minusHours(1))
        assertEquals(WriteResult.Rejected(Reason.PRICE_JUMP), repo.recordPrice(id, BigDecimal(125), "TRY", "agent", PriceOrigin.AGENT_WEB, now))
        assertTrue(repo.recordPrice(id, BigDecimal(115), "TRY", "agent", PriceOrigin.AGENT_WEB, now) is WriteResult.Ok)
        assertTrue(repo.recordPrice(id, BigDecimal(150), "TRY", "yahoo", PriceOrigin.FEED, now.plusMinutes(1)) is WriteResult.Ok)
    }

    @Test fun depositRenewRollsPrincipal() {
        val r = repo.addDeposit("Ziraat", BigDecimal(66000), BigDecimal(42), today, today.plusDays(32), true) as WriteResult.Ok
        val before = db.investDao().deposits().single()
        assertTrue(repo.closeDeposit(r.id, today.plusDays(64), BigDecimal(40)) is WriteResult.Ok)
        val after = db.investDao().deposits().single()
        assertEquals(0, InvestMath.depositMaturity(before).compareTo(after.principal))
        assertEquals(before.end, after.start)
        assertEquals(0, BigDecimal(40).compareTo(after.annualRate))
    }

    @Test fun depositCloseArchives() {
        val r = repo.addDeposit("Ziraat", BigDecimal(1000), BigDecimal(40), today, today.plusDays(30), true) as WriteResult.Ok
        repo.closeDeposit(r.id, null, null)
        assertTrue(repo.view(today, now).classes.isEmpty())
        assertEquals(WriteResult.Rejected(Reason.BAD_INPUT), repo.addDeposit("X", BigDecimal(1), BigDecimal(1), today, today, true))
    }

    @Test fun compactKeepsLastOfDay() {
        trade(TradeSide.BUY, 1)
        val id = repo.assets().single().id
        val dao = db.investDao()
        val old = now.minusDays(400)
        val recent = now.minusDays(1)
        for (h in 0..2) {
            dao.insertPrice(PriceRow(assetId = id, at = old.plusHours(h.toLong()), price = BigDecimal(h + 1), currency = "TRY", source = "yahoo", origin = PriceOrigin.FEED))
            dao.insertPrice(PriceRow(assetId = id, at = recent.plusHours(h.toLong()), price = BigDecimal(h + 1), currency = "TRY", source = "yahoo", origin = PriceOrigin.FEED))
        }
        repo.compactPrices(now)
        val all = dao.pricesFor(id, now.minusYears(5))
        assertEquals(1, all.count { it.at.toLocalDate() == old.toLocalDate() })
        assertEquals(0, BigDecimal(3).compareTo(all.first { it.at.toLocalDate() == old.toLocalDate() }.price))
        assertEquals(3, all.count { it.at.toLocalDate() == recent.toLocalDate() })
    }

    @Test fun hiddenNoteGoneTodayBackTomorrow() {
        val id = repo.addNote("ALL", "not", now)
        repo.hideNote(id, today)
        assertTrue(repo.view(today, now).notes.isEmpty())
        assertEquals(listOf<Long>(id), repo.view(today.plusDays(1), now).notes.map(NoteRow::id))
    }

    private companion object {
        /** More old days than SQLite allows variables in one statement (32766). */
        const val DAYS = 33_000
    }
}
