package dev.clavent.goals

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import kotlinx.serialization.json.JsonObject
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeParseException

enum class Reminded { SET, FULL, FAILED }

/** What only a goal's own work turn may use. */
fun goalTurnTools(
    goals: Goals,
    desk: GoalDesk,
    seen: RunLog,
): List<PhoneTool> = listOf(GoalStepTool(goals, seen), GoalAskTool(goals, desk), GoalRemindTool(goals, desk))

private const val ONLY_TURN = "NOT_HERE: only a goal's own work turn uses this. In the chat talk to the user directly; goal_propose changes a plan."

/** The model says which step and which tool; whether that is true is read from what the phone saw. */
private class GoalStepTool(
    private val goals: Goals,
    private val seen: RunLog,
) : SimpleTool(
        "goal_step",
        "assistant",
        Risk.WRITE,
        "In a goal's work turn: report one of your own plan steps as done. Name the tool whose result in this turn shows it. The phone " +
            "compares that with what it saw: a step that does something needs a change that was read back, a step that looks needs a " +
            "real look. It never changes the goal's number; the records do that.",
        {
            integer("step", "The step's id from the plan", required = true)
            string("tool", "The tool in this turn whose result shows it, for example web_fetch or calendar_add", required = true)
            string("note", "One short sentence for the user on what you did and found, in their language, at most $NOTE characters", required = true)
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val id = runGoal() ?: return failed(ONLY_TURN)
        val goal = goals.store.open().goal(id) ?: return failed("NOT_FOUND: this goal is gone.")
        val step = goal.plan.step(args.reqInt("step")) ?: return failed("NOT_FOUND: the plan has steps ${goal.plan.steps.joinToString { it.id.toString() }}.")
        val note = args.reqStr("note").trim()
        if (note.isEmpty() || note.length > NOTE) return failed("INVALID: note has 1 to $NOTE characters.")
        if (step.who == Who.USER) return failed("NOT_YOURS: the user does this step and marks it on the page; ask with goal_ask.")
        if (step.done) return ToolResult("This step is done already.", Effect.NO_CHANGE)
        val tool = args.reqStr("tool").substringAfterLast("__")
        val all = seen.of(id)
        val looks = step.look || step.every != null
        val fits: (Seen) -> Boolean = { if (looks) it.look else it.change }
        if (all.none { it.tool == tool && fits(it) }) {
            val usable = all.filter(fits).map { it.tool }.distinct().joinToString().ifEmpty { "none" }
            val need = if (looks) "a real look" else "a change that was read back"
            return failed("NO_PROOF: this turn has no $tool result that shows $need. What would count: $usable. If the step cannot be done, say so with goal_ask or a changed plan.")
        }
        goals.stepDone(id, step.id, note)
        return ToolResult("Step ${step.id} is written down.", Effect.CHANGED, verification = Verification.VERIFIED)
    }

    private companion object {
        const val NOTE = 200
    }
}

/** A record and not an approval card: it is still there tomorrow, and full approval cannot answer it. */
private class GoalAskTool(
    private val goals: Goals,
    private val desk: GoalDesk,
) : SimpleTool(
        "goal_ask",
        "assistant",
        Risk.WRITE,
        "In a goal's work turn: ask the user one question that waits on the goal's page until they answer, even for days. Use it for " +
            "everything a plan may not do alone: sending, paying, deleting, booking, choosing. One question can be open per goal. " +
            "Do not wait for the answer in this turn; the next one gets it.",
        {
            string("text", "The question, one sentence in the user's language, at most $TEXT characters", required = true)
            string("why", "What you found that makes you ask, one or two sentences", required = true)
            objectArray("options", "2 to $OPTIONS answers, the safest last", required = true) {
                string("text", "The answer in a few words", required = true)
                string("detail", "What happens then")
                string(
                    "request",
                    "Only if this answer needs an action a goal may not do: the full request that is sent to the chat as the user's own message when they pick it. They see it before they tap",
                )
            }
            string("if_silent", "What you do while there is no answer; it may not send, pay or delete anything", required = true)
            integer("step", "The step that waits for the answer; leave out for the one that is due")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val id = runGoal() ?: return failed(ONLY_TURN)
        val goal = goals.store.open().goal(id) ?: return failed("NOT_FOUND: this goal is gone.")
        if (goal.question != null) return failed("ONE_OPEN: this goal already waits for an answer: ${goal.question.text}")
        val silent = args.short("if_silent", LONG)
        if (!desk.mayAsk()) {
            goals.note(id, silent)
            return failed("NO_QUESTIONS: the user does not want questions now. Go on with what you wrote in if_silent; nothing may be sent, paid or deleted without them.")
        }
        val options =
            args.jsonArray("options")!!.mapIndexed { i, e ->
                val a = Args(e as? JsonObject ?: throw ToolArgumentException("each option is an object"), OPTION)
                QuestionOption(
                    i + 1,
                    a.short("text", TEXT),
                    a.str("detail")?.trim()?.take(LONG).orEmpty(),
                    a.str("request")?.trim()?.takeIf {
                        it.isNotEmpty()
                    }?.also { if (it.length > REQUEST) throw ToolArgumentException("request has at most $REQUEST characters") },
                )
            }
        if (options.size !in 2..OPTIONS) throw ToolArgumentException("options must hold 2 to $OPTIONS answers")
        val step = args.int("step") ?: Wakes.due(goal, goals.today())?.id
        goals.ask(id, args.short("text", TEXT), args.short("why", LONG), options, silent, step)
        return ToolResult("ASKED: the question waits on the goal's page. End this turn or go on with something that does not need the answer.", Effect.CHANGED, verification = Verification.VERIFIED)
    }

    private fun Args.short(
        name: String,
        most: Int,
    ): String = reqStr(name).trim().also { if (it.isEmpty() || it.length > most) throw ToolArgumentException("$name has 1 to $most characters") }

    private companion object {
        const val TEXT = 140
        const val LONG = 240
        const val REQUEST = 400
        const val OPTIONS = 4
        val OPTION = setOf("text", "detail", "request")
    }
}

private class GoalRemindTool(
    private val goals: Goals,
    private val desk: GoalDesk,
) : SimpleTool(
        "goal_remind",
        "assistant",
        Risk.WRITE,
        "In a goal's work turn: set one reminder for the user about this goal. At its time the phone shows the text; you do not run. " +
            "At most $PENDING wait per goal, and they go away with it.",
        {
            string("day", "YYYY-MM-DD, at most $FAR days ahead", required = true)
            string("time", "HH:MM", required = true)
            string("text", "What the user reads, short, in their language, at most $TEXT characters", required = true)
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val id = runGoal() ?: return failed(ONLY_TURN)
        val goal = goals.store.open().goal(id) ?: return failed("NOT_FOUND: this goal is gone.")
        val day = args.day("day", args.reqStr("day"))!!
        val time =
            try {
                LocalTime.parse(args.reqStr("time"))
            } catch (_: DateTimeParseException) {
                throw ToolArgumentException("time must be HH:MM")
            }
        val text = args.reqStr("text").trim()
        if (text.isEmpty() || text.length > TEXT) throw ToolArgumentException("text has 1 to $TEXT characters")
        val at = LocalDateTime.of(day, time)
        if (at <= goals.now() || day > goals.today().plusDays(FAR)) return failed("INVALID: the time must be ahead and within $FAR days; now it is ${goals.now().withSecond(0).withNano(0)}.")
        return when (desk.remind(goal, at, text)) {
            Reminded.SET -> ToolResult("Reminder set for $at.", Effect.CHANGED, verification = Verification.VERIFIED)
            Reminded.FULL -> failed("FULL: $PENDING reminders of this goal wait already.")
            Reminded.FAILED -> failed("The reminder could not be saved.")
        }
    }

    private companion object {
        const val TEXT = 120
        const val FAR = 60L
    }
}

/** Reminders of one goal that may wait at the same time. */
const val PENDING = 3
