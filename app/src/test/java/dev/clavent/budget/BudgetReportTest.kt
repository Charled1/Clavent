package dev.clavent.budget

import dev.clavent.budget.Money.lira
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth

/** Spec 2026-12-06 "PDF içeriği": the month's statement as lines; the PDF only draws them. */
class BudgetReportTest {
    private val dec = YearMonth.of(2026, 12)
    private val today = dec.atDay(6)
    private val labels =
        ReportLabels(
            title = "Bütçe dökümü · %1\$s",
            made = "Oluşturuldu: %1\$s",
            summary = "Özet",
            carried = "Devir (önceki aydan kalan)",
            income = "Gelirler",
            total = "Bu ay toplam",
            expense = "Giderler",
            moved = "Birikime taşınan",
            end = "Ana para · ay sonu",
            byCategory = "Giderler kategoriye göre",
            fixed = "Sabit ödemeler",
            paid = "✓ ödendi",
            waiting = "bekliyor",
            records = "Tüm kayıtlar",
            note = "Yatırım ve Vadeli bakiyeleri ana paraya dahil değildir.",
        )
    private val entries =
        listOf(
            Entry(dec.atDay(4), lira(380), Kind.VARIABLE, "Market", "Migros", ""),
            Entry(dec.atDay(1), lira(80_000), Kind.INCOME, "Maaş", "", ""),
            Entry(dec.atDay(2), lira(1_250), Kind.VARIABLE, "Ulaşım", "yakıt", ""),
        )
    private val rent = Recurring(category = "Konut", kind = Kind.FIXED, amount = lira(12_000), note = "Kira", day = 10, start = YearMonth.of(2026, 1))
    private val net = Recurring(category = "Fatura", kind = Kind.FIXED, amount = lira(500), note = "İnternet", day = 1, start = YearMonth.of(2026, 1), lastPosted = dec)

    private fun lines(
        list: List<Entry> = entries,
        carried: Long = lira(10_000),
    ): List<ReportLine> {
        val pool = BudgetPool.compute(dec, listOf(MainMoney.Total(Kind.INCOME, carried)), list, listOf(rent, net), 0, today)
        return BudgetReport.lines("Aralık 2026", pool, Month(dec, emptyList(), list, 0), listOf(rent, net), LocalDateTime.of(2026, 12, 6, 9, 30), labels)
    }

    private fun row(
        l: List<ReportLine>,
        left: String,
    ) = l.first { it.left == left }

    @Test fun `title and made time come first`() {
        val l = lines()
        assertEquals(ReportLine(ReportLine.Style.TITLE, "Bütçe dökümü · Aralık 2026"), l[0])
        assertEquals("Oluşturuldu: 06.12.2026 09:30", l[1].left)
    }

    @Test fun `this month total is the carry plus income`() {
        val l = lines()
        assertEquals("10.000", row(l, "Devir (önceki aydan kalan)").right)
        assertEquals("80.000", row(l, "Gelirler").right)
        assertEquals("90.000", row(l, "Bu ay toplam").right)
        assertEquals(ReportLine.Style.TOTAL, row(l, "Bu ay toplam").style)
        assertEquals("1.630", row(l, "Giderler").right)
        assertEquals("0", row(l, "Birikime taşınan").right)
        assertEquals("88.370", row(l, "Ana para · ay sonu").right)
    }

    @Test fun `a saving move is shown apart from spending`() {
        val l = lines(entries + Entry(dec.atDay(5), lira(5_000), Kind.INVEST, "Birikim", "Vadeli", ""))
        assertEquals("1.630", row(l, "Giderler").right)
        assertEquals("5.000", row(l, "Birikime taşınan").right)
        assertEquals("83.370", row(l, "Ana para · ay sonu").right)
    }

    @Test fun `fixed costs say paid or waiting`() {
        val l = lines()
        assertEquals("12.000 · bekliyor", row(l, "Kira").right)
        assertEquals("500 · ✓ ödendi", row(l, "İnternet").right)
    }

    @Test fun `records are in date order with their sign`() {
        val l = lines()
        val start = l.indexOfFirst { it.left == "Tüm kayıtlar" }
        val recs = l.drop(start + 1).filter { it.style == ReportLine.Style.ROW }
        assertEquals(listOf("01.12 Maaş", "02.12 Ulaşım · yakıt", "04.12 Market · Migros"), recs.map { it.left })
        assertEquals(listOf("+80.000", "−1.250", "−380"), recs.map { it.right })
    }

    @Test fun `categories largest first`() {
        val l = lines()
        val start = l.indexOfFirst { it.left == "Giderler kategoriye göre" }
        assertEquals(listOf("Ulaşım", "Market"), l.drop(start + 1).take(2).map { it.left })
    }

    @Test fun `kurus are shown`() {
        val l = lines(listOf(Entry(dec.atDay(1), 100_050, Kind.INCOME, "Maaş", "", "")), carried = 0)
        assertEquals("1.000,50", row(l, "Gelirler").right)
    }

    @Test fun `every record of a long month is listed and the note ends it`() {
        val many = (1..120).map { Entry(dec.atDay(1 + it % 28), lira(it.toLong()), Kind.VARIABLE, "Market", "", "") }
        val l = lines(many)
        val start = l.indexOfFirst { it.left == "Tüm kayıtlar" }
        assertEquals(120, l.drop(start + 1).count { it.style == ReportLine.Style.ROW })
        assertEquals(ReportLine(ReportLine.Style.NOTE, labels.note), l.last())
        assertTrue(l.size > 120)
    }
}
