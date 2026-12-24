package dev.clavent.budget.ui

import dev.clavent.invest.AssetClass
import dev.clavent.invest.ClassView
import dev.clavent.invest.PortfolioView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/** 2.0 Para (Stitch 19): the pure helpers behind the invest chart. */
class ParaViewsTest {
    @Test
    fun `portfolio points forward-fill prices, convert USD and add the constant`() {
        val d1 = LocalDate.of(2026, 12, 1).atStartOfDay()
        val d2 = d1.plusDays(1)
        val d3 = d2.plusDays(1)
        val inputs =
            listOf(
                SeriesInput(BigDecimal(10), "TRY", listOf(d1 to BigDecimal(100), d3 to BigDecimal(120))),
                SeriesInput(BigDecimal(2), "USD", listOf(d2 to BigDecimal(50))),
            )
        val points = portfolioPoints(inputs, BigDecimal(1_000), BigDecimal(40))
        // d1 lacks the USD position. Compare only complete baskets from d2 onwards.
        assertEquals(listOf("6000", "6200"), points.map { it.toPlainString() })
    }

    @Test
    fun `portfolio points skip USD without a rate and stay empty without prices`() {
        val d1 = LocalDate.of(2026, 12, 1).atStartOfDay()
        val usd = SeriesInput(BigDecimal.ONE, "USD", listOf(d1 to BigDecimal.TEN))
        assertTrue(portfolioPoints(listOf(usd), BigDecimal.ZERO, null).isEmpty())
        assertTrue(portfolioPoints(emptyList(), BigDecimal.TEN, null).isEmpty())
        val zeroQty = SeriesInput(BigDecimal.ZERO, "TRY", listOf(d1 to BigDecimal.TEN))
        assertTrue(portfolioPoints(listOf(zeroQty), BigDecimal.ZERO, null).isEmpty())
    }

    @Test
    fun `asset initials take two letters`() {
        assertEquals("TH", assetInitials("THYAO"))
        assertEquals("AU", assetInitials("au"))
        assertEquals("?", assetInitials("  "))
    }

    @Test
    fun `the deviation suggestion needs a target beyond the flag`() {
        fun cls(
            assetClass: AssetClass,
            share: Double,
            target: Int?,
        ) = ClassView(
            assetClass,
            BigDecimal.ZERO,
            BigDecimal.ZERO,
            share,
            target,
            target?.let { share - it },
            emptyList(),
            false,
        )
        val view =
            PortfolioView(
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                listOf(cls(AssetClass.BIST, 95.0, null), cls(AssetClass.GOLD, 90.0, 35)),
                emptyList(),
                emptyList(),
            )
        assertEquals(AssetClass.GOLD, deviationClass(view)?.cls)
    }

    @Test
    fun `invest v2 strings match in both languages`() {
        fun keys(dir: String) =
            Regex("""name="(invest_(?:v2|period|chart)[a-z_0-9]*)"""")
                .findAll(File("src/main/res/$dir/strings.xml").readText())
                .map { it.groupValues[1] }
                .toSet()
        assertEquals(keys("values"), keys("values-tr"))
    }

    @Test
    fun sameDayQuotesRetainTimeOrder() {
        val first = LocalDate.of(2026, 12, 1).atTime(10, 0)
        val asset = SeriesInput(BigDecimal.ONE, "TRY", listOf(first.plusHours(1) to BigDecimal.TEN, first to BigDecimal.ONE))
        assertEquals(listOf(BigDecimal.ONE, BigDecimal.TEN), portfolioPoints(listOf(asset), BigDecimal.ZERO, null))
    }
}
