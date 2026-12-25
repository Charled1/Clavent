package dev.clavent.budget.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.GoalPlan
import dev.clavent.budget.MainMoneySnapshot
import dev.clavent.money.MoneyView
import dev.clavent.money.PaydayPlan
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpSlider
import dev.clavent.ui.theme.Space
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.ceil

/** "Ne kadar harcarsan ne kadar kalır": one slider, and everything else follows it. */
@Composable
internal fun PaydayPage(
    view: MoneyView,
    goals: MainMoneySnapshot?,
    look: MoneyLook,
    act: MoneyActions,
    onBack: () -> Unit,
) {
    MoneyPage(stringResource(R.string.money_plan_title), onBack) {
        val most = (view.free / MoneyLook.LIRA).toInt()
        val step = stepOf(most)
        if (most < step) {
            MoneyHeadline(stringResource(R.string.money_plan_empty))
            MoneyText(stringResource(R.string.money_plan_empty_text))
            return@MoneyPage
        }
        val end = most / step * step
        var lira by rememberSaveable { mutableStateOf(((view.doc.plan?.spend ?: view.plan().spend) / MoneyLook.LIRA).toInt() / step * step) }
        val spend = lira.coerceIn(0, end)
        val plan = remember(view, spend) { view.plan(spend * MoneyLook.LIRA) }
        val days = ChronoUnit.DAYS.between(plan.start, plan.next).coerceAtLeast(1)
        MoneyHeadline(stringResource(R.string.money_plan_head, look.lira(plan.spend), look.about(plan.saving)))
        MoneyText(meaning(plan, days, goals, view, look))
        MoneyChoice(stringResource(R.string.money_plan_choose, look.day(plan.next)), look.lira(plan.spend))
        CpSlider(spend, 0..end, step) { lira = it }
        MoneyText(habitText(plan, days, view, look))
        MoneySection(stringResource(R.string.money_plan_where)) {
            PlanChart(plan, look, stringResource(if (view.cycle.payday != null) R.string.money_pay_word else R.string.money_month_end_word))
        }
        Moves(plan, view, look, act)
        val confirmed = view.doc.plan
        Row(Modifier.padding(top = Space.xl), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpButton(
                stringResource(if (confirmed == null) R.string.money_plan_set else R.string.money_plan_update),
                { act.confirmPlan(plan.spend) },
                enabled = !view.cycle.late && confirmed?.spend != plan.spend,
            )
            if (confirmed != null) CpButton(stringResource(R.string.money_plan_drop), act.dropPlan, primary = false)
        }
        if (view.cycle.late) MoneyNote(stringResource(R.string.money_plan_late))
    }
}

private const val MONTHS = 12
private const val WHOLE = 25L
private const val TIGHT = 0.85
private const val LOOSE = 1.15
private const val THOUSAND = 100_000L

@Composable
private fun meaning(
    plan: PaydayPlan,
    days: Long,
    goals: MainMoneySnapshot?,
    view: MoneyView,
    look: MoneyLook,
): String {
    // Half a stretch says nothing about a year.
    val year = if (days >= WHOLE && plan.saving > 0) stringResource(R.string.money_plan_year, look.about(plan.saving * MONTHS / THOUSAND * THOUSAND)) else null
    val goal: GoalPlan? = goals?.goals?.firstOrNull { it.view.left > 0 }
    val goalWhen =
        if (days < WHOLE || goal == null || plan.saving <= 0) {
            null
        } else {
            val months = ceil(goal.view.left.toDouble() / plan.saving).toLong()
            val now = YearMonth.from(view.today)
            stringResource(R.string.money_plan_goal, goal.view.goal.name, MainMoneyLabels.eta(now.plusMonths(months), now))
        }
    val dues = stringResource(R.string.money_plan_dues, look.lira(plan.dues.sumOf { it.amount })).takeIf { plan.dues.isNotEmpty() }
    return listOfNotNull(year, goalWhen, dues).ifEmpty { listOf(stringResource(R.string.money_plan_until, look.day(plan.next))) }.joinToString(" ")
}

@Composable
private fun habitText(
    plan: PaydayPlan,
    days: Long,
    view: MoneyView,
    look: MoneyLook,
): String {
    val day = stringResource(R.string.money_plan_day, look.about(plan.perDay))
    val usual = view.habit?.times(days)
    val against =
        when {
            usual == null || usual == 0L -> null
            plan.spend < usual * TIGHT -> stringResource(R.string.money_plan_tight, look.about(usual))
            plan.spend > usual * LOOSE -> stringResource(R.string.money_plan_loose, look.about(usual))
            else -> stringResource(R.string.money_plan_usual)
        }
    val gain = plan.gain.takeIf { it > 0 }?.let { stringResource(R.string.money_plan_gain, look.about(it)) }
    return listOfNotNull(day, against, gain).joinToString(" ")
}

/** What is left for the user's own hands in the bank's app. */
@Composable
private fun Moves(
    plan: PaydayPlan,
    view: MoneyView,
    look: MoneyLook,
    act: MoneyActions,
) {
    val saved = view.doc.plan?.takeIf { it.spend == plan.spend }
    val moves = saved?.moves ?: plan.moves
    val prompt = stringResource(R.string.money_fund_prompt)
    MoneySection(stringResource(R.string.money_plan_moves)) {
        if (view.doc.fund == null) {
            MoneyText(stringResource(R.string.money_plan_no_fund))
            MoneyGo(stringResource(R.string.money_fund_tell), Modifier) { act.ask(prompt) }
            return@MoneySection
        }
        if (moves.isEmpty()) {
            MoneyText(stringResource(R.string.money_plan_no_moves))
            return@MoneySection
        }
        moves.forEachIndexed { i, m ->
            val done = saved != null && m.day in saved.done
            val covers = m.covers.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.money_move_covers, it.joinToString()) }
            MoneyLine(
                stringResource(if (m.amount > 0) R.string.money_plan_buy else R.string.money_plan_sell, look.weekday(m.day)),
                if (done) stringResource(R.string.money_plan_done) else covers,
                look.lira(Math.abs(m.amount)),
                stringResource(R.string.money_done).takeIf { saved != null && !done && m.day <= view.today },
                { act.moved(m) },
                last = i == moves.lastIndex,
            )
        }
        MoneyNote(stringResource(R.string.money_plan_hands))
    }
}
