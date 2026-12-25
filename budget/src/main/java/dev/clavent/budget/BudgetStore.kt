package dev.clavent.budget

import dev.clavent.assistant.SuggestionRules
import java.time.YearMonth

/** The month view the budget tools work on; the app's store is the Room database (ADR-0034). */
interface BudgetStore {
    fun exists(ym: YearMonth): Boolean

    fun read(ym: YearMonth): Month

    /** Re-reads the current month, applies [change] and persists it atomically. */
    fun update(
        ym: YearMonth,
        change: (Month) -> Month,
    ): Month
}

/** Abort inside the store transaction, before a write or a concurrent second insert. */
class DuplicateEntry(val count: Int) : RuntimeException()

private val spaces = Regex("""\s+""")

private fun String.matchKey() = SuggestionRules.fold(trim().replace(spaces, " "))

fun Entry.matchesRecord(other: Entry): Boolean =
    date == other.date && amount == other.amount && kind == other.kind &&
        category.matchKey() == other.category.matchKey() && note.matchKey() == other.note.matchKey() &&
        method.matchKey() == other.method.matchKey()

/** Approval covers only the copies already seen, never a concurrent insertion. */
fun BudgetStore.insertChecked(
    entry: Entry,
    approvedCount: Int = 0,
): Month =
    update(YearMonth.from(entry.date)) { month ->
        val matches = month.entries.count { it.matchesRecord(entry) }
        if (matches > approvedCount) throw DuplicateEntry(matches)
        month.copy(entries = month.entries + entry.copy(id = 0))
    }
