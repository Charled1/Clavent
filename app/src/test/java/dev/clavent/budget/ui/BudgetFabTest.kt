package dev.clavent.budget.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B.9 (2026-11-25 phone run): the last records' amounts sat under the add button. The lists left room for the big
 * button only; the receipt and voice buttons above it came later. The room left must clear the whole stack.
 */
class BudgetFabTest {
    @Test
    fun `the lists leave room for the add button`() {
        val stack = 16.dp + 56.dp // margin, add (G: receipt and voice moved into its menu)
        assertTrue("${BudgetFab.CLEARANCE} < $stack", BudgetFab.CLEARANCE >= stack)
        assertTrue(BudgetFab.stackHeight() == stack)
        assertTrue(BudgetFab.CLEARANCE == BudgetFab.stackHeight() + BudgetFab.GAP)
    }
}
