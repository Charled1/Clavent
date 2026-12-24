package dev.clavent.proactive

/**
 * Habit-proposal wording from string resources; [res] resolves an id with its arguments (Context.getString),
 * [pluralRes] a plurals id for a count (Context.getQuantityString). Kept apart from [ProactiveText] so each
 * class stays under the function budget.
 */
class HabitText(
    private val res: (Int, List<Any>) -> String,
    private val pluralRes: (Int, Int) -> String,
) {
    private fun s(
        id: Int,
        vararg args: Any,
    ) = res(id, args.toList())

    /** A habit proposal's card title; [shown] is the app label for app patterns, the tool name or sample otherwise. */
    fun title(
        p: HabitProposal,
        shown: String,
    ): String =
        when (p.kind) {
            HabitKind.APP_OPEN -> s(R.string.proactive_title_habit_app, shown, p.time)
            HabitKind.CHAT_REQUEST -> s(R.string.proactive_title_habit_chat, p.time)
            HabitKind.TOOL_RUN -> s(R.string.proactive_title_habit_tool, p.subject, p.time)
        }

    /** The proposal's detail line: what repeats, how often (plural), inside the detector window. */
    fun body(
        p: HabitProposal,
        shown: String,
    ): String {
        val times = pluralRes(R.plurals.proactive_habit_times, p.occurrences)
        return when (p.kind) {
            HabitKind.APP_OPEN -> s(R.string.proactive_body_habit_app, shown, times)
            HabitKind.CHAT_REQUEST -> s(R.string.proactive_body_habit_chat, p.sample, times)
            HabitKind.TOOL_RUN -> s(R.string.proactive_body_habit_tool, p.subject, times)
        }
    }

    /** The proposed task's name in the editor the user opens from "Kur"; nothing is created by the card itself. */
    fun taskName(
        p: HabitProposal,
        shown: String,
    ): String =
        when (p.kind) {
            HabitKind.APP_OPEN -> s(R.string.proactive_habit_task_name_app, shown)
            HabitKind.CHAT_REQUEST -> s(R.string.proactive_habit_task_name_chat, p.sample.take(TASK_NAME_CHARS))
            HabitKind.TOOL_RUN -> s(R.string.proactive_habit_task_name_tool, p.subject)
        }

    /** The proposed task's prompt: the repeated request itself, or a short instruction built from the pattern. */
    fun taskPrompt(
        p: HabitProposal,
        shown: String,
    ): String =
        when (p.kind) {
            HabitKind.APP_OPEN -> s(R.string.proactive_habit_task_prompt_app, shown)
            HabitKind.CHAT_REQUEST -> p.sample
            HabitKind.TOOL_RUN -> s(R.string.proactive_habit_task_prompt_tool, p.subject)
        }

    private companion object {
        const val TASK_NAME_CHARS = 40
    }
}
