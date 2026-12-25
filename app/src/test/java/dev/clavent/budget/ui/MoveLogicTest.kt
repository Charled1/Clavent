package dev.clavent.budget.ui

import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class MoveLogicTest {
    private val month = YearMonth.of(2024, 2)

    private fun entry(
        day: Int,
        kind: Kind = Kind.VARIABLE,
        note: String = "Cafe",
    ) = Entry(month.atDay(day), 1200, kind, "Food", note, "", day.toLong())

    @Test fun leapMonthStartsOnThursdayAndBillsOnlyFrameTheDay() {
        val cells = moveCalendar(month, listOf(entry(1), entry(1, note = "Kredi kartı"), entry(2, Kind.FIXED), entry(3, Kind.INCOME)), setOf(month.atDay(29)))
        assertEquals(35, cells.size)
        assertEquals(3, cells.takeWhile { it == null }.size)
        assertEquals(1200L, cells[3]!!.spent)
        assertTrue(cells[3]!!.payment)
        assertTrue(cells[4]!!.payment)
        assertEquals(0L, cells[4]!!.spent)
        assertFalse(cells[5]!!.payment)
        assertTrue(cells[31]!!.payment)
        assertNull(cells.last())
    }

    @Test fun recentIsFourDaysAndSearchIncludesOlderRows() {
        val rows = listOf(entry(1), entry(6), entry(9), entry(10))

        fun shown(
            day: LocalDate? = null,
            search: String = "",
            category: String? = null,
        ) = visibleMoves(rows, month.atDay(9), day, false, search, category).map { it.date.dayOfMonth }
        assertEquals(listOf(9, 6), shown())
        assertEquals(listOf(1), shown(month.atDay(1)))
        assertEquals(listOf(10, 9, 6, 1), shown(search = "caf"))
        assertEquals(emptyList<Int>(), shown(category = "Rent"))
    }
}
