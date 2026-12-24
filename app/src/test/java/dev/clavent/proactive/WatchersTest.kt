package dev.clavent.proactive

import dev.clavent.automation.AgentTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse

import org.junit.Assert.assertTrue
import org.junit.Test

class WatchersTest {
    @Test fun trends_is_a_daily_feed_task() {
        val t = Watchers.trends()
        assertEquals(Watchers.TRENDS_ID, t.id)
        assertEquals(AgentTask.DELIVER_FEED, t.deliver)
        assertEquals("daily", t.trigger.type)
        assertEquals("09:00", t.trigger.time)
    }

    @Test fun earnings_reads_the_portfolio_at_run_time_and_has_a_condition() {
        val t = Watchers.earnings()
        assertEquals(Watchers.EARNINGS_ID, t.id)
        // No typed list: the task asks the portfolio tool for the BIST holdings each day, so a new buy is followed.
        assertTrue(t.prompt.contains("portfolio_status"))
        assertTrue(t.prompt.contains("bist"))
        assertFalse(t.condition.isNullOrBlank())
        assertEquals(AgentTask.DELIVER_FEED, t.deliver)
        assertEquals("18:00", t.trigger.time)
    }

    @Test fun held_stocks_are_the_bist_assets_with_shares() {
        assertEquals(listOf("ASELS", "THYAO"), Watchers.heldStocks(listOf(
            Triple(dev.clavent.invest.AssetClass.BIST, "THYAO", java.math.BigDecimal("10")),
            Triple(dev.clavent.invest.AssetClass.BIST, "KCHOL", java.math.BigDecimal.ZERO),
            Triple(dev.clavent.invest.AssetClass.CRYPTO, "BTC", java.math.BigDecimal("1")),
            Triple(dev.clavent.invest.AssetClass.BIST, "ASELS", java.math.BigDecimal("3")),
        )))
    }

    @Test fun the_settings_page_has_no_typed_symbol_list() {
        val page = java.io.File("src/main/java/dev/clavent/ui/settings/ProactivePage.kt").readText()
        assertFalse(page.contains("R.string.proactive_symbols)"))
        assertTrue(page.contains("R.string.proactive_earnings_from_portfolio"))
        assertTrue(page.contains("R.string.proactive_earnings_other_hint"))
    }
}
