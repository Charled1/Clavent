package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class EntryDiffTest {
    private fun e(
        id: Long,
        amount: Long = 100,
    ) = Entry(LocalDate.of(2026, 11, 10), amount, Kind.VARIABLE, "Market", "", "", id = id)

    @Test fun newEntryWithoutIdIsInserted() {
        val r = EntryDiff.diff(emptyList(), listOf(e(0)))
        assertEquals(1, r.inserted.size)
        assertTrue(r.updated.isEmpty() && r.deletedIds.isEmpty())
    }

    @Test fun changedAmountIsUpdatedKeepingId() {
        val r = EntryDiff.diff(listOf(e(5, 100)), listOf(e(5, 120)))
        assertEquals(5L, r.updated.single().id)
        assertEquals(120L, r.updated.single().amount)
        assertTrue(r.inserted.isEmpty() && r.deletedIds.isEmpty())
    }

    @Test fun missingIdIsDeleted() {
        val r = EntryDiff.diff(listOf(e(5), e(6)), listOf(e(5)))
        assertEquals(listOf(6L), r.deletedIds)
    }

    @Test fun unchangedEntryProducesNothing() {
        val r = EntryDiff.diff(listOf(e(5)), listOf(e(5)))
        assertTrue(r.inserted.isEmpty() && r.updated.isEmpty() && r.deletedIds.isEmpty())
    }
}
