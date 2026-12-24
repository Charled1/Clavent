package dev.clavent.budget.ui

import dev.clavent.budget.Kind
import dev.clavent.budget.db.BudgetDatabase
import dev.clavent.budget.db.CategoryRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** G: seeded category names are Turkish data; the screen shows them in the UI language, custom names as written. */
class CategoryNamesTest {
    private val seeded = BudgetDatabase.SEED.mapIndexed { i, c -> c.copy(id = i + 1L) }

    @Test
    fun `a seeded name still wearing its seed icon gets a display key`() {
        assertEquals("grocery", CategoryNames.seedKey("Market", seeded))
        assertEquals("home", CategoryNames.seedKey(" konut ", seeded))
    }

    @Test
    fun `a renamed seed category, a custom category and an unknown name keep their own text`() {
        val renamed = seeded.map { if (it.icon == "grocery") it.copy(name = "Süpermarket") else it }
        assertNull(CategoryNames.seedKey("Süpermarket", renamed))
        assertNull(CategoryNames.seedKey("Market", renamed))
        val custom = listOf(CategoryRow(id = 1, name = "Market", kind = Kind.VARIABLE, icon = "other", color = 0))
        assertNull(CategoryNames.seedKey("Market", custom))
        assertNull(CategoryNames.seedKey("Kahve", seeded))
    }

    @Test
    fun `every seed category has a display string in both languages`() {
        val en = File("src/main/res/values/strings_budget.xml").readText()
        val tr = File("src/main/res/values-tr/strings_budget.xml").readText()
        for (c in BudgetDatabase.SEED) {
            assertTrue(c.icon, en.contains("<string name=\"category_${c.icon}\">"))
            val name = c.name.replace("&", "&amp;")
            assertTrue(c.icon, tr.contains("<string name=\"category_${c.icon}\">$name</string>"))
            assertTrue(c.icon, CategoryNames.res(c.icon) != null)
        }
    }
}
