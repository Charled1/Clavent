package dev.clavent.budget.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** User 2026-12-06: a swipe in Kayıtlar never deletes on its own; a dialog asks first. The agent's delete is unchanged. */
class RecordDeleteConfirmSourceTest {
    private val records = File("src/main/java/dev/clavent/budget/ui/MovesTab.kt").readText()

    @Test
    fun `the swipe only opens the dialog`() {
        val swipe = records.substringAfter("private fun SwipeRecord(").substringBefore("SwipeToDismissBox(\n")
        val change = swipe.substringAfter("confirmValueChange = {").substringBefore("},")
        assertFalse(change, change.contains("onDelete("))
        assertTrue(change, change.contains("asking = true"))
        assertTrue(records.contains("AlertDialog("))
        assertTrue(records.contains("R.string.budget_delete_confirm_title"))
    }

    @Test
    fun `dialog texts exist in both languages`() {
        for (dir in listOf("values", "values-tr")) {
            val s = File("src/main/res/$dir/strings_budget.xml").readText()
            assertTrue(dir, s.contains("name=\"budget_delete_confirm_title\""))
            assertTrue(dir, File("src/main/res/$dir/strings_moves.xml").readText().contains("name=\"move_delete\""))
        }
    }
}
