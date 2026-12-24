package dev.clavent.budget

import dev.clavent.assistant.SuggestionRules

/**
 * G: category limits warn once at 80% and once at 100% per month, whichever way the record came in. Sent marks are
 * `YYYY-MM|folded category|threshold`; marks from other months are dropped, so a new month starts clean.
 */
object LimitAlerts {
    val THRESHOLDS = listOf(80, 100)

    data class Alert(val category: String, val threshold: Int, val spent: Long, val limit: Long)

    data class Result(val alerts: List<Alert>, val sent: Set<String>)

    /** The highest threshold [spent] reached that is not in [sent]; null when nothing new is due. */
    fun due(
        spent: Long,
        limit: Long,
        sent: Set<Int>,
    ): Int? {
        if (limit <= 0) return null
        val reached = THRESHOLDS.filter { spent * 100 >= limit * it }.maxOrNull() ?: return null
        return reached.takeIf { it !in sent }
    }

    /** What a category spent this month: every record in it except income. */
    fun spent(
        m: Month,
        category: String,
    ): Long {
        val key = SuggestionRules.fold(category.trim())
        return m.entries.filter { (it.kind == Kind.VARIABLE || it.kind == Kind.FIXED) && SuggestionRules.fold(it.category.trim()) == key }.sumOf { it.amount }
    }

    /** Quick limit choices from the last three months' records: their monthly average and 90% of it. */
    fun suggestions(
        past: List<Entry>,
        category: String,
    ): List<Long> {
        val key = SuggestionRules.fold(category.trim())
        val avg = past.filter { (it.kind == Kind.VARIABLE || it.kind == Kind.FIXED) && SuggestionRules.fold(it.category.trim()) == key }.sumOf { it.amount } / 3
        if (avg <= 0) return emptyList()
        return listOf(avg, Math.round(avg * 0.9)).distinct()
    }

    /** New alerts for [m] and the marks to keep (this month's, including every threshold at or below a new alert). */
    fun check(
        m: Month,
        limits: Map<String, Long>,
        sent: Set<String>,
    ): Result {
        val prefix = "${m.ym}|"
        val kept = sent.filter { it.startsWith(prefix) }.toMutableSet()
        val alerts = mutableListOf<Alert>()
        for ((category, limit) in limits) {
            val key = SuggestionRules.fold(category.trim())
            val done = kept.mapNotNull { mark -> mark.removePrefix(prefix).takeIf { it.startsWith("$key|") }?.substringAfterLast('|')?.toIntOrNull() }
            val spent = spent(m, category)
            val t = due(spent, limit, done.toSet()) ?: continue
            alerts += Alert(category, t, spent, limit)
            THRESHOLDS.filter { it <= t }.forEach { kept += "$prefix$key|$it" }
        }
        return Result(alerts, kept)
    }
}
