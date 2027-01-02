package dev.clavent.budget

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate
import java.time.YearMonth

/** "3'ü", "28'i": the Turkish suffix for "the Nth of the month" in model-facing text. */
internal fun dayTr(n: Int): String {
    val suffix =
        if (n % 10 == 0) {
            if (n == 20) "si" else "u"
        } else {
            when (n % 10) {
                2, 7 -> "si"
                3, 4 -> "ü"
                6 -> "sı"
                9 -> "u"
                else -> "i"
            }
        }
    return "$n'$suffix"
}

private fun describe(r: Recurring) =
    "#${r.id} ${r.category} ${Money.format(r.amount)} (${r.kind.label}) her ayın ${dayTr(r.day)}" +
        if (r.note.isNotBlank()) " — ${r.note}" else ""

/** G: recurring records and the ones waiting for approval, for budget_status; empty without any. */
internal fun recurringLines(
    rules: BudgetRules,
    today: LocalDate,
): List<String> {
    val all = rules.recurring()
    if (all.isEmpty()) return emptyList()
    val active = all.filter { it.active }
    val out = mutableListOf<String>()
    out +=
        "Tekrarlayanlar: aylık gider ${Money.format(active.filter { it.kind == Kind.VARIABLE || it.kind == Kind.FIXED }.sumOf { it.amount })} · " +
        "gelir ${Money.format(active.filter { it.kind == Kind.INCOME }.sumOf { it.amount })} — " +
        all.joinToString("; ") { describe(it) + if (it.active) "" else " (duraklatıldı)" }
    val pending = RecurringCatchUp.pending(rules, today)
    if (pending.isNotEmpty()) {
        out +=
            "Onay bekleyen tekrarlayanlar: " +
            pending.joinToString("; ") { p ->
                "#${p.recurring.id} ${p.recurring.category} ${Money.format(p.recurring.amount)} (${p.dates.joinToString(", ")})"
            } + " — kullanıcı ekranda onaylar; budget_recurring post ile onayını isteyebilirsin."
    }
    return out
}

/** G: recurring records: list, set, post (adds the due records after the user approves), skip, remove. */
class BudgetRecurringTool(
    store: BudgetStore,
    private val rules: BudgetRules,
    today: () -> LocalDate,
    private val onChange: () -> Unit,
    /** (what, dates) → the approval card's (title, detail), from strings.xml. */
    private val approvalText: (String, String) -> Pair<String, String>,
    writeFailed: () -> String,
) : BudgetTool(store, today, writeFailed) {
    override val name = "budget_recurring"
    override val description =
        """
        Monthly recurring budget records (rent, salary, subscriptions). action: list | set | post | skip | remove.
        set: category, kind (gelir | sabit | değişken | yatırım), amount, day (1-31; a shorter month uses its last day),
        optional note, start (YYYY-MM, default this month), end (YYYY-MM), active, id (to change one).
        Due records are not added on their own: the user approves them on the Budget screen, or post (id) asks the user
        and adds them; skip (id) passes the due months without adding; remove (id). Policy: post asks the user every time.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("action", "id", "category", "kind", "amount", "day", "note", "start", "end", "active")
    override val inputSchema =
        schema(listOf("action")) {
            putJsonObject("action") {
                put("type", "string")
                put("enum", buildJsonArray { listOf("list", "set", "post", "skip", "remove").forEach { add(JsonPrimitive(it)) } })
            }
            int("id")
            str("category")
            str("kind")
            amountProp("amount")
            putJsonObject("day") {
                put("type", "integer")
                put("minimum", 1)
                put("maximum", 31)
            }
            str("note")
            str("start")
            str("end")
            putJsonObject("active") { put("type", "boolean") }
        }

    override suspend fun run(args: JsonObject): ToolResult = throw IllegalStateException("needs the call context")

    override suspend fun run(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val now = today()
        return when (val action = args.text("action")) {
            "list" -> ToolResult(listText(now), Effect.NO_CHANGE)
            "set" -> set(args, now)
            "post" -> post(find(args) ?: return missing(args), now, ctx)
            "skip" -> {
                val r = find(args) ?: return missing(args)
                if (RecurringCatchUp.due(r, now).isEmpty()) return ToolResult("#${r.id} için bekleyen ay yok.", Effect.NO_CHANGE)
                RecurringCatchUp.skip(rules, r.id, now)
                onChange()
                ToolResult("#${r.id} bu sefer eklenmeden geçildi.", Effect.CHANGED)
            }
            "remove" -> {
                val r = find(args) ?: return missing(args)
                rules.removeRecurring(r.id)
                onChange()
                ToolResult("#${r.id} tekrarlayan kayıt silindi (eklenmiş kayıtlar duruyor).", Effect.CHANGED)
            }
            else -> throw ToolArgumentException("action must be list, set, post, skip or remove (got $action)")
        }
    }

    private fun idOf(args: JsonObject): Long =
        (args["id"] as? JsonPrimitive)?.takeUnless { it.isString }?.contentOrNull?.toLongOrNull()
            ?: throw ToolArgumentException("id is required")

    private fun find(args: JsonObject): Recurring? = idOf(args).let { id -> rules.recurring().firstOrNull { it.id == id } }

    private fun missing(args: JsonObject) = ToolResult("Böyle bir tekrarlayan kayıt yok (#${idOf(args)}). Liste için action: list.", Effect.NO_CHANGE)

    private fun listText(now: LocalDate): String {
        val all = rules.recurring()
        if (all.isEmpty()) return "Tekrarlayan kayıt yok."
        return all.joinToString("\n") { r ->
            describe(r) + " · sonraki ${RecurringCatchUp.next(r, now) ?: "yok, süresi doldu"} · " + if (r.active) "aktif" else "duraklatıldı"
        }
    }

    private fun set(
        args: JsonObject,
        now: LocalDate,
    ): ToolResult {
        val old = if (args.containsKey("id")) find(args) ?: return missing(args) else null
        val day =
            args["day"]?.let { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.contentOrNull?.toIntOrNull()?.takeIf { d -> d in 1..31 } }
        if (args.containsKey("day") && day == null) throw ToolArgumentException("day must be 1-31")
        val r =
            Recurring(
                id = old?.id ?: 0,
                category = args.text("category")?.trim()?.ifEmpty { null } ?: old?.category ?: throw ToolArgumentException("category is required"),
                kind = args.kind("kind") ?: old?.kind ?: throw ToolArgumentException("kind is required"),
                amount = args.amount("amount") ?: old?.amount ?: throw ToolArgumentException("amount is required"),
                note = args.text("note")?.trim() ?: old?.note.orEmpty(),
                day = day ?: old?.day ?: throw ToolArgumentException("day is required"),
                start = args.month("start") ?: old?.start ?: YearMonth.from(now),
                end = if (args.containsKey("end")) args.month("end") else old?.end,
                active = (args["active"] as? JsonPrimitive)?.booleanOrNull ?: old?.active ?: true,
                lastPosted = old?.lastPosted,
            )
        val id = rules.saveRecurring(r)
        onChange()
        val due = RecurringCatchUp.due(r.copy(id = id), now)
        return ToolResult(
            "#$id kaydedildi: ${r.category} ${Money.format(r.amount)} her ayın ${dayTr(r.day)}." +
                if (due.isNotEmpty()) " Bekleyen: ${due.joinToString(", ")} — kullanıcı onaylayınca eklenir." else "",
            Effect.CHANGED,
        )
    }

    private suspend fun post(
        r: Recurring,
        now: LocalDate,
        ctx: ToolContext,
    ): ToolResult {
        val dates = RecurringCatchUp.due(r, now)
        if (dates.isEmpty()) return ToolResult("#${r.id} için bekleyen ay yok.", Effect.NO_CHANGE)
        val what = "${r.category} ${Money.format(r.amount)} ${Money.unit}" + if (r.note.isNotBlank()) " — ${r.note}" else ""
        val (title, detail) = approvalText(what, dates.joinToString(", "))
        // Always the user's call, even in full approval mode (spec: recurring records are added only when approved).
        val ok = withContext(TaskCalls.AlwaysAsk()) { ctx.requestApproval(title, detail) }
        if (!ok) return ToolResult("Kullanıcı tekrarlayan kaydı eklemeyi onaylamadı.", Effect.NEEDS_USER)
        val n = RecurringCatchUp.approve(rules, r.id, now)
        onChange()
        return ToolResult("#${r.id}: $n kayıt eklendi.", Effect.CHANGED)
    }
}
