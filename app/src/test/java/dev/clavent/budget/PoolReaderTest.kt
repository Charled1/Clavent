package dev.clavent.budget

import dev.clavent.budget.Money.lira
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class PoolReaderTest {
    private val dec = YearMonth.of(2026, 12)
    private val today = LocalDate.of(2026, 12, 6)
    private val entries =
        listOf(
            Entry(dec.atDay(1), lira(80_000), Kind.INCOME, "Gelir", "", ""),
            Entry(dec.atDay(2), lira(41_053), Kind.VARIABLE, "Market", "", ""),
        )
    private val rent = Recurring(category = "Konut", kind = Kind.FIXED, amount = lira(12_000), note = "", day = 10, start = YearMonth.of(2026, 1))
    private val share = InMemorySavingShare()
    private var asked: LocalDate? = null
    private val reader =
        PoolReader(
            carried = { day ->
                asked = day
                listOf(MainMoney.Total(Kind.INCOME, lira(10_000)))
            },
            month = { ym -> Month(ym, emptyList(), entries) },
            recurring = { listOf(rent) },
            share = share,
        )

    @Test fun `reads the december example from the stores`() {
        val p = reader.read(dec, today)
        assertEquals(dec.atDay(1), asked)
        assertEquals(lira(48_947), p.balance)
        assertEquals(lira(12_000), p.fixedLeft)
        assertEquals(0L, p.reserved)
    }

    @Test fun `the saving share comes from its store and can be cleared`() {
        share.setSavingShare(lira(5_000))
        assertEquals(lira(5_000), reader.read(dec, today).reserved)
        share.setSavingShare(null)
        assertNull(share.savingShare())
        assertEquals(0L, reader.read(dec, today).reserved)
    }

    @Test fun `a store without recurring records leaves nothing fixed`() {
        val md = PoolReader({ emptyList() }, { ym -> Month(ym, emptyList(), entries) }, { emptyList() }, share)
        assertEquals(0L, md.read(dec, today).fixedLeft)
    }
}
