package dev.clavent.money

import dev.clavent.budget.Cycle
import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class CategoryStoryTest {
    private val today = LocalDate.of(2026, 12, 18)
    private val cycle = Cycle(LocalDate.of(2026, 12, 15), LocalDate.of(2027, 1, 15), 15)

    private fun food(
        day: LocalDate,
        lira: Long,
        note: String = "Öğle",
    ) = Entry(day, lira * 100, Kind.VARIABLE, "Yemek", note, "")

    private fun days(from: String) = generateSequence(LocalDate.parse(from)) { it.plusDays(1) }.takeWhile { it <= today }.toList()

    @Test fun `runs beside the earlier stretches and names the dear weekday`() {
        val entries = days("2026-10-10").map { food(it, if (it.dayOfWeek == DayOfWeek.FRIDAY) 500 else 100) }
        val s = CategoryStory.of(entries, "yemek", cycle, today)
        assertEquals(listOf(100_00L, 200_00L, 300_00L, 800_00L), s.running)
        assertEquals(800_00L, s.spent)
        assertEquals(31, s.band.size)
        assertEquals(DayOfWeek.FRIDAY, s.peak)
        assertEquals(500_00L, s.weekdays[4])
        assertEquals("Öğle", s.top.single().name)
        assertEquals(4, s.top.single().times)
    }

    @Test fun `without an earlier stretch nothing is called usual`() {
        val s = CategoryStory.of(days("2026-12-14").map { food(it, 100) }, "Yemek", cycle, today)
        assertNull(s.usual)
        assertNull(s.peak)
        assertTrue(s.band.isEmpty())
    }

    @Test fun `a limit says what a day may cost and what it keeps`() {
        val s = CategoryStory(3_000_00, null, emptyList(), emptyList(), emptyList(), null, emptyList(), 150_00)
        assertEquals(100_00L to 500_00L, s.limited(4_000_00, 10))
        assertEquals(0L to 1_500_00L, s.limited(3_000_00, 10))
    }

    @Test fun `a hurried line gives a note and an amount`() {
        assertEquals(QuickWords("Öğle yemeği", 280_00), QuickWords.read("Öğle yemeği 280"))
        assertEquals(QuickWords("2 kahve", 145_50), QuickWords.read("2 kahve 145,50 tl"))
        assertEquals(QuickWords("kira", 11_000_00), QuickWords.read("11.000 kira"))
        assertEquals(QuickWords("", 90_00), QuickWords.read("90"))
        assertNull(QuickWords.read("kahve"))
        assertNull(QuickWords.read("a101"))
    }

    @Test fun `the category comes from the user's own records first`() {
        val past = listOf(food(today, 100, "Kahve"), Entry(today, 100, Kind.VARIABLE, "Ulaşım", "Shell benzin", ""))
        val names = listOf("Market", "Yemek", "Ulaşım")
        assertEquals("Yemek", QuickWords.category("kahve", past, names))
        assertEquals("Ulaşım", QuickWords.category("benzin", past, names))
        assertEquals("Market", QuickWords.category("market alışverişi", past, names))
        assertNull(QuickWords.category("mont", past, names))
        assertNull(QuickWords.category("", past, names))
    }
}
