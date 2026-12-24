package dev.clavent.goals.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyPage
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.goals.Goal
import dev.clavent.goals.GoalState
import dev.clavent.goals.MeterKind
import dev.clavent.goals.Reading
import dev.clavent.goals.Step
import dev.clavent.goals.Who
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Space
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One goal: what the records say, the plan and what was done about it. */
@Composable
internal fun GoalPage(
    goal: Goal,
    ui: GoalsUi,
    act: GoalActions,
) {
    val r = ui.readings[goal.id]
    MoneyPage(goal.title, act.back) {
        goal.question?.takeIf { goal.state.open }?.let { q ->
            MoneyLine(q.text, stringResource(R.string.goals_ask_line), action = stringResource(R.string.goals_ask_look), onAction = { act.ask(goal.id) }, onClick = { act.ask(goal.id) })
        }
        MoneyHeadline(ui.words.headline(goal, r))
        val sentence = ui.words.sentence(goal, r)
        if (sentence.isNotEmpty()) MoneyText(sentence)
        if (r != null) Picture(goal, r, ui)
        if (goal.meter.kind == MeterKind.USER_WORD && goal.state.open) AskWord(goal, ui.today, act)
        goal.wish?.takeIf { goal.state.open }?.let { WishCard(it, ui.words, ui.today) { yes -> act.answerWish(goal, yes) } }
        if (goal.state == GoalState.STOPPED) {
            StoppedPart(goal, r, ui, act)
        } else {
            PlanSection(goal, ui, act)
        }
        LogSection(goal, ui)
        if (goal.state.open && goal.state != GoalState.STOPPED) Ending(goal, act)
    }
}

@Composable
private fun Picture(
    goal: Goal,
    r: Reading,
    ui: GoalsUi,
) {
    val zone = ZoneId.systemDefault()
    val worked = goal.log.map { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }.distinct()
    if (r.days.isNotEmpty()) {
        DayGrid(r.days, ui.words.sentence(goal, r), Modifier.padding(top = Space.lg))
        MoneyNote(stringResource(R.string.goals_grid_key))
    } else {
        GoalChart(goal, r, ui.words, worked, ui.today)
        if (worked.isNotEmpty()) MoneyNote(stringResource(R.string.goals_chart_ticks))
    }
}

/** Nothing else on the phone can answer this one. What the user says is kept, and shown, as what the user said. */
@Composable
private fun AskWord(
    goal: Goal,
    today: LocalDate,
    act: GoalActions,
) {
    val said = goal.said.firstOrNull { it.day == today }
    MoneySection(stringResource(R.string.goals_word_title), stringResource(R.string.goals_word_text)) {
        Row(Modifier.padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            CpButton(stringResource(R.string.goals_word_yes), { act.say(goal.id, true) }, primary = said?.yes == true)
            CpButton(stringResource(R.string.goals_word_no), { act.say(goal.id, false) }, primary = said?.yes == false)
        }
    }
}

@Composable
private fun PlanSection(
    goal: Goal,
    ui: GoalsUi,
    act: GoalActions,
) {
    if (goal.plan.steps.isEmpty()) return
    val on = goal.plan.approvedOn?.let { ui.words.look.day(it) }
    val head = on?.let { stringResource(R.string.goals_plan_version, goal.plan.version, it) }
    MoneySection(stringResource(R.string.goals_plan), head) {
        goal.plan.steps.forEach { s -> StepRow(s, goal, ui, act) }
    }
}

@Composable
private fun StepRow(
    step: Step,
    goal: Goal,
    ui: GoalsUi,
    act: GoalActions,
) {
    val c = Cp.colors
    val late = step.overdue(ui.today)
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        val (icon, tint) =
            when {
                step.done -> CpIcons.Check to c.success
                late -> CpIcons.Warning to c.warn
                step.every != null -> CpIcons.Refresh to c.accentText
                else -> CpIcons.Clock to c.labelTertiary
            }
        Icon(icon, null, Modifier.padding(top = 2.dp).size(20.dp), tint = tint)
        Column(Modifier.weight(1f)) {
            Text(step.text, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
            Text(stepDetail(step, ui, late), style = MaterialTheme.typography.bodySmall, color = if (late) c.warn else c.labelTertiary)
        }
        if (step.who == Who.USER && goal.state.open) {
            MoneyGo(stringResource(if (step.done) R.string.goals_step_undo else R.string.goals_step_do)) { act.didStep(goal.id, step.id, !step.done) }
        }
    }
}

@Composable
private fun stepDetail(
    s: Step,
    ui: GoalsUi,
    late: Boolean,
): String {
    val look = ui.words.look
    val done = s.doneOn?.let { look.day(it) }
    val day = s.day?.let { look.day(it) }
    val every = s.every
    return when {
        s.done && s.byWord -> stringResource(R.string.goals_step_said, done.orEmpty())
        s.done -> stringResource(R.string.goals_step_done, done.orEmpty())
        every != null -> {
            val often = pluralStringResource(R.plurals.goals_step_every, every, every)
            if (done == null) often else stringResource(R.string.goals_step_every_last, often, done)
        }
        late -> stringResource(R.string.goals_step_late, day.orEmpty())
        day != null -> stringResource(if (s.who == Who.AGENT) R.string.goals_step_mine else R.string.goals_step_yours, day)
        else -> stringResource(if (s.who == Who.AGENT) R.string.goals_step_mine_open else R.string.goals_step_yours_open)
    }
}

@Composable
private fun LogSection(
    goal: Goal,
    ui: GoalsUi,
) {
    if (goal.log.isEmpty()) return
    var all by rememberSaveable(goal.id) { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()
    val today = stringResource(R.string.money_today)
    val yesterday = stringResource(R.string.goals_yesterday)
    MoneySection(stringResource(R.string.goals_log)) {
        val lines = goal.log.asReversed()
        for (l in if (all) lines else lines.take(SHOWN)) {
            val day = Instant.ofEpochMilli(l.at).atZone(zone).toLocalDate()
            val at =
                when (day) {
                    ui.today -> today
                    ui.today.minusDays(1) -> yesterday
                    else -> ui.words.look.short(day)
                }
            LogRow(at, l)
        }
        val month = ui.turns.filter { it.goal == goal.id && Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate().withDayOfMonth(1) == ui.today.withDayOfMonth(1) }
        if (month.isNotEmpty()) {
            val minutes = ((month.sumOf { it.seconds } + HALF) / MINUTE).coerceAtLeast(1)
            MoneyNote(pluralStringResource(R.plurals.goals_month_turns, month.size, month.size) + " " + pluralStringResource(R.plurals.goals_month_minutes, minutes, minutes))
        }
        if (lines.size > SHOWN) MoneyGo(stringResource(if (all) R.string.goals_log_less else R.string.goals_log_all), Modifier) { all = !all }
    }
}

private const val SHOWN = 4
private const val MINUTE = 60
private const val HALF = 30

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Ending(
    goal: Goal,
    act: GoalActions,
) {
    var sure by rememberSaveable(goal.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = Space.xxl), horizontalAlignment = Alignment.Start) {
        if (sure) {
            MoneyText(stringResource(R.string.goals_drop_sure))
            FlowRow(Modifier.padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                CpButton(stringResource(R.string.goals_drop), { act.drop(goal.id) }, danger = true)
                CpButton(stringResource(R.string.goals_keep), { sure = false }, primary = false)
            }
            return@Column
        }
        val change = LocalContext.current.getString(R.string.goals_change_text, goal.title)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpButton(stringResource(R.string.goals_change), { act.write(change) }, primary = false)
            when (goal.state) {
                GoalState.PAUSED -> CpButton(stringResource(R.string.goals_resume), { act.resume(goal.id) }, primary = false)
                GoalState.ACTIVE, GoalState.QUEUED -> CpButton(stringResource(R.string.goals_pause), { act.pause(goal.id) }, primary = false)
                else -> Unit
            }
            // Only where no record can show the end; a goal with a number ends by its number.
            if (goal.meter.kind in setOf(MeterKind.CALENDAR, MeterKind.SPORTS, MeterKind.USER_WORD)) {
                CpButton(stringResource(R.string.goals_finish), { act.finish(goal.id) }, primary = false)
            }
            CpButton(stringResource(R.string.goals_drop), { sure = true }, primary = false, danger = true)
        }
    }
}
