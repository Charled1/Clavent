package dev.clavent.budget.ui

import dev.clavent.budget.BudgetPool
import dev.clavent.budget.BudgetStore
import dev.clavent.budget.DuplicateEntry
import dev.clavent.budget.Entry
import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import dev.clavent.budget.Month
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class BudgetEditsTest {
    /** Keeps each month apart; a row's month is the month it was written to (like the plan-level store contract). */
    private class MemoryStore : BudgetStore {
        val months = mutableMapOf<YearMonth, Month>()
        var nextId = 1L

        override fun exists(ym: YearMonth) = ym in months

        override fun read(ym: YearMonth) = months[ym] ?: Month(ym, emptyList(), emptyList())

        override fun update(
            ym: YearMonth,
            change: (Month) -> Month,
        ): Month {
            val next = change(read(ym))
            val withIds = next.copy(entries = next.entries.map { if (it.id == 0L) it.copy(id = nextId++) else it })
            months[ym] = withIds
            return withIds
        }
    }

    private val day = LocalDate.of(2026, 11, 20)

    private fun e(
        amount: Long,
        date: LocalDate = day,
        id: Long = 0,
    ) = Entry(date, amount, Kind.VARIABLE, "Market", "", "", id = id)

    @Test fun duplicateChecksIgnoreSourceAndRejectStaleApproval() {
        val store = MemoryStore()
        val entry = e(45000).copy(note = "Günlük alışveriş")
        BudgetEdits.save(store, null, entry)
        val retry = entry.copy(category = " MARKET ", note = "günlük   alışveriş", source = EntrySource.RECEIPT)
        org.junit.Assert.assertThrows(DuplicateEntry::class.java) { BudgetEdits.save(store, null, retry) }
        BudgetEdits.save(store, null, retry, approvedCount = 1)
        org.junit.Assert.assertThrows(DuplicateEntry::class.java) { BudgetEdits.save(store, null, retry, 1) }
        BudgetEdits.save(store, null, retry.copy(note = "Başka"))
        assertEquals(3, store.read(YearMonth.from(day)).entries.size)
    }

    @Test fun undoAfterAddingTakesBackTheNewestSameRecord() {
        val store = MemoryStore()
        BudgetEdits.save(store, null, e(500))
        BudgetEdits.save(store, null, e(700))
        BudgetEdits.takeBack(store, e(500))
        assertEquals(listOf(700L), store.read(YearMonth.from(day)).entries.map { it.amount })
    }

    @Test fun transfersAndSavingsDoNotReduceTheBalanceTwice() {
        val rows =
            listOf(
                e(5000).copy(kind = Kind.INCOME),
                e(3000).copy(kind = Kind.TRANSFER),
                e(1000).copy(kind = Kind.SAVING),
                e(400).copy(kind = Kind.INVEST),
                e(100),
            )
        val month = Month(YearMonth.from(day), emptyList(), rows)
        assertEquals(4500L, BudgetPool.compute(month.ym, emptyList(), rows, emptyList(), 0, day).balance)
    }

    @Test fun editReplacesTheRecordInsteadOfAddingACopy() {
        val store = MemoryStore()
        BudgetEdits.save(store, null, e(270))
        val saved = store.read(YearMonth.from(day)).entries.single()

        BudgetEdits.save(store, saved, saved.copy(amount = 300))

        val entries = store.read(YearMonth.from(day)).entries
        assertEquals(1, entries.size)
        assertEquals(300L, entries.single().amount)
        assertEquals(saved.id, entries.single().id)
    }

    @Test fun newRecordIsAppendedToItsOwnMonth() {
        val store = MemoryStore()
        BudgetEdits.save(store, null, e(100, LocalDate.of(2026, 10, 31)))
        assertEquals(1, store.read(YearMonth.of(2026, 10)).entries.size)
        assertEquals(0, store.read(YearMonth.of(2026, 11)).entries.size)
    }

    @Test fun deleteRemovesOnlyThatRecord() {
        val store = MemoryStore()
        BudgetEdits.save(store, null, e(1))
        BudgetEdits.save(store, null, e(2))
        val first = store.read(YearMonth.from(day)).entries.first()
        BudgetEdits.delete(store, first)
        assertEquals(listOf(2L), store.read(YearMonth.from(day)).entries.map { it.amount })
    }
}
