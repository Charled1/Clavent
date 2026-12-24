package dev.clavent.invest

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDateTime

/** The two daily note times (spec: 10:00 and 20:00, fixed). A slot is the hour it starts, e.g. "2026-11-26T10". */
object InvestSlots {
    private val HOURS = setOf(10, 20)

    fun slot(now: LocalDateTime): String? = if (now.hour in HOURS) "${now.toLocalDate()}T${now.hour}" else null
}

/**
 * Runs at most once per slot: asks the agent to look up today's missing prices on the web (fallback), evaluates the
 * rules, and when any fires writes one short note (the model's text, or the rules' fixed texts when the engine is
 * unavailable) to the Investments tab and as a notification. No rule, no notification.
 *
 * The prompt carries only the app's own numbers and rule texts; prices the agent finds come back through
 * `portfolio_record_price` (marked as from the web, 20% brake).
 */
class InvestNotes(
    private val repo: InvestRepo,
    private val alertsOn: () -> Boolean,
    private val ranAt: () -> String?,
    private val markRan: (String) -> Unit,
    private val write: suspend (String) -> String?,
    private val notify: (String) -> Unit,
    private val enqueueFallback: (List<String>) -> Unit,
    private val fixedText: (Rule) -> String,
) {
    suspend fun tick(now: LocalDateTime) {
        val slot = InvestSlots.slot(now) ?: return
        if (!alertsOn() || ranAt() == slot) return
        val today = now.toLocalDate()
        val view = repo.view(today, now)
        val assets = view.classes.flatMap { it.assets }.filter { it.deposit == null }
        val missing = assets.filter { it.lastPrice?.at?.toLocalDate() != today }.map { it.asset.symbol }
        if (missing.isNotEmpty()) enqueueFallback(missing)
        val moves =
            assets.mapNotNull { a ->
                val rows = repo.history(a.asset.id, 3, now)
                val last = rows.lastOrNull()?.takeIf { it.at.toLocalDate() == today } ?: return@mapNotNull null
                val before = rows.lastOrNull { it.at.toLocalDate() < today } ?: return@mapNotNull null
                a.asset.id to (last.price.divide(before.price, MathContext.DECIMAL64).subtract(BigDecimal.ONE).toDouble() * 100)
            }.toMap()
        val rules = InvestRules.evaluate(view, moves, today)
        if (rules.isNotEmpty()) {
            val fixed = rules.map(fixedText)
            val prompt = PROMPT + fixed.joinToString("\n") { "- $it" }
            val text = runCatching { write(prompt) }.getOrNull()?.trim()?.ifEmpty { null } ?: fixed.joinToString("\n")
            repo.addNote(rules.singleOrNull()?.scope ?: "ALL", text, now)
            notify(text)
        }
        markRan(slot)
    }

    private companion object {
        const val PROMPT =
            "Aşağıdaki portföy uyarılarından kullanıcıya en fazla üç cümlelik, sakin ve yönlendirici bir Türkçe not yaz. " +
                "Yalnız verilen rakamları kullan, yeni rakam uydurma, al-sat emri verme; yalnız ne yapabileceğini öner.\n"
    }
}
