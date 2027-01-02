package dev.clavent.budget

import dev.clavent.assistant.SuggestionRules
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

/**
 * Spec 2026-12-06: the monthly saving share. The user says it ("her ay 5.000 birikim"), the agent sets it; until moved it
 * stays in the main balance but is not spendable.
 */
class BudgetSavingTool(
    store: BudgetStore,
    today: () -> LocalDate,
    private val onChange: () -> Unit,
    writeFailed: () -> String,
    private val share: SavingShareStore,
    pool: PoolReader,
) : BudgetTool(store, today, writeFailed, pool) {
    override val name = "budget_saving"
    override val description =
        """
        The monthly saving share the user tells you ("her ay 5.000 birikim ayır"). Without arguments: reads the share and
        what was moved this month. amount: sets it (lira, e.g. 5000 or "5.000"). clear: true removes it. Until it is moved
        (budget_saving_move) it stays in the main balance but today's spendable leaves it out. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("amount", "clear")
    override val inputSchema =
        schema(emptyList()) {
            amountProp("amount")
            putJsonObject("clear") { put("type", "boolean") }
        }

    override suspend fun run(args: JsonObject): ToolResult {
        val clear = (args["clear"] as? JsonPrimitive)?.booleanOrNull == true
        val amount = args.amount("amount")
        if (clear && amount != null) throw ToolArgumentException("give either amount or clear, not both")
        if (clear) {
            share.setSavingShare(null)
            onChange()
            return ToolResult("Aylık birikim payı kaldırıldı.\n" + dailyLine(), Effect.CHANGED)
        }
        if (amount != null) {
            share.setSavingShare(amount)
            onChange()
            return ToolResult("Aylık birikim payı: ${Money.format(amount)} ${Money.unit}.\n" + dailyLine(), Effect.CHANGED)
        }
        val p = pool.read(YearMonth.from(today()), today())
        val text =
            share.savingShare()?.let { "Aylık birikim payı: ${Money.format(it)} ${Money.unit} · bu ay taşınan ${Money.format(p.savingMoved)} ${Money.unit}." }
                ?: "Aylık birikim payı söylenmedi (hesapta 0)."
        return ToolResult(text, Effect.NO_CHANGE)
    }
}

/**
 * Spec 2026-12-06: "birikimi Vadeli'ye at / yatırıma çek". Records the move as an investment out of the main balance after
 * the user approves; it never adds money to Futures or the portfolio (their own tools do that).
 */
class BudgetSavingMoveTool(
    store: BudgetStore,
    today: () -> LocalDate,
    private val onChange: () -> Unit,
    writeFailed: () -> String,
    pool: PoolReader,
    private val approvalTitle: () -> String,
) : BudgetTool(store, today, writeFailed, pool) {
    override val name = "budget_saving_move"
    override val description =
        """
        Record that this month's saving left the main balance, when the user says so ("birikimi Vadeli'ye at", "birikimi
        yatırıma çek"). to: Vadeli | Yatırım. Optional asset (for Yatırım, e.g. Altın) and amount (lira; default: what of this
        month's share is not moved yet). Only the budget record is written: to put the money into Futures or the portfolio,
        use their own tools afterwards. Policy: always asks.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("to", "asset", "amount")
    override val inputSchema =
        schema(listOf("to")) {
            str("to")
            str("asset")
            amountProp("amount")
        }

    override suspend fun run(args: JsonObject): ToolResult = throw IllegalStateException("needs the call context")

    override suspend fun run(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val to =
            when (args.text("to")?.trim()?.let { SuggestionRules.fold(it) }) {
                "vadeli" -> TO_FUTURES
                "yatirim" -> TO_INVEST
                else -> throw ToolArgumentException("to must be Vadeli or Yatırım")
            }
        val asset = args.text("asset")?.trim()?.takeIf { it.isNotEmpty() }
        val target = if (to == TO_INVEST && asset != null) "$to · $asset" else to
        val day = today()
        val amount =
            args.amount("amount")
                ?: pool.read(YearMonth.from(day), day).reserved.takeIf { it > 0 }
                ?: throw ToolArgumentException("Bu ay taşınacak birikim kalmadı; tutarı açıkça ver (amount).")
        val what = "${Money.format(amount)} ${Money.unit} → $target"
        if (!ctx.requestApproval(approvalTitle(), what)) return ToolResult("Kullanıcı taşımadı: $what.", Effect.NEEDS_USER)
        val entry = Entry(day, amount, Kind.INVEST, BudgetPool.SAVING_CATEGORY, target, "")
        try {
            store.insertChecked(entry)
        } catch (match: DuplicateEntry) {
            if (!ctx.requestApproval("Bu aktarım zaten kayıtlı. Bir tane daha eklensin mi?", what)) {
                return ToolResult("Aynı aktarım tekrar eklenmedi.", Effect.NEEDS_USER)
            }
            try {
                store.insertChecked(entry, match.count)
            } catch (_: DuplicateEntry) {
                return ToolResult("Onay sırasında aynı aktarım eklendi. Tekrar eklenmedi.", Effect.NO_CHANGE)
            }
        }
        onChange()
        return ToolResult(
            "Birikim taşındı: $what (ana paradan çıktı). $target bakiyesine eklemek için ilgili aracı ayrıca kullan.\n" + dailyLine(),
            Effect.CHANGED,
        )
    }

    private companion object {
        const val TO_FUTURES = "Vadeli"
        const val TO_INVEST = "Yatırım"
    }
}

/** Spec 2026-12-06 "PDF dışa aktarma": the month's statement as a PDF; the app writes it and opens the share sheet. */
class BudgetExportTool(
    store: BudgetStore,
    today: () -> LocalDate,
    writeFailed: () -> String,
    private val export: suspend (YearMonth) -> File,
) : BudgetTool(store, today, writeFailed) {
    override val name = "budget_export"
    override val description =
        """
        The month's budget statement as a PDF ("bu ayın PDF'ini çıkar"): carry-over, income, this month's total, spending,
        saving moved, month-end balance, spending by category, fixed costs and every record. Optional month (YYYY-MM,
        default this month). Opens the share sheet on the phone and returns the file path. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val allowed = setOf("month")
    override val inputSchema = schema(emptyList()) { str("month") }

    override suspend fun run(args: JsonObject): ToolResult {
        val ym = args.month("month") ?: YearMonth.from(today())
        val file = export(ym)
        return ToolResult("Bütçe dökümü hazır ($ym): ${file.path}. Paylaşım menüsü açıldı.", Effect.NO_CHANGE)
    }
}
