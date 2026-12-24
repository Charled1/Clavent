package dev.clavent.budget.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** G fixes: one add button with a menu, one date control per tab, plan and investments editable on screen. */
class BudgetFixesSourceTest {
    private fun src(name: String) = File("src/main/java/dev/clavent/budget/ui/$name").readText()

    @Test
    fun `one add button opens a menu of manual, receipt and voice`() {
        // Bütçe 2 (user pick 2026-11-29): the three ways in moved from the button menu to the quick entry bar.
        val s = src("BudgetScreen.kt") + src("QuickEntry.kt")
        assertFalse(s.contains("SmallFloatingActionButton"))
        for (k in listOf("budget_add_manual", "budget_capture_receipt", "budget_capture_voice")) assertTrue(k, s.contains("R.string.$k"))
    }

    @Test
    fun `the records look back at any month while the pay cycle stays on now`() {
        val s = src("BudgetScreen.kt")
        assertTrue(s.contains("onMonth = { movesText = it.toString() }"))
        assertTrue(s.contains("app.money.book.view(today)"))
    }

    @Test
    fun `the investments tab can add an asset`() {
        // Spec 2026-12-06: the monthly plan page is gone (PoolViewsSourceTest); the agent keeps the fixed costs.
        // 2.0 Para: the add button sits in the overview header, the trade sheet stays in the tab wrapper.
        val invest = src("InvestTab.kt") + src("InvestOverview.kt")
        assertTrue(invest.contains("R.string.invest_add_asset"))
        assertTrue(invest.contains("TradeSheet("))
    }

    @Test
    fun `category names on screen go through the display translation`() {
        for (f in listOf("MovesTab.kt", "EntrySheet.kt")) assertTrue(f, src(f).contains("categoryLabel("))
    }
}
