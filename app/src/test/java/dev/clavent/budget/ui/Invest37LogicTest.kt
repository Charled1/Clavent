package dev.clavent.budget.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Stitch 37 ("Para hub + Yatırım girişi"): the pure pieces behind the 2.0 investment entry screen —
 * the portfolio card's period-change pill (first-to-last recorded chart points) and the manual trade
 * sheet's live total preview (Turkish decimal-comma amounts through the same parser the save path uses).
 */
class Invest37LogicTest {
    private val today: LocalDate = LocalDate.of(2026, 12, 13)

    @Test fun `period change is last against first chart point`() {
        val points = listOf("170000", "172000", "186420").map { BigDecimal(it) }
        assertEquals(9.659, periodChangePct(points)!!, 0.01)
    }

    @Test fun `period change is negative when the line falls`() {
        val points = listOf(BigDecimal(200), BigDecimal(190))
        assertEquals(-5.0, periodChangePct(points)!!, 0.001)
    }

    @Test fun `period change needs two points with a positive first`() {
        assertNull(periodChangePct(emptyList()))
        assertNull(periodChangePct(listOf(BigDecimal(100))))
        assertNull(periodChangePct(listOf(BigDecimal.ZERO, BigDecimal(100))))
        assertEquals(0.0, periodChangePct(listOf(BigDecimal(100), BigDecimal(100)))!!, 0.001)
    }

    @Test fun sellingDeductsFeesFromThePreview() {
        assertEquals(BigDecimal("197.50"), tradeTotal("2", "100", "2,50", true, today, sell = true))
    }

    @Test fun `trade total multiplies quantity by a Turkish-comma price and adds the fee`() {
        // 21,4 gr at 3.100,50 TL with a 10,50 fee.
        val total = tradeTotal("21,4", "3.100,50", "10,50", tryPriced = true, today)
        assertEquals(0, BigDecimal("66361.20").compareTo(total))
    }

    @Test fun `trade total treats a blank fee as zero and a plain dot price as decimals for crypto`() {
        val total = tradeTotal("0,0245", "3200.50", "", tryPriced = false, today)
        assertEquals(0, BigDecimal("78.41225").compareTo(total))
    }

    @Test fun `trade total is null while the form does not parse`() {
        assertNull(tradeTotal("", "100", "", tryPriced = true, today))
        assertNull(tradeTotal("2", "abc", "", tryPriced = true, today))
        assertNull(tradeTotal("-2", "100", "", tryPriced = true, today))
        assertNull(tradeTotal("2", "0", "", tryPriced = true, today))
        assertNull(tradeTotal("2", "100", "-1", tryPriced = true, today))
    }

    @Test fun `new Stitch 37 strings exist in English and Turkish`() {
        val en = File("src/main/res/values/strings.xml").readText()
        val tr = File("src/main/res/values-tr/strings.xml").readText()
        for (name in listOf("invest37_total_label", "invest37_period_chip", "invest_trade_title")) {
            assertTrue("en $name", en.contains("\"$name\""))
            assertTrue("tr $name", tr.contains("\"$name\""))
        }
    }
}
