package dev.clavent.budget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.GoalPlan
import dev.clavent.budget.MainMoneySnapshot
import dev.clavent.money.Freedom
import dev.clavent.money.MoneyQuestion
import dev.clavent.money.MoneyView
import dev.clavent.money.SlipSort
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt

/** Something the app found by itself and wants a yes for; the only filled panel on these pages. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MoneyAsk(
    title: String,
    text: String?,
    yes: String,
    onYes: () -> Unit,
    no: String,
    onNo: () -> Unit,
    other: Pair<String, () -> Unit>? = null,
) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().padding(top = Space.lg).clip(Radius.lg).background(c.bgLayer2).padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        FlowRow(
            Modifier.padding(top = Space.sm),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            CpButton(yes, onYes)
            other?.let { (label, run) -> CpButton(label, run, primary = false) }
            CpButton(no, onNo, primary = false)
        }
    }
}

/** One question at a time, the pay first: a page that asks four things at once gets no answer. */
@Composable
internal fun MoneyQuestions(
    view: MoneyView,
    look: MoneyLook,
    act: MoneyActions,
) {
    val pay = view.inbox.firstOrNull { it.sort == SlipSort.PAY }
    if (pay != null) {
        MoneyAsk(
            stringResource(R.string.money_ask_came_title),
            stringResource(R.string.money_ask_came_text, pay.bank, look.lira(pay.amount), look.day(pay.day)),
            stringResource(R.string.money_ask_add),
            { act.slip(pay, true) },
            stringResource(R.string.money_ask_not_pay),
            { act.slip(pay, false) },
        )
        return
    }
    when (val q = view.questions.minByOrNull { if (it is MoneyQuestion.PayCame) 0 else 1 }) {
        null -> Unit
        is MoneyQuestion.PayCame -> {
            val sum = view.lastPay
            MoneyAsk(
                stringResource(R.string.money_ask_pay_title),
                sum?.let { stringResource(R.string.money_ask_pay_text, look.lira(it)) },
                if (sum == null) stringResource(R.string.money_ask_pay_write) else stringResource(R.string.money_ask_pay_yes, look.lira(sum)),
                { if (sum == null) act.writePay() else act.answer(q.id, true, sum) },
                stringResource(R.string.money_ask_pay_no),
                { act.answer(q.id, false, null) },
                if (sum == null) null else stringResource(R.string.money_ask_pay_other) to act.writePay,
            )
        }
        is MoneyQuestion.Payday ->
            MoneyAsk(
                stringResource(R.string.money_ask_payday_title, q.day),
                pluralStringResource(R.plurals.money_ask_payday_text, q.months, q.months, look.about(q.amount)),
                stringResource(R.string.money_yes),
                { act.answer(q.id, true, null) },
                stringResource(R.string.money_no),
                { act.answer(q.id, false, null) },
            )
        is MoneyQuestion.FundCode ->
            MoneyAsk(
                stringResource(R.string.money_ask_fund_title, q.name.ifBlank { q.code }),
                stringResource(R.string.money_ask_fund_text, q.code),
                stringResource(R.string.money_yes),
                { act.answer(q.id, true, null) },
                stringResource(R.string.money_no),
                { act.answer(q.id, false, null) },
            )
        is MoneyQuestion.Bank ->
            MoneyAsk(
                stringResource(R.string.money_ask_bank_title, q.name),
                pluralStringResource(R.plurals.money_ask_bank_text, q.count, q.count),
                stringResource(R.string.money_ask_bank_yes),
                { act.answer(q.id, true, null) },
                stringResource(R.string.money_no),
                { act.answer(q.id, false, null) },
            )
    }
}

/** The one thing to do in the bank's app, on its day. */
@Composable
internal fun NextMove(
    view: MoneyView,
    look: MoneyLook,
    act: MoneyActions,
) {
    val move = view.nextMove ?: return
    val code = view.doc.fund?.code ?: return
    val due = move.day <= view.today
    val text =
        when {
            move.amount > 0 && due -> stringResource(R.string.money_move_buy_now, code, look.lira(move.amount))
            due -> stringResource(R.string.money_move_sell_now, code, look.lira(-move.amount))
            move.amount > 0 -> stringResource(R.string.money_move_buy, look.weekday(move.day), code, look.lira(move.amount))
            else -> stringResource(R.string.money_move_sell, look.weekday(move.day), code, look.lira(-move.amount))
        }
    MoneyLine(
        text,
        move.covers.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.money_move_covers, it.joinToString()) },
        action = stringResource(R.string.money_done).takeIf { due },
        onAction = { act.moved(move) },
        last = true,
    )
}

@Composable
internal fun PlanLine(
    view: MoneyView,
    look: MoneyLook,
    act: MoneyActions,
) {
    val plan = view.doc.plan
    MoneySection(stringResource(R.string.money_plan_title)) {
        val open = { act.open(MoneyRoute.PAYDAY) }
        if (plan == null) {
            MoneyLine(
                stringResource(R.string.money_plan_offer),
                stringResource(R.string.money_plan_offer_text),
                action = stringResource(R.string.money_look),
                onAction = open,
                onClick = open,
                last = true,
            )
        } else {
            MoneyLine(
                stringResource(R.string.money_plan_line, look.lira(plan.spend), look.about(plan.saving)),
                stringResource(R.string.money_plan_until, look.day(plan.next)),
                action = stringResource(R.string.money_look),
                onAction = open,
                onClick = open,
                last = true,
            )
        }
    }
}

/** The account and the fund are two pockets of the same money. */
@Composable
internal fun Pockets(
    view: MoneyView,
    look: MoneyLook,
    act: MoneyActions,
) {
    MoneySection(stringResource(R.string.money_pockets_title)) {
        MoneyLine(stringResource(R.string.money_pocket_account), amount = look.lira(view.account))
        val fund = view.doc.fund
        if (fund == null) {
            val prompt = stringResource(R.string.money_fund_prompt)
            MoneyLine(
                stringResource(R.string.money_fund_none),
                stringResource(R.string.money_fund_none_text),
                action = stringResource(R.string.money_fund_tell),
                onAction = { act.ask(prompt) },
                last = view.pool.kept == 0L,
            )
        } else {
            MoneyLine(
                stringResource(R.string.money_pocket_fund, fund.code),
                if (view.gain > 0) stringResource(R.string.money_pocket_gain, look.lira(view.gain)) else stringResource(R.string.money_pocket_tap),
                look.lira(view.inFund),
                stringResource(R.string.money_pocket_write),
                act.fund,
                last = view.pool.kept == 0L,
            )
        }
        if (view.pool.kept > 0) {
            MoneyLine(stringResource(R.string.money_pocket_kept), stringResource(R.string.money_pocket_kept_text), look.lira(view.pool.kept), last = true)
        }
    }
}

/** How much of a month the fund already pays for, and what it would take to pay for all of it. */
@Composable
internal fun FreedomSection(
    view: MoneyView,
    look: MoneyLook,
) {
    val f = view.freedom ?: return
    val number = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
    val sentence =
        when {
            f.days >= FULL -> stringResource(R.string.money_free_full)
            f.days >= 1 -> stringResource(R.string.money_free_days, number.format(f.days))
            view.inFund > 0 -> pluralStringResource(R.plurals.money_free_hours, hours(f), hours(f))
            else -> stringResource(R.string.money_free_none)
        }
    MoneySection(stringResource(R.string.money_free_title), sentence) {
        FreedomDots(f.days)
        MoneyLine(stringResource(R.string.money_free_day), view.habit?.let { stringResource(R.string.money_free_per_day, look.about(it)) }, look.about(f.needed))
        view.freedomAll?.let { MoneyLine(stringResource(R.string.money_free_all), amount = look.about(it.needed)) }
        val pace =
            when (val m = f.months) {
                null -> stringResource(R.string.money_free_never)
                0 -> null
                in 1 until YEAR -> pluralStringResource(R.plurals.money_free_months, m, m)
                else -> pluralStringResource(R.plurals.money_free_years, (m / YEAR.toDouble()).roundToInt(), (m / YEAR.toDouble()).roundToInt())
            }
        val prices =
            when (val real = f.neededReal) {
                null -> null
                Freedom.NEVER -> stringResource(R.string.money_free_prices_never)
                else -> stringResource(R.string.money_free_prices, look.about(real))
            }
        listOfNotNull(pace, prices).takeIf { it.isNotEmpty() }?.let { MoneyNote(it.joinToString(" ")) }
    }
}

private const val FULL = 30
private const val YEAR = 12
private const val DAY_HOURS = 24

private fun hours(f: Freedom) = (f.days * DAY_HOURS).roundToInt()

/** At most three lines: the category that ran away, the payments worth a look, and what the bank sent. */
@Composable
internal fun Noticed(
    view: MoneyView,
    name: @Composable (String) -> String,
    look: MoneyLook,
    act: MoneyActions,
) {
    val past = view.categories.firstOrNull { it.limit != null && it.spent > (it.limit ?: 0) }
    val over = view.categories.filter { it.limit == null && it.over > 0 }.maxByOrNull { it.over }
    val payments = view.found.size + view.raised.size + view.unused.size
    val bank = view.inbox.count { it.sort != SlipSort.PAY }
    if (past == null && over == null && payments == 0 && bank == 0) return
    MoneySection(stringResource(R.string.money_noticed_title)) {
        if (bank > 0) MoneyLine(pluralStringResource(R.plurals.money_noticed_bank, bank, bank), action = stringResource(R.string.money_look), onAction = act.inbox)
        if (past != null) {
            MoneyLine(
                stringResource(R.string.money_noticed_limit, name(past.name), look.lira(past.spent - (past.limit ?: 0))),
                action = stringResource(R.string.money_look),
                onAction = { act.open(MoneyRoute.CATEGORY + past.name) },
            )
        }
        if (over != null) {
            MoneyLine(
                stringResource(R.string.money_noticed_over, name(over.name), look.lira(over.over)),
                action = stringResource(R.string.money_noticed_set),
                onAction = { act.open(MoneyRoute.CATEGORY + over.name) },
            )
        }
        if (payments > 0) {
            MoneyLine(
                pluralStringResource(R.plurals.money_noticed_payments, payments, payments),
                action = stringResource(R.string.money_look),
                onAction = { act.open(MoneyRoute.PAYMENTS) },
            )
        }
    }
}

@Composable
internal fun GoalLines(
    money: MainMoneySnapshot?,
    today: LocalDate,
    look: MoneyLook,
    act: MoneyActions,
) {
    val goals = money?.goals.orEmpty()
    MoneySection(stringResource(R.string.money_goal_title)) {
        goals.forEach { GoalLine(it, money?.pace ?: 0, YearMonth.from(today), look) }
        MoneyLine(
            stringResource(if (goals.isEmpty()) R.string.money_goal_none else R.string.money_goal_more),
            action = stringResource(R.string.money_goal_add),
            onAction = act.addGoal,
            last = true,
        )
    }
}

@Composable
private fun GoalLine(
    plan: GoalPlan,
    pace: Long,
    now: YearMonth,
    look: MoneyLook,
) {
    val c = Cp.colors
    val goal = plan.view.goal
    val eta = plan.eta
    val needed = plan.monthlyNeeded
    val text =
        when {
            plan.view.left == 0L -> stringResource(R.string.money_goal_full)
            needed != null && needed > pace -> stringResource(R.string.money_goal_short, look.about(needed), look.about(pace.coerceAtLeast(0)))
            eta != null -> stringResource(R.string.money_goal_eta, MainMoneyLabels.eta(eta, now))
            else -> stringResource(R.string.money_goal_no_pace)
        }
    Column(Modifier.fillMaxWidth().padding(vertical = Space.sm)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(goal.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
            Text(stringResource(R.string.money_goal_of, look.lira(plan.view.saved), look.lira(goal.target)), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
        }
        Box(Modifier.fillMaxWidth().padding(vertical = Space.sm).height(8.dp).clip(CircleShape).background(c.bgModule).clearAndSetSemantics {}) {
            Box(Modifier.fillMaxWidth(plan.percent.coerceIn(0, 100) / 100f).fillMaxHeight().clip(CircleShape).background(c.success))
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
    }
}
