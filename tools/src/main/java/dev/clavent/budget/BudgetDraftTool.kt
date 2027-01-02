package dev.clavent.budget

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate

/** #50: a savings plan as a card with Show, Apply and Edit together; the user's tap applies it, never the agent. */
class BudgetDraftTool(
    store: BudgetStore,
    private val drafts: BudgetDrafts,
    today: () -> LocalDate,
    writeFailed: () -> String,
) : BudgetTool(store, today, writeFailed) {
    override val name = NAME
    override val description =
        """
        Draft a spending plan for the user ("gereksiz harcamaları azalt", "birikim yapmak istiyorum"). limits: up to 8 of
        {category (an existing name), amount (lira a month) or remove: true}; saving: the monthly saving (lira); why: one
        sentence. Read budget_status first. Nothing changes yet: the plan stands on a card under your reply and only the
        user applies or undoes it there. The phone adds what it is based on and what is uncertain. To change a plan, draft
        it again. A plan never moves money or touches records. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("limits", "saving", "why")
    override val inputSchema =
        schema(emptyList()) {
            putJsonObject("limits") {
                put("type", "array")
                put("maxItems", MOST)
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        str("category")
                        amountProp("amount")
                        putJsonObject("remove") { put("type", "boolean") }
                    }
                    putJsonArray("required") { add("category") }
                }
            }
            amountProp("saving")
            str("why")
        }

    override suspend fun run(args: JsonObject): ToolResult {
        val list = args["limits"]?.let { it as? JsonArray ?: throw ToolArgumentException("limits must be a list") }.orEmpty()
        if (list.size > MOST) throw ToolArgumentException("at most $MOST limits")
        val limits =
            list.associate { item ->
                val row = item as? JsonObject ?: throw ToolArgumentException("each limit is {category, amount}")
                val category = row.text("category")?.trim().orEmpty().ifEmpty { throw ToolArgumentException("category is required") }
                val remove = (row["remove"] as? JsonPrimitive)?.booleanOrNull == true
                category to if (remove) null else row.amount("amount") ?: throw ToolArgumentException("give amount, or remove: true")
            }
        val saving = args.amount("saving")
        if (limits.isEmpty() && saving == null) throw ToolArgumentException("give limits, saving or both")
        val draft =
            try {
                drafts.make(limits, saving, args.text("why").orEmpty().trim())
            } catch (e: BudgetDrafts.UnknownCategory) {
                return ToolResult("\"${e.name}\" adında bir kategori yok; plan yazılmadı. Kategoriler: ${e.known.joinToString()}.", Effect.NO_CHANGE)
            }
        val b = draft.basis
        val ground =
            if (b.months == 0) {
                "Önceki aylardan kayıt yok; plan yalnız kullanıcının sözüne dayanıyor."
            } else {
                "Dayanak: ${b.months} ay, ${b.records} kayıt, aylık harcama ${Money.full(b.spending)}, gelir ${Money.full(b.incomeLow)} ile ${Money.full(b.incomeHigh)} arası."
            }
        val rows = draft.limits.joinToString("") { "\n${it.category}: aylık ortalama ${Money.full(it.usual)}, yeni limit ${it.now?.let(Money::full) ?: "yok"}." }
        return ToolResult(
            "$MARK ${draft.id}: taslak cevabının altındaki kartta. Kullanıcı Uygula'ya basana kadar hiçbir şey değişmedi.\n$ground$rows",
            Effect.CHANGED,
        )
    }

    companion object {
        const val NAME = "budget_draft"
        private const val MARK = "BUDGET_DRAFT"
        private const val MOST = 8
        private val LINE = Regex("""\bBUDGET_DRAFT (\d{1,9})\b""")

        /** The plan a finished step of this tool made. */
        fun read(result: String): Int? = LINE.find(result)?.groupValues?.get(1)?.toIntOrNull()
    }
}
