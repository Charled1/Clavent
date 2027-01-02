package dev.clavent.budget

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate
import java.time.YearMonth

// MainMoneyData lives in :budget (G2/A1); same package, no import needed.

/** The main balance, the goals' share of it and what is free, as the screen and the agent see them. */
data class MainMoneySnapshot(
    val balance: Long?,
    /** Carry, this month's income and spending; null while nothing is known. */
    val split: MainMoney.Split?,
    val goals: List<GoalPlan>,
    val free: Long?,
    val pace: Long,
)

class MainMoneyService(
    val data: MainMoneyData,
    private val clock: () -> Long = System::currentTimeMillis,
    private val today: () -> LocalDate = LocalDate::now,
    /** Runs after every write a tool made, so the screen, the widget and the day strip re-read. */
    val onChange: () -> Unit = {},
    /** What the fund has gained on top of the records (ADR-0101). */
    private val pocket: () -> Long = { 0 },
) {
    fun snapshot(): MainMoneySnapshot = snapshotOf(data.goals())

    /** What the goals would look like with [candidate] added last: the new-goal sheet shows it before saving. */
    fun preview(candidate: SavingGoal): MainMoneySnapshot {
        val goals = data.goals()
        return snapshotOf(goals + candidate.copy(priority = goals.size + 1, createdAt = clock()))
    }

    /** The screen's new goal: last in order, what is left of the main balance (the agent changes order and share). */
    fun addGoal(
        name: String,
        icon: String,
        target: Long,
        due: LocalDate?,
        assetId: Long?,
    ): Long = data.insertGoal(SavingGoal(0, name, icon, target, due, data.goals().size + 1, null, assetId, clock()))

    private fun snapshotOf(goals: List<SavingGoal>): MainMoneySnapshot {
        val split = split()
        val balance = split?.let { it.balance + pocket() }
        val now = YearMonth.from(today())
        val pace = MainMoney.pace(data.monthlyNets(now), now)
        val (views, free) = GoalMath.allocate(balance ?: 0, goals, data::investValue)
        return MainMoneySnapshot(balance, split, GoalMath.plan(views, pace, now), balance?.let { free }, pace)
    }

    /** Just the number, for the widget and the day strip: no goal or investment reads. */
    fun balance(): Long? = split()?.let { it.balance + pocket() }

    /** Totals per kind of the records before [monthStart] (the pool's carry). */
    fun carried(monthStart: LocalDate): List<MainMoney.Total> = data.carried(monthStart)

    private fun split(): MainMoney.Split? {
        val start = YearMonth.from(today()).atDay(1)
        return MainMoney.splitOrNull(data.carried(start), data.month(start))
    }

    /** The budget_status line; null while nothing is known. */
    fun statusLine(): String? {
        val s = snapshot()
        val b = s.balance ?: return null
        val inGoals = s.goals.sumOf { it.view.fromMain }
        return "Ana para: ${Money.format(b)} ${Money.unit}" + (if (s.goals.isEmpty()) "" else " (hedeflere sayılan ${Money.format(inGoals)}, serbest ${Money.format(s.free ?: 0)})")
    }

    fun now(): Long = clock()

    fun today(): LocalDate = today.invoke()
}

fun mainMoneyTools(service: MainMoneyService): List<PhoneTool> =
    listOf(
        BalanceTool(service),
        GoalsTool(service),
        GoalCreateTool(service),
        GoalSetTool(service),
        GoalDeleteTool(service),
    )

/** Icons the screen draws; anything else becomes "other". */
val GOAL_ICONS = listOf("home", "car", "computer", "phone", "travel", "emergency", "education", "wedding", "other")

private abstract class MainMoneyTool(
    protected val service: MainMoneyService,
) : PhoneTool {
    override val needsUnlock = false
    override val group = "budget"
    protected abstract val allowed: Set<String>

    protected abstract fun run(args: JsonObject): ToolResult

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val unknown = args.keys - allowed
        if (unknown.isNotEmpty()) throw ToolArgumentException("unknown field(s): ${unknown.joinToString()}")
        return withContext(Dispatchers.IO) {
            try {
                run(args).also { if (it.effect == Effect.CHANGED) service.onChange() }
            } catch (e: ToolArgumentException) {
                ToolResult(e.message ?: "invalid arguments", Effect.FAILED)
            }
        }
    }

    protected fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.let { p -> if (p.isString) p.contentOrNull?.trim()?.ifEmpty { null } else p.content }

    protected fun JsonObject.amount(name: String): Long? =
        (this[name] as? JsonPrimitive)?.let { p ->
            val v = if (p.isString) Money.parse(p.content) else Money.number(p.content)
            v?.takeIf { it >= 0 } ?: throw ToolArgumentException("$name must be an amount like 25000 or 25.000")
        }

    protected fun JsonObject.whole(name: String): Int? =
        (this[name] as? JsonPrimitive)?.let { p ->
            (if (p.isString) p.content.trim().toIntOrNull() else p.intOrNull)?.takeIf { it >= 1 }
                ?: throw ToolArgumentException("$name must be a whole number from 1")
        }

    /** yyyy-MM or yyyy-MM-dd; a month means its first day. */
    protected fun parseDue(s: String): LocalDate =
        runCatching { LocalDate.parse(s) }.getOrNull()
            ?: runCatching { YearMonth.parse(s).atDay(1) }.getOrNull()
            ?: throw ToolArgumentException("due must be a month like 2028-06 or a date like 2028-06-15, or none")

    protected fun asset(query: String): Long = service.data.findAsset(query) ?: throw ToolArgumentException("No single investment matches '$query'; see portfolio_list.")

    protected fun goal(ref: String): SavingGoal {
        val goals = service.data.goals()
        return ref.toLongOrNull()?.let { id -> goals.firstOrNull { it.id == id } }
            ?: goals.filter { it.name.equals(ref, ignoreCase = true) }.singleOrNull()
            ?: goals.filter { it.name.contains(ref, ignoreCase = true) }.singleOrNull()
            ?: throw ToolArgumentException("No goal '$ref'; see budget_goals.")
    }

    /** Rewrites the order 1..n with [moved] at [to] (or kept in place). */
    protected fun reorder(
        moved: SavingGoal?,
        to: Int?,
    ) {
        val others = service.data.goals().filter { it.id != moved?.id }.toMutableList()
        if (moved != null) others.add(((to ?: moved.priority) - 1).coerceIn(0, others.size), moved)
        others.forEachIndexed { i, g -> if (g.priority != i + 1 || g.id == moved?.id) service.data.updateGoal(g.copy(priority = i + 1)) }
    }

    protected fun schema(
        required: List<String> = emptyList(),
        props: JsonObjectBuilder.() -> Unit = {},
    ) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties", props)
        if (required.isNotEmpty()) put("required", JsonArray(required.map { JsonPrimitive(it) }))
        put("additionalProperties", false)
    }

    protected fun JsonObjectBuilder.prop(
        name: String,
        description: String,
        vararg types: String,
    ) = putJsonObject(name) {
        put("type", if (types.size == 1) JsonPrimitive(types[0]) else JsonArray(types.map { JsonPrimitive(it) }))
        put("description", description)
    }
}

private class BalanceTool(service: MainMoneyService) : MainMoneyTool(service) {
    override val name = "budget_balance"
    override val risk = Risk.READ
    override val allowed = emptySet<String>()
    override val description =
        "The user's main balance (ana para), read only: what earlier months left over plus this month's income, minus " +
            "spending and money moved into investments; investments themselves are not part of it. It is never typed in: " +
            "when the user says the real amount differs, a record is missing (e.g. money they had before they started " +
            "recording goes in as an income \"Devir\" with budget_add). Credit card purchases are not recorded; a card " +
            "payment is an expense in category \"Kart ödemesi\".\nPolicy: runs directly."
    override val inputSchema = schema()

    override fun run(args: JsonObject): ToolResult {
        val s = service.snapshot()
        val split = s.split
        val b = s.balance ?: return ToolResult("Main balance not known yet: no income or expense recorded. Money the user already has goes in as an income \"Devir\" with budget_add.", Effect.NO_CHANGE)
        val parts = split?.let { " (carried from earlier months ${Money.format(it.carried)}, this month +${Money.format(it.income)} income, -${Money.format(it.out)} spent)" }.orEmpty()
        return ToolResult("Main balance: ${Money.format(b)} ${Money.unit}$parts. Free after goals: ${Money.format(s.free ?: 0)} ${Money.unit}.", Effect.NO_CHANGE)
    }
}

private class GoalsTool(service: MainMoneyService) : MainMoneyTool(service) {
    override val name = "budget_goals"
    override val risk = Risk.READ
    override val allowed = emptySet<String>()
    override val description =
        "Saving goals in order: how much each has (from the main balance and a linked investment), its target, date, what " +
            "it needs per month, and when it fills at the saving pace of the last three months. The main balance fills " +
            "goals in order; spending lowers the last ones first.\nPolicy: read runs directly."
    override val inputSchema = schema()

    override fun run(args: JsonObject): ToolResult {
        val s = service.snapshot()
        if (s.goals.isEmpty()) return ToolResult("No saving goals. budget_goal_create adds one.", Effect.NO_CHANGE)
        val lines =
            s.goals.joinToString("\n") { p ->
                val g = p.view.goal
                val parts =
                    buildList {
                        add("from main ${Money.format(p.view.fromMain)}" + (g.share?.let { " (share ${Money.format(it)})" } ?: " (what is left)"))
                        g.assetId?.let { add("${service.data.assetName(it) ?: "investment #$it"} ${Money.format(p.view.fromInvest)}") }
                        g.due?.let { add("by ${YearMonth.from(it)}") }
                        p.monthlyNeeded?.let { add("needs ${Money.format(it)}/month") }
                        p.eta?.let { add("at this pace $it") } ?: if (p.view.left > 0) add("no saving pace yet") else Unit
                    }
                "${g.priority}. [${g.id}] ${g.name}: ${Money.format(p.view.saved)} / ${Money.format(g.target)} ${Money.unit} (${p.percent}%) · " + parts.joinToString(" · ")
            }
        val head = "Main balance: ${s.balance?.let { Money.format(it) } ?: "not known"} ${Money.unit} · saving pace ${Money.format(s.pace)} ${Money.unit}/month"
        return ToolResult("$head\n$lines\nFree: ${Money.format(s.free ?: 0)} ${Money.unit}", Effect.NO_CHANGE)
    }
}

private class GoalCreateTool(service: MainMoneyService) : MainMoneyTool(service) {
    override val name = "budget_goal_create"
    override val risk = Risk.WRITE
    override val allowed = setOf("name", "target", "due", "icon", "priority", "share", "asset")
    override val description =
        "Add a saving goal (house, car, computer…). It goes last in order unless priority says otherwise. share caps what it " +
            "takes from the main balance (leave out = what is left); asset links an investment whose value counts towards it. " +
            "There is no 'put money aside' step: what is left of the main balance fills the goals.\nPolicy: runs directly."
    override val inputSchema =
        schema(listOf("name", "target")) {
            prop("name", "e.g. Ev peşinatı", "string")
            prop("target", "Target amount in the user's own money, digits only", "string", "number")
            prop("due", "Optional month (2028-06) or date", "string")
            prop("icon", "One of: ${GOAL_ICONS.joinToString()}", "string")
            prop("priority", "Position in the order, 1 = filled first", "integer")
            prop("share", "Optional fixed amount from the main balance", "string", "number")
            prop("asset", "Optional investment name or symbol from portfolio_list", "string")
        }

    override fun run(args: JsonObject): ToolResult {
        val name = args.text("name")?.take(NAME_MAX) ?: throw ToolArgumentException("name is required")
        val target = args.amount("target")?.takeIf { it > 0 } ?: throw ToolArgumentException("target must be above 0")
        val due = args.text("due")?.let(::parseDue)
        val assetId = args.text("asset")?.let(::asset)
        val icon = args.text("icon")?.takeIf { it in GOAL_ICONS } ?: "other"
        val count = service.data.goals().size
        val goal = SavingGoal(0, name, icon, target, due, count + 1, args.amount("share"), assetId, service.now())
        val id = service.data.insertGoal(goal)
        args.whole("priority")?.let { p -> reorder(goal.copy(id = id), p) }
        return ToolResult("Goal [$id] $name added (${Money.format(target)} ${Money.unit}). budget_goals shows its share.", Effect.CHANGED)
    }
}

private class GoalSetTool(service: MainMoneyService) : MainMoneyTool(service) {
    override val name = "budget_goal_set"
    override val risk = Risk.WRITE
    override val allowed = setOf("goal", "name", "target", "due", "icon", "priority", "share", "asset")
    override val description =
        "Change a saving goal as the user says: its order (priority 1 = filled first), its fixed share of the main balance " +
            "(share=rest = what is left), the linked investment (asset=none unlinks), target, date (due=none clears) or " +
            "name.\nPolicy: runs directly."
    override val inputSchema =
        schema(listOf("goal")) {
            prop("goal", "Goal id or name from budget_goals", "string")
            prop("name", "New name", "string")
            prop("target", "New target amount", "string", "number")
            prop("due", "Month, date or none", "string")
            prop("icon", "One of: ${GOAL_ICONS.joinToString()}", "string")
            prop("priority", "New position in the order", "integer")
            prop("share", "Fixed amount from the main balance, or rest", "string", "number")
            prop("asset", "Investment name or symbol, or none", "string")
        }

    override fun run(args: JsonObject): ToolResult {
        val g = goal(args.text("goal") ?: throw ToolArgumentException("goal is required"))
        var next = g
        args.text("name")?.let { next = next.copy(name = it.take(NAME_MAX)) }
        args.amount("target")?.let { next = next.copy(target = it.takeIf { t -> t > 0 } ?: throw ToolArgumentException("target must be above 0")) }
        args.text("due")?.let { next = next.copy(due = if (it.equals("none", true)) null else parseDue(it)) }
        args.text("icon")?.let { next = next.copy(icon = it.takeIf { i -> i in GOAL_ICONS } ?: "other") }
        args.text("share")?.let { s -> next = next.copy(share = if (s.equals("rest", true)) null else args.amount("share")) }
        args.text("asset")?.let { a -> next = next.copy(assetId = if (a.equals("none", true)) null else asset(a)) }
        service.data.updateGoal(next)
        args.whole("priority")?.let { p -> reorder(next, p) }
        return ToolResult("Goal [${g.id}] ${next.name} updated. budget_goals shows the new shares.", Effect.CHANGED)
    }
}

private class GoalDeleteTool(service: MainMoneyService) : MainMoneyTool(service) {
    override val name = "budget_goal_delete"
    override val risk = Risk.WRITE
    override val allowed = setOf("goal")
    override val description = "Delete a saving goal; the ones after it move up.\nPolicy: runs directly."
    override val inputSchema = schema(listOf("goal")) { prop("goal", "Goal id or name from budget_goals", "string") }

    override fun run(args: JsonObject): ToolResult {
        val g = goal(args.text("goal") ?: throw ToolArgumentException("goal is required"))
        service.data.deleteGoal(g.id)
        reorder(null, null)
        return ToolResult("Goal [${g.id}] ${g.name} deleted.", Effect.CHANGED)
    }
}

private const val NAME_MAX = 60
