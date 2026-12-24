package dev.clavent.signal

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted

/** The switches the agent may read and set; which area goes to the model stays with the user. */
interface MindSettings {
    fun enabled(): Boolean

    fun night(): Boolean

    fun setNight(on: Boolean)

    fun dayWakes(): Int

    fun setDayWakes(n: Int)

    fun shares(): Map<Area, Share>

    /** Work turns a day for all goals together (ADR-0106). */
    fun goalTurns(): Int

    fun setGoalTurns(n: Int)

    /** New tools of the agent's own a week, written by night (ADR-0109); 0 is off. */
    fun nightTools(): Int

    fun setNightTools(n: Int)
}

fun mindTools(
    store: MindStore,
    settings: MindSettings,
    words: MindWords,
): List<PhoneTool> = listOf(ProactiveLookTool(store, settings, words), ProactiveSettingsTool(settings))

private class ProactiveLookTool(
    private val store: MindStore,
    private val settings: MindSettings,
    private val words: MindWords,
) : SimpleTool(
        "proactive_look",
        "assistant",
        Risk.READ,
        "What Proaktif sees now, already computed on the phone: today against the user's own normal range, changes that are " +
            "unlikely to be chance, the balance range until the next pay, one link between areas, the current suggestion and how " +
            "past predictions came out. Use it before giving advice about habits, spending or the coming days instead of " +
            "guessing from single records. Areas the user keeps on the phone are only named.",
        {},
    ) {
    override suspend fun run(args: Args): ToolResult {
        if (!settings.enabled()) return ToolResult("OFF: Proaktif is switched off; only the user can turn it on.", Effect.NO_CHANGE)
        val memory = store.open()
        val view = memory.view ?: return ToolResult("Nothing looked at yet; the first look comes within the hour.", Effect.NO_CHANGE)
        val shares = settings.shares()
        val open = shares.filterValues { it == Share.MODEL }.keys
        val lines =
            buildList {
                add("Looked on ${view.day}.")
                for (r in view.ruler.filter { it.area in open }) {
                    val value = r.value?.let { words.amount(it, r.measure) } ?: "nothing written today"
                    val place =
                        when {
                            r.value == null -> ""
                            r.position == null -> " (only ${r.days} days known)"
                            r.outside -> if (r.position > 0) " (above the usual range)" else " (below the usual range)"
                            else -> " (usual)"
                        }
                    add("- ${r.name}: $value$place")
                }
                if (Area.BUDGET in open) {
                    view.outlook?.days?.lastOrNull()?.let {
                        add("Balance on ${it.day}: ${words.amount(it.low, Measure.LIRA)} to ${words.amount(it.high, Measure.LIRA)} (8 of 10 runs).")
                    }
                }
                view.link?.takeIf { it.causeArea in open && it.effectArea in open }?.let { add("Link: ${words.link(it)}") }
                for (f in view.findings.filter { it.area in open }) {
                    val mark = if (f.id == view.top) "Suggestion" else "Finding"
                    add("$mark: ${words.title(f)} ${words.why(f)}".trim())
                }
                val judged = Track(memory.track).judged()
                if (judged.isNotEmpty()) add("Past predictions: ${judged.count { it.hit == true }} of ${judged.size} held.")
            }
        val closed = shares.filterValues { it == Share.PHONE }.keys
        val note = if (closed.isEmpty()) "" else "\nKept on the phone by the user: ${closed.joinToString { it.setting }}."
        return ToolResult(untrusted("proactive", lines.joinToString("\n")) + note, Effect.NO_CHANGE)
    }
}

private class ProactiveSettingsTool(
    private val settings: MindSettings,
) : SimpleTool(
        "proactive_settings",
        "assistant",
        Risk.WRITE,
        "Read or change when Proaktif may think with the model: once a night on the charger, and at most day_wakes times " +
            "by day; how many tools of your own you may write by night; and lower how many work turns a day the goals may take. Without arguments it only reads. Which data is read or sent is the user's choice on the settings page.",
        {
            boolean("night", "true or false for the night run; leave out to keep it")
            integer("day_wakes", "0 to ${MindWake.MAX_DAY_LIMIT}; leave out to keep it")
            integer("night_tools", "0 to 3 new tools of your own a week, written by night for jobs that failed twice (own_tool_list); 0 is off. Leave out to keep it")
            integer("goal_turns", "Fewer work turns a day for all goals together than now; only the user can allow more. Leave out to keep it")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val night = args.bool("night")
        val wakes = args.int("day_wakes")
        if (wakes != null && wakes !in 0..MindWake.MAX_DAY_LIMIT) {
            return ToolResult("INVALID: day_wakes must be 0 to ${MindWake.MAX_DAY_LIMIT}.", Effect.FAILED)
        }
        val tools = args.int("night_tools")
        if (tools != null && tools !in 0..MAX_NIGHT_TOOLS) return ToolResult("INVALID: night_tools must be 0 to $MAX_NIGHT_TOOLS.", Effect.FAILED)
        val turns = args.int("goal_turns")
        if (turns != null && turns !in 0..settings.goalTurns()) {
            return ToolResult("REFUSED: goal_turns can only go down from ${settings.goalTurns()}; the user raises it in Settings, Hedefler.", Effect.FAILED)
        }
        val before = state()
        turns?.let(settings::setGoalTurns)
        night?.let(settings::setNight)
        wakes?.let(settings::setDayWakes)
        tools?.let(settings::setNightTools)
        val after = state()
        val shares = settings.shares().entries.joinToString { "${it.key.setting}=${it.value.name.lowercase()}" }
        return ToolResult(
            "Proaktif ${if (settings.enabled()) "on" else "off"}, night run ${if (settings.night()) "on" else "off"}, " +
                "at most ${settings.dayWakes()} day wakes, at most ${settings.goalTurns()} goal turns a day, " +
                "at most ${settings.nightTools()} new tools of your own a week. Data (set by the user): $shares.",
            if (before == after) Effect.NO_CHANGE else Effect.CHANGED,
        )
    }

    private fun state() = listOf(settings.night(), settings.dayWakes(), settings.goalTurns(), settings.nightTools())

    private companion object {
        const val MAX_NIGHT_TOOLS = 3
    }
}
