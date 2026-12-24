package dev.clavent.budget

import dev.clavent.budget.db.CategoryRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CategoryMatchTest {
    private fun c(
        id: Long,
        name: String,
        archived: Boolean = false,
    ) = CategoryRow(id = id, name = name, kind = Kind.VARIABLE, icon = "other", color = 0, archived = archived)

    @Test fun categoryMatchIsCaseAndSpaceInsensitive() {
        val all = listOf(c(1, "Ulaşım"), c(2, "Market"))
        listOf("market", "MARKET ", " Market").forEach { assertEquals(2L, CategoryMatch.find(it, all)?.id) }
        assertEquals(1L, CategoryMatch.find("ULAŞIM", all)?.id)
    }

    @Test fun archivedCategoryLosesToActiveOne() {
        val all = listOf(c(1, "Market", archived = true), c(2, "market"))
        assertEquals(2L, CategoryMatch.find("Market", all)?.id)
    }

    @Test fun turkishCaseSuffixMatchesTheCategory() {
        val all = listOf(c(1, "Ulaşım"), c(2, "Market"))
        listOf("Markete", "Markette", "Marketten").forEach { assertEquals(it, 2L, CategoryMatch.find(it, all)?.id) }
    }

    @Test fun prefixOfACategoryOrLongTailIsNoMatch() {
        val all = listOf(c(1, "Market"))
        assertNull(CategoryMatch.find("Mark", all))
        assertNull(CategoryMatch.find("Marketplace", all))
    }

    @Test fun longestCategoryWinsASuffixMatch() {
        val all = listOf(c(1, "Kira"), c(2, "Kiraz"))
        assertEquals(2L, CategoryMatch.find("Kirazı", all)?.id)
        assertEquals(1L, CategoryMatch.find("Kiraya", all)?.id)
    }

    @Test fun unknownNameReturnsNull() {
        assertNull(CategoryMatch.find("Kırtasiye", listOf(c(1, "Market"))))
    }
}
