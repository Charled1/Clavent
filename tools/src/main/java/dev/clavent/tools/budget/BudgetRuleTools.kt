package dev.clavent.budget

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate

/** G: "Limitler: Market 4.500/4.000 (aşıldı 500), …" for budget_status; null without limits. */
internal fun limitsLine(
    m: Month,
    limits: Map<String, Long>,
): String? {
    if (limits.isEmpty()) return null
    return "Limitler: " +
        limits.entries.joinToString(", ") { (category, limit) ->
            val spent = LimitAlerts.spent(m, category)
            val state = if (spent > limit) "aşıldı ${Money.format(spent - limit)}" else "kalan ${Money.format(limit - spent)}"
            "$category ${Money.format(spent)}/${Money.format(limit)} ($state)"
        }
}

/** G: sets or removes a category's monthly limit (applies to every month). */
class BudgetLimitTool(
    store: BudgetStore,
    private val rules: BudgetRules,
    today: () -> LocalDate,
    private val onChange: () -> Unit,
    writeFailed: (java.io.File?) -> String,
) : BudgetTool(store, today, writeFailed) {
    override val name = "budget_limit"
    override val description =
        """
        Set or remove a monthly spending limit for one budget category (it applies to every month; the user is warned
        once at 80% and once at 100%). Required: category (an existing category name). Then amount (lira) to set, or
        remove: true. budget_status shows limits with what is spent. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("category", "amount", "remove")
    override val inputSchema =
        schema(listOf("category")) {
            str("category")
            amountProp("amount")
            putJsonObject("remove") { put("type", "boolean") }
        }

    override suspend fun run(args: JsonObject): ToolResult {
        val category = args.text("category")?.trim().orEmpty().ifEmpty { throw ToolArgumentException("category is required") }
        val remove = (args["remove"] as? JsonPrimitive)?.booleanOrNull == true
        val amount = if (remove) null else args.amount("amount") ?: throw ToolArgumentException("give amount, or remove: true")
        if (!rules.setLimit(category, amount)) {
            return ToolResult("\"$category\" adında bir kategori yok; limit konmadı. Kategoriler budget_status çıktısında.", Effect.NO_CHANGE)
        }
        onChange()
        return ToolResult(
            if (amount == null) "$category limiti kaldırıldı." else "$category için aylık limit ${Money.format(amount)} TL.",
            Effect.CHANGED,
        )
    }
}
