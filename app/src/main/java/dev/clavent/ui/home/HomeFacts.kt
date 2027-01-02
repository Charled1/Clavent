package dev.clavent.ui.home

import android.content.res.Resources
import dev.clavent.R
import dev.clavent.budget.Money
import dev.clavent.budget.ui.MoneyLook
import dev.clavent.checklist.Checklist
import dev.clavent.futures.Position
import dev.clavent.futures.countOpenReal
import dev.clavent.goals.Goal
import dev.clavent.goals.Reading
import dev.clavent.goals.ui.GoalWords
import dev.clavent.health.HealthToday
import dev.clavent.opportunity.IdeaState
import dev.clavent.opportunity.LookState
import dev.clavent.opportunity.OppDoc
import dev.clavent.social.Post
import dev.clavent.social.postShelves
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.Sport
import dev.clavent.ui.chat.DayFacts
import dev.clavent.ui.chat.DayLine
import dev.clavent.ui.chat.PlusInsert
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** What the stores said about the areas at one moment. */
internal data class AreaReads(
    val day: DayFacts = DayFacts(),
    /** The open account's positions; null while no exchange account is connected. */
    val positions: List<Position>? = null,
    /** Today's sums; null where nothing was recorded today. */
    val waterMl: Double? = null,
    val steps: Double? = null,
    /** Today's games as last read, the followed teams first. */
    val games: List<Game> = emptyList(),
    val sportOn: (Sport) -> Boolean = { false },
    val followed: Set<String> = emptySet(),
    val lists: List<Checklist> = emptyList(),
    val memories: Int = 0,
)

/** One fact under an area's name, from its records only. Null leaves the name alone: nothing is filled in. */
internal class HomeFacts(
    private val res: Resources,
    private val hidden: Boolean,
    private val zone: ZoneId,
    private val clock: (LocalTime) -> String,
) {
    private val locale = res.configuration.locales[0]
    private val turkish = locale.language == "tr"

    private fun first(s: String) = s.replaceFirstChar { it.titlecase(locale) }

    /** What waits for the user first, then what goes out by itself; null with neither. */
    fun social(posts: List<Post>): String? {
        val s = postShelves(posts)
        return when {
            s.yours.isNotEmpty() -> res.getString(R.string.sm_yours, s.yours.size)
            s.planned.isNotEmpty() -> res.getString(R.string.sm_next, s.planned.size)
            else -> null
        }
    }

    fun budget(day: DayFacts): String? {
        if (hidden) return null
        val left = day.budgetLeft?.let { DayLine.budgetPart(it) }?.let { (label, amount) -> res.getString(label, amount) }
        return (left ?: day.mainMoney?.let { res.getString(R.string.mm_day, it + "\u00A0" + Money.unit) })?.let(::first)
    }

    fun futures(positions: List<Position>?): String? {
        if (positions == null) return null
        val open = positions.countOpenReal()
        if (open == 0) return res.getString(R.string.day_futures_none)
        val pnl = futuresPnlLine(positions, locale, { res.getString(R.string.apps_futures_up, it) }, { res.getString(R.string.apps_futures_down, it) })
        return pnl?.takeIf { !hidden } ?: res.getQuantityString(R.plurals.day_positions, open, open)
    }

    fun health(r: AreaReads): String? {
        val glasses = r.waterMl?.let { (it / HealthToday.GLASS_ML).toInt() }?.takeIf { it > 0 }
        val water = glasses?.let { res.getQuantityString(R.plurals.day_water, it, it) }
        val steps = r.steps?.takeIf { it > 0 }?.let { NumberFormat.getIntegerInstance(locale).format(it.toLong()) + " " + res.getString(R.string.health_unit_steps) }
        return water ?: steps ?: r.day.pressure?.let { first(res.getString(R.string.day_health, it)) }
    }

    fun sports(r: AreaReads): String? =
        sportsLiveLine(r.games, r.sportOn) ?: r.games
            .filter { it.state == GameState.PRE && r.sportOn(it.sport) && r.followed.any(it::has) }
            .minByOrNull { it.start }
            ?.let { g ->
                val mine = if (g.home.teamId in r.followed) g.home else g.away
                val at = Instant.ofEpochMilli(g.start).atZone(zone).toLocalTime()
                res.getString(R.string.day_match, mine.name, hourAt(at, clock(at), turkish))
            }

    fun goals(
        goals: List<Goal>,
        readings: Map<String, Reading>,
        today: LocalDate,
    ): String? {
        val words = GoalWords(res, MoneyLook(hidden, locale), today, locale)
        return goals.filter { it.state.open }.firstNotNullOfOrNull { g ->
            words.status(g, readings[g.id]).takeIf { it.isNotBlank() }?.let { res.getString(R.string.day_goal, g.title, it) }
        }
    }

    /** What waits for the user in the opportunity corner; nothing while it is off. */
    fun opportunity(doc: OppDoc): String? {
        val ready = doc.ideas.count { it.state == IdeaState.READY }
        val trial = doc.trial
        return when {
            trial != null -> res.getString(R.string.opp_home_trial, trial.came, trial.plan.needed(trial.views))
            doc.rest -> res.getString(R.string.opp_home_rest)
            ready > 0 -> res.getQuantityString(R.plurals.opp_home_ready, ready, ready)
            doc.looks.any { it.state == LookState.OPEN } -> res.getString(R.string.opp_home_looking)
            doc.on -> res.getString(R.string.opp_home_monday)
            else -> null
        }
    }

    fun tasks(
        work: DayWork,
        set: Int,
    ): String? =
        work.running?.let { res.getString(R.string.day_task_now, it) }
            ?: work.next?.let { (at, name) -> res.getString(R.string.day_task_next, clock(at), name) }
            ?: set.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.day_task_count, it, it) }

    /** The list touched last that still has something open. */
    fun lists(lists: List<Checklist>): String? =
        lists.firstNotNullOfOrNull { l ->
            PlusInsert.openItems(l.content).size.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.day_list_open, it, l.title, it) }
        }

    fun memory(count: Int): String? = count.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.apps_memory_records, it, it) }

    fun unseen(count: Int): String? = count.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.day_unseen, it, it) }
}
