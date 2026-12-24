package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BudgetWidgetTextTest {
    @Test fun widget_suffix_formats_and_negative() {
        assertEquals("733,50", budgetWidgetSuffix(testPool(limit = 111_300, todayLeft = 73_350)))
        assertEquals("1.250", budgetWidgetSuffix(testPool(limit = 200_000, todayLeft = 125_000)))
        assertEquals("−120", budgetWidgetSuffix(testPool(limit = 30_000, todayLeft = -12_000)))
        assertNull(budgetWidgetSuffix(testPool(known = false)))
        assertNull(budgetWidgetSuffix(null))
    }

    @Test fun past_month_has_no_today_number() {
        assertNull(budgetWidgetSuffix(testPool(limit = 100, daysLeft = 0)))
    }
}
