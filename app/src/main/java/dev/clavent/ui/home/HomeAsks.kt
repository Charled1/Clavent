package dev.clavent.ui.home

import android.content.SharedPreferences
import android.content.res.Resources
import dev.clavent.R
import dev.clavent.goals.Goal
import dev.clavent.ui.chat.BackgroundCard
import dev.clavent.ui.mind.MindSaying
import dev.clavent.proactive.R as PR

/** A suggestion as the panel shows it; [id] is the engine's own. */
internal data class AskedSuggestion(
    val id: String,
    val text: String,
    val action: String,
)

/** Everything that could want something from the user now. */
internal class AskSources(
    val waiting: List<BackgroundCard> = emptyList(),
    val goals: List<Goal> = emptyList(),
    val habit: TodayHabitCard? = null,
    /** The reminder's clock when it falls inside an appointment. */
    val overlap: String? = null,
    /** The day the page shows; an overlap put off today may be told again tomorrow. */
    val day: String = "",
    val suggestions: List<AskedSuggestion> = emptyList(),
    val hint: MindSaying? = null,
)

/** The panel's candidates in their order, without the ones the user has put off. */
internal fun homeAsks(
    res: Resources,
    from: AskSources,
    passed: Set<String>,
): List<HomeAsk> {
    val look = res.getString(R.string.day_ask_look)
    val later = res.getString(R.string.day_ask_later)
    val asks = mutableListOf<HomeAsk>()
    from.waiting.sortedByDescending { it.time }.mapTo(asks) { HomeAsk("wait:" + it.id, AskKind.WAITING, it.title, it.body, look, later) }
    for (g in from.goals) {
        val q = g.question?.takeIf { g.state.open } ?: continue
        asks += HomeAsk("goal:" + q.id, AskKind.GOAL, q.text, g.title, res.getString(R.string.goals_ask_look), later)
    }
    from.habit?.let {
        asks +=
            HomeAsk(
                "habit:" + it.cardId,
                AskKind.HABIT,
                it.title,
                it.body,
                res.getString(PR.string.proactive_habit_setup),
                res.getString(PR.string.proactive_habit_not_now),
                res.getString(PR.string.proactive_habit_never),
            )
    }
    from.overlap?.let {
        asks += HomeAsk("overlap:${from.day}:$it", AskKind.OVERLAP, res.getString(R.string.day_ask_overlap, it), null, res.getString(R.string.day_ask_overlap_yes), later)
    }
    from.suggestions.mapTo(asks) { HomeAsk("sugg:" + it.id, AskKind.SUGGESTION, it.text, null, it.action, res.getString(R.string.day_ask_skip)) }
    from.hint?.let { asks += HomeAsk("hint:" + it.id, AskKind.HINT, it.title, it.why, look, later) }
    return asks.filter { it.id !in passed }
}

/** What the user put off on the home page: ids only, the newest [KEEP]. The record itself stays on its own page. */
internal class PassedAsks(private val prefs: SharedPreferences) {
    fun all(): List<String> = prefs.getString(KEY, null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()

    fun add(id: String): List<String> {
        val next = (all() - id + id).takeLast(KEEP)
        prefs.edit().putString(KEY, next.joinToString("\n")).apply()
        return next
    }

    private companion object {
        const val KEY = "home-passed"
        const val KEEP = 50
    }
}
