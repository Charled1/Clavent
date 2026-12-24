package dev.clavent.budget.ui

import dev.clavent.budget.BudgetStore
import dev.clavent.budget.Entry
import dev.clavent.budget.insertChecked
import java.time.YearMonth

/**
 * The screen's writes, each one store update so a failure leaves the record as it was. An edit keeps the record's id;
 * when its date moves to another month the store places the row by its new date (ADR-0034).
 */
object BudgetEdits {
    fun save(
        store: BudgetStore,
        old: Entry?,
        new: Entry,
        approvedCount: Int = 0,
    ) {
        if (old != null && old.id != 0L) {
            store.update(YearMonth.from(old.date)) { m ->
                check(m.entries.any { it == old }) { "Record changed before edit" }
                m.copy(entries = m.entries.map { if (it.id == old.id) new.copy(id = old.id) else it })
            }
            return
        }
        store.insertChecked(new, approvedCount)
    }

    fun delete(
        store: BudgetStore,
        e: Entry,
    ) {
        store.update(YearMonth.from(e.date)) { m ->
            check(e.id != 0L && e in m.entries) { "Record changed before deletion" }
            m.copy(entries = m.entries.filter { it.id != e.id })
        }
    }

    /** Undo right after adding: the row got its id in the store, so the newest one that says the same goes. */
    fun takeBack(
        store: BudgetStore,
        e: Entry,
    ) {
        store.update(YearMonth.from(e.date)) { m ->
            val row = m.entries.filter { it.copy(id = 0) == e }.maxByOrNull { it.id }
            m.copy(entries = m.entries.filter { it !== row })
        }
    }

    /** Undo after delete: the record comes back with a new id and creation time, so it may move within its day. */
    fun restore(
        store: BudgetStore,
        e: Entry,
    ) {
        store.update(YearMonth.from(e.date)) { m -> m.copy(entries = m.entries + e.copy(id = 0)) }
    }
}
