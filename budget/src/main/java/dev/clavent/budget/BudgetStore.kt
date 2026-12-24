package dev.clavent.budget

import java.io.File
import java.time.YearMonth

/**
 * The month view the budget tools work on. ADR-0018's Markdown note and ADR-0034's Room database are both stores behind
 * this interface, so tool schemas and policy routing do not change with the backend.
 */
interface BudgetStore {
    /** Where user-visible errors may point to; null for the Room database. */
    fun folder(): File?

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

private fun String.matchKey() = dev.clavent.assistant.SuggestionRules.fold(trim().replace(spaces, " "))

fun Entry.matchesRecord(other: Entry): Boolean =
    date == other.date && amount == other.amount && kind == other.kind &&
        category.matchKey() == other.category.matchKey() && note.matchKey() == other.note.matchKey() &&
        method.matchKey() == other.method.matchKey()

/** Approval covers only the copies already seen, never a concurrent insertion. */
fun BudgetStore.insertChecked(entry: Entry, approvedCount: Int = 0): Month =
    update(YearMonth.from(entry.date)) { month ->
        val matches = month.entries.count { it.matchesRecord(entry) }
        if (matches > approvedCount) throw DuplicateEntry(matches)
        month.copy(entries = month.entries + entry.copy(id = 0))
    }
