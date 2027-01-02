package dev.clavent.budget.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.Due
import dev.clavent.budget.MainMoneySnapshot
import dev.clavent.budget.Money
import dev.clavent.budget.db.CategoryRow
import dev.clavent.country.Home
import dev.clavent.money.CycleOutlook
import dev.clavent.money.FoundPayment
import dev.clavent.money.MoneyView
import dev.clavent.money.Outlooks
import dev.clavent.money.PlanMove
import dev.clavent.money.RaisedPayment
import dev.clavent.money.Slip
import dev.clavent.money.Trial
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSlider
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The pages behind the budget tabs, kept as text so they survive a rotation. */
internal object MoneyRoute {
    const val PAYDAY = "payday"
    const val DECISION = "decision"
    const val PAYMENTS = "payments"
    const val CATEGORY = "category:"
}

/** What a tap on the money pages does; every write runs off the main thread in the screen. */
internal class MoneyActions(
    val open: (String) -> Unit,
    val answer: (id: String, yes: Boolean, amount: Long?) -> Unit,
    val refuse: (String) -> Unit,
    val slip: (Slip, take: Boolean) -> Unit,
    /** The pay came, but another amount: the entry sheet asks for it. */
    val writePay: () -> Unit,
    val moved: (PlanMove) -> Unit,
    val paid: (Due) -> Unit,
    val keep: (FoundPayment) -> Unit,
    val raise: (RaisedPayment) -> Unit,
    val limit: (category: String, amount: Long?) -> Unit,
    val confirmPlan: (spend: Long) -> Unit,
    val dropPlan: () -> Unit,
    val fund: () -> Unit,
    val addGoal: () -> Unit,
    val editPayments: () -> Unit,
    val inbox: () -> Unit,
    val ask: (prompt: String) -> Unit,
)

/**
 * The user's own account at a glance: what is there, what today still has, what comes next and where it went. The agents
 * keep it; everything to think over (what if, the plan, the fund, the goals) waits folded below.
 */
@Composable
internal fun CycleTab(
    view: MoneyView,
    goals: MainMoneySnapshot?,
    categories: List<CategoryRow>,
    look: MoneyLook,
    act: MoneyActions,
    pending: @Composable () -> Unit,
) {
    val name: @Composable (String) -> String = { categoryLabel(it, categories) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xl)) {
        if (!view.pool.known) {
            MoneyHeadline(stringResource(R.string.money_empty_title))
            MoneyText(stringResource(R.string.money_empty_text))
            MoneyQuestions(view, look, act)
            return@Column
        }
        val now = remember(view) { view.outlook() }
        Account(view, look)
        MoneyHeadline(headline(view, now, look))
        MoneyText(underline(view, now, look))
        MoneyQuestions(view, look, act)
        pending()
        NextMove(view, look, act)
        Coming(view, look, act)
        val spent = view.categories.filter { it.spent > 0 }.take(TOP)
        if (spent.isNotEmpty()) {
            MoneySection(
                stringResource(R.string.money_where_title),
                stringResource(R.string.money_where_text).takeIf { spent.any { (it.usual ?: 0) > 0 } },
            ) { CategoryBars(spent, name, look) { act.open(MoneyRoute.CATEGORY + it) } }
        }
        Noticed(view, name, look, act)
        Column(Modifier.padding(top = Space.xxl)) {
            Fold(stringResource(R.string.money_fold_if)) { WhatIf(view, now, name, look, act) }
            Fold(stringResource(R.string.money_fold_plan)) {
                PlanLine(view, look, act)
                Pockets(view, look, act)
                FreedomSection(view, look)
            }
            Fold(stringResource(R.string.money_fold_goals)) { GoalLines(goals, view.today, look, act) }
        }
    }
}

/** What stands in the account, without what is in the fund. */
@Composable
private fun Account(
    view: MoneyView,
    look: MoneyLook,
) {
    val c = Cp.colors
    Column(Modifier.fillMaxWidth().padding(top = Space.sm).clip(Radius.lg).background(c.bgLayer2).padding(Space.lg)) {
        Text(stringResource(R.string.area_card_money), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        Text(look.lira(view.account), style = MaterialTheme.typography.headlineLarge, color = c.labelPrimary)
        if (view.inFund > 0) Text(stringResource(R.string.money_account_fund, look.lira(view.inFund)), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
    }
}

/** A part to think over: closed until it is wanted, and as it was left when the page is turned. */
@Composable
internal fun Fold(
    title: String,
    start: Boolean = false,
    content: @Composable () -> Unit,
) {
    val c = Cp.colors
    var open by rememberSaveable(title) { mutableStateOf(start) }
    val state = stringResource(if (open) R.string.fold_open else R.string.fold_closed)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.semantics { stateDescription = state }.heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        Icon(CpIcons.ChevronRight, null, Modifier.size(20.dp).rotate(if (open) 90f else 0f), tint = c.labelSecondary)
    }
    if (open) Column(Modifier.padding(bottom = Space.lg)) { content() }
    HorizontalDivider(color = c.border)
}

private const val TOP = 4
private const val COMING = 3

/** Ten lira: the texts round to it, so less is no difference. */
private val NOTICE: Double get() = Home.now.pocket / 5.0 * Money.one

@Composable
private fun headline(
    view: MoneyView,
    now: CycleOutlook,
    look: MoneyLook,
): String {
    val paid = view.cycle.payday != null
    val sum = look.about(now.perDay)
    return when {
        now.missing > 0 -> stringResource(if (paid) R.string.money_head_missing else R.string.money_head_missing_month, look.about(now.missing))
        view.cycle.late -> stringResource(R.string.money_head_late, sum)
        now.daysLeft == 1 -> stringResource(R.string.money_head_last, sum)
        now.over > 0 -> pluralStringResource(R.plurals.money_head_over, now.daysLeft - 1, look.about(now.over), now.daysLeft - 1, sum)
        view.pool.todaySpent > 0 -> stringResource(R.string.money_head_today, look.about(now.todayLeft), sum)
        paid -> pluralStringResource(R.plurals.money_head, now.daysLeft, now.daysLeft, sum)
        else -> pluralStringResource(R.plurals.money_head_month, now.daysLeft, now.daysLeft, sum)
    }
}

@Composable
private fun underline(
    view: MoneyView,
    now: CycleOutlook,
    look: MoneyLook,
): String {
    val dues = view.pool.dues
    val names = dues.sortedByDescending { it.amount }.map { it.label }.distinct()
    val sum = look.lira(dues.sumOf { it.amount })
    val ahead =
        when {
            dues.isEmpty() -> stringResource(R.string.money_sub_none)
            names.size == 1 -> stringResource(R.string.money_sub_one, names[0], sum)
            names.size == 2 -> stringResource(R.string.money_sub_two, names[0], names[1], sum)
            else -> stringResource(R.string.money_sub_more, names[0], names[1], names.size - 2, sum)
        }
    val end = now.forecast?.days?.lastOrNull()?.mid
    val then =
        when {
            end == null -> stringResource(R.string.money_sub_learning, Outlooks.MIN_DAYS)
            end < 0 -> stringResource(R.string.money_sub_under)
            view.cycle.payday != null -> stringResource(R.string.money_sub_end, look.about((end * KURUS).toLong()))
            else -> stringResource(R.string.money_sub_end_month, look.about((end * KURUS).toLong()))
        }
    return "$ahead $then"
}

/** The line and the finger that bends it: a sum spent now, a habit halved, a payment moved past the payday. */
@Composable
private fun WhatIf(
    view: MoneyView,
    now: CycleOutlook,
    name: @Composable (String) -> String,
    look: MoneyLook,
    act: MoneyActions,
) {
    var once by rememberSaveable { mutableStateOf(0) }
    var cut by rememberSaveable { mutableStateOf<String?>(null) }
    var later by rememberSaveable { mutableStateOf<String?>(null) }
    val trial = Trial(once * MoneyLook.LIRA, cut?.let { mapOf(it to HALF) }.orEmpty(), setOfNotNull(later))
    // Four hundred runs of the rest of the month: quick, but not between two frames.
    val tried by produceState<CycleOutlook?>(null, view, trial) {
        value = if (trial.empty) null else withContext(Dispatchers.Default) { view.outlook(trial) }
    }
    val then = tried.takeIf { !trial.empty }
    val line = remember(view, now, then) { CycleLine(view.cycle.start, view.today, view.cycle.next, Outlooks.past(view.pool, view.entries, view.today), now, then, view.pool.dues) }
    val pay = view.lastPay?.takeIf { view.cycle.payday != null && !view.cycle.late }
    CycleChart(line, pay?.let { stringResource(R.string.money_chart_pay, look.lira(it)) }, look)
    MoneySection(stringResource(R.string.money_if_title)) {
        val most = scaleEnd(view.free)
        MoneyChoice(stringResource(R.string.money_if_once), look.lira(once * MoneyLook.LIRA))
        CpSlider(once.coerceAtMost(most), 0..most, stepOf(most)) { once = it }
        MoneyText(whatIfText(view, now, then, look))
        val food = view.categories.firstOrNull { it.spent > 0 }?.name
        val due = view.pool.dues.maxByOrNull { it.amount }?.label
        Row(Modifier.padding(top = Space.sm).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (food != null) {
                CpFilterChip(cut != null, { cut = if (cut == null) food else null }, stringResource(R.string.money_if_half, name(cut ?: food)), multi = true)
            }
            if (due != null && view.cycle.payday != null) {
                CpFilterChip(later != null, { later = if (later == null) due else null }, stringResource(R.string.money_if_later, later ?: due), multi = true)
            }
        }
        MoneyLine(
            stringResource(R.string.money_big_title),
            stringResource(R.string.money_big_text),
            action = stringResource(R.string.money_look),
            onAction = { act.open(MoneyRoute.DECISION) },
            onClick = { act.open(MoneyRoute.DECISION) },
            last = true,
        )
    }
}

private const val HALF = 50

/** Where a slider over [free] ends: a round number a little past it, so "it does not fit" can be seen too. */
internal fun scaleEnd(free: Long): Int {
    val lira = free / MoneyLook.LIRA * 5 / 4
    val step = stepOf(lira.toInt())
    return ((lira / step + 1) * step).toInt().coerceAtLeast(Home.now.pocket * 20)
}

internal fun stepOf(lira: Int): Int =
    when {
        lira <= Home.now.pocket * 100 -> Home.now.pocket
        lira <= Home.now.pocket * 400 -> Home.now.pocket * 2
        lira <= Home.now.pocket * 1_200 -> Home.now.pocket * 10
        else -> Home.now.pocket * 20
    }

@Composable
private fun whatIfText(
    view: MoneyView,
    now: CycleOutlook,
    then: CycleOutlook?,
    look: MoneyLook,
): String {
    val before = now.risk
    if (then == null) {
        val invite = stringResource(R.string.money_if_invite)
        return if (before == null) invite else invite + " " + riskNow(before)
    }
    if (then.missing > 0) return stringResource(R.string.money_if_missing, look.about(then.missing))
    // The daily number may stay as it is, for example when only a habit is cut: then it is not worth a sentence.
    val (left, was) = look.about(then.perDay) to look.about(now.perDay)
    val perDay =
        when {
            then.over > 0 -> pluralStringResource(R.plurals.money_if_over, then.daysLeft - 1, look.about(then.over), then.daysLeft - 1, was, left)
            left != was -> stringResource(R.string.money_if_day, left, was)
            then.todayLeft != now.todayLeft -> stringResource(R.string.money_if_today, look.about(then.todayLeft), left)
            else -> null
        }
    val after = then.risk ?: return perDay ?: stringResource(R.string.money_if_day_same, left)
    val risk =
        when {
            after == before -> stringResource(R.string.money_if_same, after)
            else -> stringResource(R.string.money_if_risk, before ?: 0, after)
        }
    val end = then.forecast?.days?.lastOrNull()?.mid ?: 0.0
    val better = (end - (now.forecast?.days?.lastOrNull()?.mid ?: end)) * KURUS
    val pay =
        when {
            end <= 0 && better >= NOTICE -> stringResource(R.string.money_if_less_short, look.about(better.toLong()))
            end <= 0 -> null
            view.cycle.payday != null -> stringResource(R.string.money_if_end, look.about((end * KURUS).toLong()))
            else -> stringResource(R.string.money_if_end_month, look.about((end * KURUS).toLong()))
        }
    return listOfNotNull(perDay, risk, pay).joinToString(" ")
}

@Composable
private fun riskNow(risk: Int): String = if (risk < 1) stringResource(R.string.money_risk_none) else stringResource(R.string.money_risk_now, risk)

@Composable
private fun Coming(
    view: MoneyView,
    look: MoneyLook,
    act: MoneyActions,
) {
    val dues = view.pool.dues.sortedBy { it.day }
    MoneySection(stringResource(R.string.money_dues_title)) {
        if (dues.isEmpty()) MoneyText(stringResource(R.string.money_sub_none))
        dues.take(COMING).forEach { due ->
            MoneyLine(
                due.label,
                look.weekday(due.day).let { if (due.guess) stringResource(R.string.money_due_guess, it) else it },
                look.lira(due.amount),
                stringResource(R.string.money_paid),
                { act.paid(due) },
            )
        }
        MoneyLine(
            stringResource(R.string.money_dues_all),
            action = stringResource(R.string.money_look),
            onAction = { act.open(MoneyRoute.PAYMENTS) },
            onClick = { act.open(MoneyRoute.PAYMENTS) },
            last = true,
        )
    }
}
