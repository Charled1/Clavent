package dev.clavent.goals.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.goals.Goal
import dev.clavent.goals.MeterKind
import dev.clavent.goals.Reading
import dev.clavent.goals.Smaller
import dev.clavent.goals.StopReason
import dev.clavent.goals.Stops
import dev.clavent.goals.TurnState
import dev.clavent.goals.Who
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline

/** The agent stopped: why, what it tried and what it does not know. What happens next is the user's choice. */
@Composable
internal fun StoppedPart(
    goal: Goal,
    r: Reading?,
    ui: GoalsUi,
    act: GoalActions,
) {
    val why =
        when (goal.stop) {
            StopReason.EMPTY_TURNS -> pluralStringResource(R.plurals.goals_stop_empty, Stops.EMPTY, Stops.EMPTY)
            StopReason.PLAN_CHANGES -> pluralStringResource(R.plurals.goals_stop_plans, Stops.CHANGES, Stops.CHANGES)
            StopReason.OUT_OF_TIME -> stringResource(R.string.goals_stop_time)
            null -> ""
        }
    if (why.isNotEmpty()) MoneyText(why, Modifier.padding(top = Space.md))
    MoneySection(stringResource(R.string.goals_tried)) {
        val mine = goal.plan.steps.filter { it.who == Who.AGENT }
        mine.forEachIndexed { i, s ->
            val last = s.doneOn?.let { ui.words.look.day(it) }
            val how =
                when {
                    last == null -> stringResource(R.string.goals_tried_never)
                    s.every == null -> stringResource(R.string.goals_step_done, last)
                    else -> pluralStringResource(R.plurals.goals_tried_times, s.times, s.times, last)
                }
            MoneyLine(s.text, how, last = i == mine.lastIndex)
        }
        val turns = ui.turns.filter { it.goal == goal.id && it.state != TurnState.OPEN }
        if (mine.isEmpty() && turns.isEmpty()) MoneyText(stringResource(R.string.goals_tried_none))
        if (turns.isNotEmpty()) MoneyNote(pluralStringResource(R.plurals.goals_tried_turns, turns.size, turns.size))
        if (goal.meter.kind == MeterKind.DAYS_PER_WEEK && !ui.numbers) MoneyNote(stringResource(R.string.goals_stop_health))
    }
    MoneySection(stringResource(R.string.goals_what_now)) {
        val to = Stops.smaller(goal, r, ui.today)
        val (title, text) = smaller(to, ui)
        Choice(title, text) { act.restart(goal, to, title) }
        Choice(stringResource(R.string.goals_watch), stringResource(R.string.goals_watch_text)) { act.watch(goal.id) }
        Choice(stringResource(R.string.goals_drop), stringResource(R.string.goals_drop_text)) { act.drop(goal.id) }
    }
}

@Composable
private fun smaller(
    to: Smaller,
    ui: GoalsUi,
): Pair<String, String> =
    when (to) {
        is Smaller.Days -> pluralStringResource(R.plurals.goals_less_days, to.perWeek, to.perWeek) to stringResource(R.string.goals_less_days_text)
        is Smaller.Target -> stringResource(R.string.goals_less_target, ui.words.look.lira(to.amount)) to stringResource(R.string.goals_less_target_text)
        is Smaller.Later -> stringResource(R.string.goals_less_later, ui.words.look.day(to.due)) to stringResource(R.string.goals_less_plan_text)
        Smaller.Plan -> stringResource(R.string.goals_less_plan) to stringResource(R.string.goals_less_plan_text)
    }

@Composable
private fun Choice(
    title: String,
    text: String,
    onPick: () -> Unit,
) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.xs).clip(Radius.lg).background(c.bgLayer2).hairline(Radius.lg, c.border)
            .clickable(role = Role.Button, onClick = onPick).heightIn(min = Space.touch).padding(Space.lg),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
    }
}
