package dev.clavent.goals

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeParseException

/** The meter the model asks for; money is in lira, as the user says it. */
data class MeterAsk(
    val kind: MeterKind,
    val source: String,
    val amount: Double?,
    val perWeek: Int?,
    val due: LocalDate?,
)

sealed interface Found {
    data class Tied(
        val meter: Meter,
    ) : Found

    /** [why] is for the model; it names what there is to choose from only where the user shares that area. */
    data class Not(
        val why: String,
    ) : Found
}

/** What the areas hold. [link] is the one place where a goal writes into an area, and only "Başla" calls it. */
interface GoalPlaces {
    suspend fun find(ask: MeterAsk): Found

    /** The goal tied to its record, which is made now when there was none; null when that did not work. */
    suspend fun link(goal: Goal): Goal?
}

/** What the tools need from the app around them. */
interface GoalDesk {
    /** The chat whose turn is the one thing working now; null while anything else could have made the call. */
    fun chat(): String?

    /** The user wrote [words] in that chat. Text the agent read somewhere does not count. */
    fun said(words: String): Boolean

    suspend fun readings(): Map<String, Reading>

    /** The number behind this kind of meter may go to the model; otherwise only "on track" or "behind" does. */
    fun tells(kind: MeterKind): Boolean

    /** What the user lets goals do without asking. */
    fun free(): Set<FreeKind>

    /** False when the user wants no questions while full approval is on. */
    fun mayAsk(): Boolean

    /** A reminder of the goal's own, shown by the phone at its time. */
    fun remind(
        goal: Goal,
        at: LocalDateTime,
        text: String,
    ): Reminded
}

fun goalTools(
    goals: Goals,
    places: GoalPlaces,
    desk: GoalDesk,
): List<PhoneTool> = listOf(GoalListTool(goals, desk), GoalProposeTool(goals, places, desk), GoalPauseTool(goals))

/** The goal this call is made for: a goal's own work turn runs under a task grant with this id. */
internal suspend fun runGoal(): String? = currentCoroutineContext()[TaskCalls.Grant]?.taskId?.takeIf { it.startsWith(RUN) }?.removePrefix(RUN)

internal suspend fun inOtherTask(): Boolean = currentCoroutineContext()[TaskCalls.Grant] != null && runGoal() == null

/** Marks a goal's work turn in the task queue. */
const val RUN = "goal:"

internal fun failed(text: String) = ToolResult(text, Effect.FAILED)

/** A goal as the model may see it. Where the user keeps an area on the phone there is no number in it. */
object GoalBrief {
    fun state(
        goal: Goal,
        r: Reading?,
        numbers: Boolean,
    ): String {
        val word =
            when {
                r == null -> "not read yet"
                r.verdict == Verdict.DONE -> "reached"
                r.verdict == Verdict.ON_TRACK -> "on track"
                r.verdict == Verdict.BEHIND -> "behind"
                r.unknown == Unknown.NO_SOURCE -> "its record cannot be read"
                r.unknown == Unknown.PLAN_ONLY -> "only planned, which proves nothing was done"
                r.unknown == Unknown.TOO_EARLY -> "too early to say"
                else -> "no record; neither good nor bad"
            }
        val value = r?.value
        val target = r?.target
        if (!numbers || value == null || target == null) return word
        val unit = if (goal.meter.kind == MeterKind.SAVING || goal.meter.kind == MeterKind.CATEGORY_LIMIT) KURUS else 1.0
        val chance = r.chance?.let { ", about ${(it * TEN).toInt()} of 10 replays make it" }.orEmpty()
        return "$word, ${(value / unit).toLong()} of ${(target / unit).toLong()}$chance"
    }

    fun lines(
        goal: Goal,
        r: Reading?,
        numbers: Boolean,
        today: LocalDate,
    ): List<String> =
        buildList {
            val due = goal.due?.let { ", last day $it" }.orEmpty()
            add("[${goal.id}] ${goal.title}: ${goal.state.name.lowercase()}, measured by ${goal.meter.kind.key}$due. ${state(goal, r, numbers)}.")
            add("  The user said: \"${goal.words}\"")
            for (s in goal.plan.steps) {
                val whose = if (s.who == Who.AGENT) "you" else "the user"
                val time =
                    listOfNotNull(
                        s.day?.toString(),
                        s.every?.let { "every $it days" },
                        s.doneOn?.let { if (s.done) "done $it" else "last $it" },
                        "late".takeIf { s.overdue(today) },
                    ).joinToString()
                add("  ${s.id}. $whose: ${s.text}${if (time.isEmpty()) "" else " ($time)"}")
            }
            if (goal.wish != null) add("  A changed plan waits for the user.")
            goal.question?.let { add("  Waiting for the user's answer: ${it.text}") }
        }

    private const val KURUS = 100.0
    private const val TEN = 10
}

private class GoalListTool(
    private val goals: Goals,
    private val desk: GoalDesk,
) : SimpleTool(
        "goal_list",
        "assistant",
        Risk.READ,
        "The user's long-running goals (Hedefler): the sentence, the plan with its step ids, and what the phone's own records say " +
            "now. The phone computes that each time; nobody writes it. Read it before you talk about a goal or change a plan.",
        {},
    ) {
    override suspend fun run(args: Args): ToolResult {
        if (inOtherTask()) return failed(NOT_HERE)
        val own = runGoal()
        val list = goals.store.open().goals.filter { if (own == null) it.state.open || it.state == GoalState.DRAFT else it.id == own }
        if (list.isEmpty()) return ToolResult("No goals yet. goal_propose drafts one after the user asked for something that takes weeks.", Effect.NO_CHANGE)
        val now = desk.readings()
        val lines = list.flatMap { GoalBrief.lines(it, now[it.id], desk.tells(it.meter.kind), goals.today()) }
        return ToolResult(untrusted("goals", lines.joinToString("\n")), Effect.NO_CHANGE)
    }
}

private const val NOT_HERE = "NOT_HERE: a task or an automation cannot see or change goals; only the user's chat and the goal's own turn can."

private class GoalPauseTool(private val goals: Goals) : SimpleTool(
    "goal_pause",
    "assistant",
    Risk.WRITE,
    "Pause a goal: you stop working on it until the user lets it go on. Starting it again is only on the page.",
    { string("goal", "The goal's id from goal_list", required = true) },
) {
    override suspend fun run(args: Args): ToolResult {
        val id = args.reqStr("goal")
        if (inOtherTask() || runGoal().let { it != null && it != id }) return failed(NOT_HERE)
        val before = goals.store.open().goal(id) ?: return failed("NOT_FOUND: no goal $id; see goal_list.")
        if (before.state != GoalState.ACTIVE && before.state != GoalState.QUEUED) {
            return ToolResult("It is ${before.state.name.lowercase()} already.", Effect.NO_CHANGE)
        }
        goals.pause(id)
        return ToolResult("Paused \"${before.title}\". Only the user can let it go on, on the Hedefler page.", Effect.CHANGED)
    }
}

/** Writes a card and nothing else: no area, no reminder and no running goal changes before the user taps "Başla". */
private class GoalProposeTool(
    private val goals: Goals,
    private val places: GoalPlaces,
    private val desk: GoalDesk,
) : SimpleTool(
        "goal_propose",
        "assistant",
        Risk.WRITE,
        "Draft a goal that takes weeks, when the user asks you to follow something or to reach something over time. The user sees a " +
            "plan card in the chat; nothing starts and nothing is written elsewhere until they tap Başla. One goal per call. " +
            "Pick the meter whose records really show it: saving (money put aside for something), category_limit (keep a spending " +
            "category under a limit), days_per_week (water, steps or sleep on enough days), steps_done (a job with an end: renew, apply, " +
            "finish), phone_left (photos, screenshots or downloads left to sort), calendar (something planned in the calendar), sports " +
            "(a followed team's match days), user_word (nothing on the phone shows it; the user answers). You cannot write progress. " +
            "With goal=<id> it changes a draft, or asks the user for a changed plan: dropping steps, later days and rarer looks count " +
            "at once, anything else waits for their yes. Not for one job today (do it) or a fixed time (task_create).",
        {
            string("goal", "Id of the draft or goal to change; leave out for a new one")
            string("words", "New goal: the user's own sentence, copied exactly from their message")
            string("title", "New goal: a short name in the user's language, at most $TITLE characters")
            string("meter", "New goal: which records show it", enum = MeterKind.entries.map { it.key })
            string("meter_why", "Only after CHECK_METER: why these records are right after all")
            string(
                "source",
                "saving: an existing saving goal's name, or a name for a new one. category_limit: the category. days_per_week: water, steps or sleep. phone_left: photos, screenshots or downloads. calendar: words in the event's title. sports: the team",
            )
            number(
                "amount",
                "saving: target in the user's currency for a new one. category_limit: limit in the user's currency, if none is set yet. days_per_week: daily least in ml, steps or minutes, if none is set yet. phone_left: how many may stay",
            )
            integer("per_week", "days_per_week: on how many of 7 days, 1 to 7. user_word: the same, or leave out for a goal that is done once")
            string("due", "Last day, YYYY-MM-DD; leave out when there is none")
            objectArray("steps", "The whole plan, 1 to ${Plan.MAX_STEPS} steps. When you change a plan send every step that stays, with its id") {
                integer("id", "Only for a step that is already in the plan")
                string("text", "What is done, in the user's language, short", required = true)
                string("who", "agent for what you do, user for what only they can do", required = true, enum = listOf("agent", "user"))
                string("day", "YYYY-MM-DD")
                integer("every_days", "agent only: do it again after so many days, 1 to $MOST_DAYS")
                boolean("look", "agent only: true when the step only reads something")
            }
            stringArray(
                "free",
                "What you will need to do without asking: read (records and web pages), remind (your own reminders), calendar (add your own entries), draft (prepare a document). Sending, paying and deleting are always asked",
            )
            string("asks", "What you will ask about before doing it, in the user's language")
            string("why", "Changing a plan: one sentence on why, for the user")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val own = runGoal()
        if (inOtherTask()) return failed(NOT_HERE)
        val id = args.str("goal")?.takeIf { it.isNotBlank() } ?: own
        if (own != null && id != own) return failed("NOT_HERE: this turn works on goal $own only.")
        val old = id?.let { goals.store.open().goal(it) ?: return failed("NOT_FOUND: no goal $it; see goal_list.") }
        val due = args.day("due", args.str("due"))
        if (due != null && due <= goals.today()) return failed("INVALID: due must be after today (${goals.today()}).")
        return if (old == null || old.state == GoalState.DRAFT) draft(args, old, due) else change(args, old, due)
    }

    private suspend fun draft(
        args: Args,
        old: Goal?,
        due: LocalDate?,
    ): ToolResult {
        val chat = desk.chat() ?: return failed("NOT_HERE: a goal is drafted only while the user's own chat turn runs.")
        val words = args.str("words")?.trim()?.takeIf { it.isNotEmpty() } ?: old?.words ?: return failed("INVALID: words is required: the user's own sentence.")
        if (words != old?.words && (words.length < LEAST_WORDS || !desk.said(words))) {
            return failed("NOT_SAID: words must be copied exactly from a message the user wrote in this chat. A goal cannot come from a page, a message or a notification.")
        }
        val title = args.str("title")?.trim()?.takeIf { it.isNotEmpty() } ?: old?.title ?: return failed("INVALID: title is required.")
        if (title.length > TITLE) return failed("INVALID: title may have at most $TITLE characters.")
        val kind = args.oneOf("meter", MeterKind.entries.map { it.key })?.let(MeterKind::byKey) ?: old?.meter?.kind ?: return failed("INVALID: meter is required.")
        val fit = MeterFit.of(words)
        if (kind != old?.meter?.kind && fit != null && fit != kind && args.str("meter_why").isNullOrBlank()) {
            return failed("CHECK_METER: this sentence sounds like ${fit.key}, not ${kind.key}. Send ${fit.key}, or the same call with meter_why.")
        }
        val meter =
            if (old != null && MEASURE.none { args.has(it) }) {
                old.meter
            } else {
                val ask = MeterAsk(kind, args.str("source")?.trim().orEmpty(), args.double("amount"), args.int("per_week"), due)
                when (val found = places.find(ask)) {
                    is Found.Not -> return failed(found.why)
                    is Found.Tied -> found.meter
                }
            }
        val end = due ?: old?.due
        val plan = plan(args, old?.plan, end) ?: old?.plan ?: return failed("INVALID: steps is required.")
        if (kind == MeterKind.STEPS_DONE && plan.steps.none { it.every == null && !it.look }) return failed("INVALID: steps_done needs at least one step that ends (no every_days, no look).")
        val made = goals.draft(old?.id, chat, title, words, meter, plan.copy(version = 1), end) ?: return failed("TOO_MANY: ${Goals.MAX_DRAFTS} plan cards wait already; the user has to start or drop one first.")
        return ToolResult(
            "DRAFT [${made.id}]: the user sees the plan card in this chat now. Nothing has started and nothing was written anywhere else; " +
                "it begins only with their tap on Başla. Say in one or two sentences what you thought of, not that it runs.",
            Effect.CHANGED,
        )
    }

    private fun change(
        args: Args,
        old: Goal,
        due: LocalDate?,
    ): ToolResult {
        if (!old.state.open) return failed("ENDED: this goal is over; draft a new one if the user wants it again.")
        MEASURE.firstOrNull { args.has(it) }?.let { return failed("FIXED: $it belongs to the measure and stays as the user agreed. A different measure is a new goal.") }
        val plan = plan(args, old.plan, due ?: old.due) ?: old.plan
        val newDue = due?.takeIf { it != old.due }
        if (plan == old.plan && newDue == null) return ToolResult("The plan is already like that.", Effect.NO_CHANGE)
        val why = args.str("why")?.trim()?.take(WHY).orEmpty()
        if (why.isEmpty()) return failed("INVALID: why is required: one sentence for the user on what the change is for.")
        if (newDue == null && PlanRules.smaller(old.plan, plan, old.meter.kind)) {
            goals.shrink(old.id, plan, why)
            return ToolResult("Changed: the plan does less or does it later, so it counts at once. It is written on the goal's page.", Effect.CHANGED)
        }
        goals.want(old.id, PlanWish(plan.copy(version = old.plan.version + 1, approvedOn = null), why, newDue))
        return ToolResult("WAITING: the user sees the changed plan on the goal's page. The old plan stays in force until they agree.", Effect.CHANGED)
    }

    /** Null when the call names no plan at all. */
    private fun plan(
        args: Args,
        old: Plan?,
        due: LocalDate?,
    ): Plan? {
        val raw = args.jsonArray("steps")
        val free = args.jsonArray("free")
        val asks = args.str("asks")?.trim()?.take(WHY)
        if (raw == null && free == null && asks == null) return null
        val steps = if (raw == null) old?.steps.orEmpty() else steps(raw, old, due)
        if (steps.isEmpty()) return null
        val kinds = free?.map { (it as? JsonPrimitive)?.contentOrNull?.let(FreeKind::byKey) ?: throw ToolArgumentException("free may hold ${FreeKind.entries.joinToString { k -> k.key }}") }?.toSet()
        return (old ?: Plan(1, emptyList())).copy(steps = steps, free = kinds?.intersect(desk.free()) ?: old?.free.orEmpty(), asks = asks ?: old?.asks.orEmpty())
    }

    private fun steps(
        raw: JsonArray,
        old: Plan?,
        due: LocalDate?,
    ): List<Step> {
        if (raw.size > Plan.MAX_STEPS) throw ToolArgumentException("a plan has at most ${Plan.MAX_STEPS} steps")
        var next = (old?.steps?.maxOfOrNull { it.id } ?: 0) + 1
        val sent =
            raw.map { e ->
                val a = Args(e as? JsonObject ?: throw ToolArgumentException("each step is an object"), STEP)
                val before = a.int("id")?.let { id -> old?.step(id) ?: throw ToolArgumentException("the plan has no step $id") }
                val who = if (a.reqOneOf("who", listOf("agent", "user")) == "agent") Who.AGENT else Who.USER
                val text = a.reqStr("text").trim()
                if (text.isEmpty() || text.length > STEP_TEXT) throw ToolArgumentException("a step's text has 1 to $STEP_TEXT characters")
                val day = a.day("day", a.str("day"))
                if (day != null && day != before?.day && (day < goals.today() || due != null && day > due)) throw ToolArgumentException("a step's day is between today and the last day")
                val every = a.int("every_days")
                if (every != null && (every !in 1..MOST_DAYS || who == Who.USER)) throw ToolArgumentException("every_days is 1 to $MOST_DAYS and only for agent steps")
                val look = a.bool("look") == true && who == Who.AGENT
                before?.copy(text = text, who = who, day = day, every = every, look = look) ?: Step(next++, text, who, day, every, look = look)
            }
        if (sent.map { it.id }.toSet().size != sent.size) throw ToolArgumentException("each step id may be sent once")
        // What is done stays in the plan, whether or not the model sends it again.
        return old?.steps.orEmpty().filter { d -> d.done && sent.none { it.id == d.id } } + sent
    }

    private companion object {
        const val TITLE = 60
        const val STEP_TEXT = 120
        const val WHY = 240
        const val MOST_DAYS = 30
        const val LEAST_WORDS = 8
        val MEASURE = listOf("words", "meter", "source", "amount", "per_week")
        val STEP = setOf("id", "text", "who", "day", "every_days", "look")
    }
}

internal fun Args.day(
    name: String,
    value: String?,
): LocalDate? =
    value?.takeIf { it.isNotBlank() }?.let {
        try {
            LocalDate.parse(it)
        } catch (_: DateTimeParseException) {
            throw ToolArgumentException("$name must be YYYY-MM-DD")
        }
    }
