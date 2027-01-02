package dev.clavent.invest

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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

class InvestNotesTest {
    private val h = Holding(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO)
    private val thy = AssetRow(1, AssetClass.BIST, "THYAO", "THYAO", "TRY")

    private fun view(stale: Boolean) =
        PortfolioView(
            BigDecimal.ONE,
            BigDecimal.ONE,
            BigDecimal.ZERO,
            listOf(ClassView(AssetClass.BIST, BigDecimal.ONE, BigDecimal.ONE, 100.0, null, null, listOf(AssetView(thy, h, null, BigDecimal.ONE, BigDecimal.ONE, stale, null)), stale)),
            emptyList(),
            emptyList(),
        )

    private class NotesRepo(
        var v: PortfolioView,
    ) : InvestRepo {
        val notes = mutableListOf<Pair<String, String>>()

        override fun view(
            today: LocalDate,
            now: LocalDateTime,
        ) = v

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
        ) = throw UnsupportedOperationException()

        override fun setTarget(
            cls: AssetClass,
            percent: Int?,
        ) = throw UnsupportedOperationException()

        override fun addDeposit(
            bank: String,
            principal: BigDecimal,
            annualRate: BigDecimal,
            start: LocalDate,
            end: LocalDate,
            net: Boolean,
        ) = throw UnsupportedOperationException()

        override fun closeDeposit(
            assetId: Long,
            renewedEnd: LocalDate?,
            renewedRate: BigDecimal?,
        ) = throw UnsupportedOperationException()

        override fun recordPrice(
            assetId: Long,
            price: BigDecimal,
            currency: String,
            source: String,
            origin: PriceOrigin,
            at: LocalDateTime,
        ) = throw UnsupportedOperationException()

        override fun addNote(
            scope: String,
            text: String,
            at: LocalDateTime,
        ): Long {
            notes += scope to text
            return notes.size.toLong()
        }

        override fun hideNote(
            id: Long,
            today: LocalDate,
        ) = Unit

        override fun compactPrices(now: LocalDateTime) = Unit

        override fun assets() = emptyList<AssetRow>()

        override fun latest(assetId: Long): PriceRow? = null

        override fun history(
            assetId: Long,
            days: Int,
            now: LocalDateTime,
        ) = emptyList<PriceRow>()

        override fun trades(assetId: Long) = emptyList<TradeRow>()

        override fun ensureAsset(
            cls: AssetClass,
            symbol: String,
            currency: String,
            archived: Boolean,
        ) = throw UnsupportedOperationException()
    }

    private class Rig(
        stale: Boolean,
        var alerts: Boolean = true,
        val written: String? = "Model notu",
    ) {
        var ran: String? = null
        var told = emptyMap<String, LocalDate>()
        val notified = mutableListOf<String>()
        val fallback = mutableListOf<List<String>>()
        val prompts = mutableListOf<String>()
        val repo = NotesRepo(InvestNotesTest().view(stale))
        val notes =
            InvestNotes(
                repo = repo,
                alertsOn = { alerts },
                ranAt = { ran },
                markRan = { ran = it },
                write = { p ->
                    prompts += p
                    written
                },
                notify = { notified += it },
                enqueueFallback = { fallback += it },
                fixedText = { r -> "sabit:${r::class.simpleName}" },
                told = { told },
                markTold = { told = it },
            )
    }

    private fun at(s: String) = LocalDateTime.parse(s)

    @Test fun slots() {
        assertNull(InvestSlots.slot(at("2026-11-26T09:30")))
        assertEquals("2026-11-26T10", InvestSlots.slot(at("2026-11-26T10:05")))
        assertEquals("2026-11-26T20", InvestSlots.slot(at("2026-11-26T20:59")))
        assertNull(InvestSlots.slot(at("2026-11-26T21:00")))
    }

    @Test fun runsOncePerSlot() =
        runBlocking {
            val r = Rig(stale = true)
            r.notes.tick(at("2026-11-26T09:30"))
            assertTrue(r.notified.isEmpty())
            r.notes.tick(at("2026-11-26T10:05"))
            r.notes.tick(at("2026-11-26T10:15"))
            assertEquals(listOf("Model notu"), r.notified)
            assertEquals(listOf("ALL" to "Model notu"), r.repo.notes)
            assertEquals(listOf(listOf("THYAO")), r.fallback)
        }

    @Test fun theSameThingIsNotToldTwiceADay() =
        runBlocking {
            val r = Rig(stale = true)
            for (t in listOf("2026-11-26T10:05", "2026-11-26T20:05", "2026-11-28T10:05")) r.notes.tick(at(t))
            assertEquals(1, r.notified.size)
            r.notes.tick(at("2026-11-29T10:05"))
            assertEquals(2, r.notified.size)
        }

    @Test fun aMorningWithoutTodaysFundPriceIsNotAGap() =
        runBlocking {
            val r = Rig(stale = false)
            val fund = AssetRow(2, AssetClass.FUND, "TTE", "TTE", "TRY")
            val priced = PriceRow(1, 2, at("2026-11-25T18:40"), BigDecimal.TEN, "TRY", "tefas", PriceOrigin.FEED)
            val held = AssetView(fund, h, priced, BigDecimal.TEN, BigDecimal.ONE, false, null)
            r.repo.v = r.repo.v.copy(classes = listOf(ClassView(AssetClass.FUND, BigDecimal.TEN, BigDecimal.ONE, 100.0, null, null, listOf(held), false)))
            r.notes.tick(at("2026-11-26T10:05"))
            assertTrue(r.fallback.isEmpty())
            r.notes.tick(at("2026-11-26T20:05"))
            assertEquals(listOf(listOf("TTE")), r.fallback)
        }

    @Test fun noRulesNoNotificationButSlotMarked() =
        runBlocking {
            val r = Rig(stale = false)
            r.notes.tick(at("2026-11-26T20:01"))
            assertTrue(r.notified.isEmpty())
            assertEquals("2026-11-26T20", r.ran)
        }

    @Test fun modelFailsFixedText() =
        runBlocking {
            val r = Rig(stale = true, written = null)
            r.notes.tick(at("2026-11-26T10:05"))
            assertEquals(listOf("sabit:Stale"), r.notified)
            assertTrue(r.prompts.single().contains("sabit:Stale"))
        }

    @Test fun alertsOffNothing() =
        runBlocking {
            val r = Rig(stale = true, alerts = false)
            r.notes.tick(at("2026-11-26T10:05"))
            assertTrue(r.notified.isEmpty() && r.fallback.isEmpty())
            assertNull(r.ran)
        }
}
