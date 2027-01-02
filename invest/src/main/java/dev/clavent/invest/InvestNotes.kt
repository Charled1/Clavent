package dev.clavent.invest

import dev.clavent.country.Home
import dev.clavent.invest.price.PriceSchedule
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.LocalDateTime

/** The two daily note times (spec: 10:00 and 20:00, fixed). A slot is the hour it starts, e.g. "2026-11-26T10". */
object InvestSlots {
    private val HOURS = setOf(10, 20)

    fun slot(now: LocalDateTime): String? = if (now.hour in HOURS) "${now.toLocalDate()}T${now.hour}" else null
}

/**
 * Runs at most once per slot: asks the agent to look up today's missing prices on the web (fallback), evaluates the
 * rules, and when one has something new to say (the same thing is told again only after its [Rule.quietDays]) writes one short note (the model's text, or the rules' fixed texts when the engine is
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
    /** What was told and on which day, by [Rule.key]. */
    private val told: () -> Map<String, LocalDate>,
    private val markTold: (Map<String, LocalDate>) -> Unit,
) {
    suspend fun tick(now: LocalDateTime) {
        val slot = InvestSlots.slot(now) ?: return
        if (!alertsOn() || ranAt() == slot) return
        val today = now.toLocalDate()
        val view = repo.view(today, now)
        val assets = view.classes.flatMap { it.assets }.filter { it.deposit == null }
        val missing =
            assets.filter { a ->
                val at = a.lastPrice?.at
                // A fund's price comes in the evening: in the morning yesterday's is the newest there is, nothing to look for.
                if (a.asset.cls == AssetClass.FUND) PriceSchedule.stale(AssetClass.FUND, at, now) else at?.toLocalDate() != today
            }.map { it.asset.symbol }
        if (missing.isNotEmpty()) enqueueFallback(missing)
        val moves =
            assets.mapNotNull { a ->
                val rows = repo.history(a.asset.id, 3, now)
                val last = rows.lastOrNull()?.takeIf { it.at.toLocalDate() == today } ?: return@mapNotNull null
                val before = rows.lastOrNull { it.at.toLocalDate() < today && it.currency == last.currency } ?: return@mapNotNull null
                a.asset.id to (last.price.divide(before.price, MathContext.DECIMAL64).subtract(BigDecimal.ONE).toDouble() * 100)
            }.toMap()
        val before = told()
        val rules =
            InvestRules.evaluate(view, moves, today).filter { r ->
                val last = before[r.key]
                last == null || !today.isBefore(last.plusDays(r.quietDays))
            }
        if (rules.isNotEmpty()) {
            val fixed = rules.map(fixedText)
            val prompt = PROMPT + fixed.joinToString("\n") { "- $it" }
            val text = runCatching { write(prompt) }.getOrNull()?.trim()?.ifEmpty { null } ?: fixed.joinToString("\n")
            repo.addNote(rules.singleOrNull()?.scope ?: "ALL", text, now)
            notify(text)
            markTold(before.filterValues { it.isAfter(today.minusDays(KEEP_DAYS)) } + rules.associate { it.key to today })
        }
        markRan(slot)
    }

    private companion object {
        const val KEEP_DAYS = 60L
        val PROMPT get() =
            "Aşağıdaki portföy uyarılarından kullanıcıya en fazla üç cümlelik, sakin ve yönlendirici bir not yaz. Dil: ${Home.now.language}. " +
                "Yalnız verilen rakamları kullan, yeni rakam uydurma, al-sat emri verme; yalnız ne yapabileceğini öner.\n"
    }
}
