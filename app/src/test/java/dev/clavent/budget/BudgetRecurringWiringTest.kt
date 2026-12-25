package dev.clavent.budget

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** G: due recurring records wait on the screen for Add/Skip; the agent's post asks with strings.xml text; ↻ marks them. */
class BudgetRecurringWiringTest {
    private val main = "src/main/java/dev/clavent/"

    private fun src(f: String) = File(main + f).readText()

    @Test
    fun `the agent's approval card uses app strings`() {
        val s = src("keepalive/KeepAliveService.kt")
        assertTrue(s.contains("recurringApproval ="))
        assertTrue(s.contains("R.string.budget_recurring_approve_title"))
    }

    @Test
    fun `the screen shows pending records, the recurring list, the repeat switch and the recurring tag`() {
        assertTrue(src("budget/ui/BudgetScreen.kt").contains("PendingRecurringCard("))
        assertTrue(src("budget/ui/BudgetScreen.kt").contains("RecurringSheet("))
        assertTrue(src("budget/ui/MovesTab.kt").contains("EntrySource.RECURRING -> R.string.move_recurring"))
        assertTrue(src("budget/ui/EntrySheet.kt").contains("R.string.budget_repeat_monthly"))
    }

    @Test
    fun `a daily reminder tells about records waiting for approval`() {
        assertTrue(src("budget/BudgetNotifier.kt").contains("RecurringCatchUp.pending("))
    }

    @Test
    fun `recurring texts exist in both languages`() {
        val en = File("src/main/res/values/strings_budget.xml").readText()
        val tr = File("src/main/res/values-tr/strings_budget.xml").readText()
        for (k in listOf(
            "budget_recurring_title",
            "budget_recurring_add",
            "budget_recurring_skip",
            "budget_recurring_approve_title",
            "budget_recurring_approve_detail",
            "budget_source_recurring",
            "budget_repeat_monthly",
            "budget_recurring_notif",
        )) {
            assertTrue(k, en.contains("name=\"$k\"") && tr.contains("name=\"$k\""))
        }
    }
}
