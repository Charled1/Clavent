package dev.clavent.budget

import java.time.YearMonth

/** G: a record repeated every month on [day] (1..31; a shorter month uses its last day). [lastPosted] is the last month added. */
data class Recurring(
    val id: Long = 0,
    val category: String,
    val kind: Kind,
    val amount: Long,
    val note: String,
    val day: Int,
    val start: YearMonth,
    val end: YearMonth? = null,
    val active: Boolean = true,
    val lastPosted: YearMonth? = null,
)

/** G: category limits and recurring records, by category name like the month view. Only the Room store has them. */
interface BudgetRules {
    /** Category name → monthly limit. */
    fun limits(): Map<String, Long>

    /** Sets (or with null removes) a category's monthly limit; false when no such category exists. */
    fun setLimit(
        category: String,
        amount: Long?,
    ): Boolean

    fun recurring(): List<Recurring>

    /** Inserts ([Recurring.id] 0) or replaces a recurring record; returns its id. A new category name is created. */
    fun saveRecurring(r: Recurring): Long

    fun removeRecurring(id: Long): Boolean

    /** Adds [entries] for recurring record [id] and marks it posted through [through], in one transaction. */
    fun postRecurring(
        id: Long,
        entries: List<Entry>,
        through: YearMonth,
    )
}
