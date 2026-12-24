package dev.clavent.budget

object BudgetMath {
    /** Variable spending per category, largest first. */
    fun categories(m: Month): List<Pair<String, Long>> =
        m.entries.filter { it.kind == Kind.VARIABLE }.groupBy { it.category.ifBlank { "Diğer" } }
            .map { (c, l) -> c to l.sumOf { it.amount } }.sortedByDescending { it.second }
}
