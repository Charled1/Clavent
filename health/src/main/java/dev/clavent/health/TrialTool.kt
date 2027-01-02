package dev.clavent.health

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import java.time.LocalTime

fun trialTools(
    desk: TrialDesk,
    prefs: HealthPrefs,
    /** The reminders follow a change at once. */
    onChange: () -> Unit,
): List<PhoneTool> = listOf(TrialTool(desk, prefs, onChange))

/** The agent drafts and may end; starting is a tap of the user's on the screen, and no result leaves the phone this way. */
private class TrialTool(
    private val desk: TrialDesk,
    private val prefs: HealthPrefs,
    private val onChange: () -> Unit,
) : SimpleTool(
        "health_trial",
        "health",
        Risk.WRITE,
        "A small trial on the user alone: some weeks with one changed habit, some as before, in an order the phone draws by coin, " +
            "then the phone itself compares. action: \"status\"; \"propose\" writes a draft (topic, value, weeks, measure, evening) " +
            "that waits on Health > What I noticed for the user to start with their own tap; \"withdraw\" takes the draft back; " +
            "\"stop\" ends the running one, only when the user wants it. Topics: bedtime (value \"23:30\"), evening_walk (minutes), " +
            "water (ml a day), coffee (no coffee after \"14:00\"). Nothing else can be tried: never a medicine, a dose, a supplement, " +
            "salt, fasting or something a doctor ordered; tell the user to ask their doctor instead. A running trial cannot be " +
            "changed, only ended. Never guess an interim result.",
        {
            string("action", "What to do", required = true, enum = ACTIONS)
            string("topic", "What changes", enum = TrialTopic.entries.map { it.key })
            string("value", "For bedtime and coffee a time like \"23:30\", for evening_walk minutes, for water ml; default the usual one")
            integer("weeks", "2, 4 or 8; default 4. Two weeks only show very large differences")
            string("measure", "What is compared; default blood_pressure (upper-arm cuff only)", enum = TrialOutcome.entries.map { it.metric.key })
            boolean("evening", "Blood pressure of the evening instead of the morning")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        return when (args.reqStr("action")) {
            "status" -> ToolResult(status(), Effect.NO_CHANGE)
            "propose" -> propose(args)
            "withdraw" -> {
                if (desk.state().memory.draft == null) return ToolResult("There is no draft. " + status(), Effect.NO_CHANGE)
                desk.drop()
                changed("The draft is gone. ")
            }
            "stop" -> {
                if (desk.running() == null) return ToolResult("No trial is running. " + status(), Effect.NO_CHANGE)
                desk.stop()
                changed("The trial is ended without a result; its measurements stay. ")
            }
            else -> failed("action must be one of ${ACTIONS.joinToString()}")
        }
    }

    private suspend fun propose(args: Args): ToolResult {
        val topic =
            TrialTopic.entries.firstOrNull { it.key == args.str("topic")?.trim() }
                ?: return failed("topic must be one of ${TrialTopic.entries.joinToString { it.key }}. Anything else, medicines above all, cannot be tried here")
        val value = args.str("value")?.trim()?.takeIf { it.isNotEmpty() }?.let { read(topic, it) } ?: topic.usual.takeIf { args.str("value").isNullOrBlank() }
        if (value == null || value !in topic.choices) return failed("value for ${topic.key} must be one of ${topic.choices.joinToString { said(topic, it) }}")
        val outcome = args.str("measure")?.let { key -> TrialOutcome.entries.firstOrNull { it.metric.key == key.trim() } ?: return failed("measure is not one of the list") } ?: TrialOutcome.PRESSURE
        if (!prefs.tracked(outcome.metric)) return ToolResult("NOT_TRACKED: the user does not track ${outcome.metric.key}.", Effect.FAILED)
        val setup = TrialSetup(topic, value, args.int("weeks") ?: 4, outcome, args.bool("evening") == true)
        if (!desk.draft(setup, byAgent = true)) return failed("weeks must be 2, 4 or 8, and evening goes only with blood_pressure")
        val wait = if (desk.running() != null) " It can start when the running one is over." else ""
        return changed("The draft waits on Health > What I noticed; only the user can start it.$wait ")
    }

    /** "23:30" or "30"; null when it is neither. */
    private fun read(
        topic: TrialTopic,
        text: String,
    ): Int? = if (topic.clock) runCatching { LocalTime.parse(text).toSecondOfDay() / 60 }.getOrNull() else text.filter { it.isDigit() }.toIntOrNull()

    private fun said(
        topic: TrialTopic,
        value: Int,
    ) = if (topic.clock) "%02d:%02d".format(java.util.Locale.ROOT, value / 60, value % 60) else "$value"

    private fun failed(why: String) = ToolResult("Nothing changed: $why.", Effect.FAILED)

    private suspend fun changed(text: String): ToolResult {
        onChange()
        return ToolResult(text + status(), Effect.CHANGED)
    }

    private fun words(s: TrialSetup) =
        "${s.topic.key} ${said(s.topic, s.value)}, ${s.weeks} weeks, looking at " +
            (
                if (s.outcome != TrialOutcome.PRESSURE) {
                    ""
                } else if (s.evening) {
                    "evening "
                } else {
                    "morning "
                }
            ) + s.outcome.metric.key

    private suspend fun status(): String {
        val s = desk.state()
        val now =
            s.running?.let {
                    v ->
                "Running: ${words(v.trial.setup)}; " + (v.day?.let { "day $it of ${v.trial.days}" } ?: "resting") + ", over on ${v.trial.lastMeasured}. No interim result exists."
            }
        val draft = s.memory.draft?.let { "Draft waiting for the user: ${words(it)}." }
        val last =
            s.past.firstOrNull()?.trial?.let { t ->
                "Last one: ${words(t.setup)}, " +
                    when (t.end) {
                        TrialEnd.DANGER -> "ended by a dangerous reading."
                        TrialEnd.STOPPED -> "stopped by the user."
                        null -> "finished; the result is on Health > What I noticed."
                    }
            }
        return listOfNotNull(now, draft, last).ifEmpty { listOf("No trial yet.") }.joinToString(" ")
    }

    private companion object {
        val ACTIONS = listOf("status", "propose", "withdraw", "stop")
    }
}
