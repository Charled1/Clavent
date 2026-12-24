package dev.clavent.budget

import java.time.YearMonth

/** Test double for [BudgetRules]: categories are the names given; posted entries land in [store]. */
class MemoryRules(
    private val store: BudgetStore,
    private val categories: Set<String> = setOf("Market", "Konut", "Ulaşım", "Gelir"),
) : BudgetRules {
    val limitMap = linkedMapOf<String, Long>()
    val items = linkedMapOf<Long, Recurring>()
    private var next = 1L

    private fun find(name: String) = categories.firstOrNull { it.equals(name.trim(), ignoreCase = true) }

    override fun limits(): Map<String, Long> = limitMap.toMap()

    override fun setLimit(
        category: String,
        amount: Long?,
    ): Boolean {
        val c = find(category) ?: return false
        if (amount == null) limitMap.remove(c) else limitMap[c] = amount
        return true
    }

    override fun recurring(): List<Recurring> = items.values.toList()

    override fun saveRecurring(r: Recurring): Long {
        val id = if (r.id == 0L) next++ else r.id
        items[id] = r.copy(id = id, category = find(r.category) ?: r.category.trim())
        return id
    }

    override fun removeRecurring(id: Long): Boolean = items.remove(id) != null

    override fun postRecurring(
        id: Long,
        entries: List<Entry>,
        through: YearMonth,
    ) {
        val r = items[id] ?: return
        if (r.lastPosted != null && !through.isAfter(r.lastPosted)) return
        entries.groupBy { YearMonth.from(it.date) }.forEach { (ym, list) -> store.update(ym) { m -> m.copy(entries = m.entries + list) } }
        items[id] = r.copy(lastPosted = through)
    }
}
