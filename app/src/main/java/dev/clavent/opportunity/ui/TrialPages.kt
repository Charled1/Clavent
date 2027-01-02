package dev.clavent.opportunity.ui

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.R
import dev.clavent.budget.Entry
import dev.clavent.budget.Money
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyLook
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyPage
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.country.Home
import dev.clavent.opportunity.Idea
import dev.clavent.opportunity.Line
import dev.clavent.opportunity.LineBy
import dev.clavent.opportunity.LineKind
import dev.clavent.opportunity.PostState
import dev.clavent.opportunity.Trial
import dev.clavent.opportunity.TrialEnd
import dev.clavent.opportunity.TrialPlan
import dev.clavent.opportunity.TrialRules
import dev.clavent.opportunity.TrialState
import dev.clavent.opportunity.Way
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MINUTE = 60L
private const val HOUR = 60

/** To the kuruş: a table whose rows do not add up is no ledger. */
internal fun exact(kurus: Long): String = (if (kurus < 0) "\u2212" else "") + Money.format(abs(kurus)) + MoneyLook.NBSP + Money.sign

internal fun duration(
    res: Resources,
    seconds: Long,
): String {
    val minutes = ((seconds + MINUTE / 2) / MINUTE).toInt()
    val hours = minutes / HOUR
    val rest = minutes % HOUR
    return when {
        hours == 0 -> res.getQuantityString(R.plurals.opp_minutes, minutes, minutes)
        rest == 0 -> res.getQuantityString(R.plurals.opp_hours_n, hours, hours)
        else -> res.getQuantityString(R.plurals.opp_hours_n, hours, hours) + " " + res.getQuantityString(R.plurals.opp_minutes, rest, rest)
    }
}

/** What counts as coming, by the way the people are reached. */
private fun Way.comes(): Int =
    when (this) {
        Way.THREADS -> R.string.opp_comes_threads
        Way.TELEGRAM -> R.string.opp_comes_telegram
        Way.MARKET -> R.string.opp_comes_market
        Way.SITE -> R.string.opp_comes_site
        Way.HAND -> R.string.opp_comes_hand
    }

/** How the idea will be judged, on the screen before the tap that starts it. */
@Composable
internal fun Offer(
    idea: Idea,
    ui: OppUi,
    act: OppActions,
) {
    val plan = ui.plan(idea)
    MoneySection(stringResource(R.string.opp_offer)) {
        MoneyText(terms(plan))
        MoneyNote(stringResource(R.string.opp_offer_why))
        val not =
            when {
                ui.doc.trial != null -> R.string.opp_offer_busy
                !ui.doc.on -> R.string.opp_offer_off
                else -> null
            }
        if (not != null) MoneyNote(stringResource(not))
        Row(Modifier.padding(top = Space.lg), horizontalArrangement = Arrangement.spacedBy(Space.lg), verticalAlignment = Alignment.CenterVertically) {
            CpButton(stringResource(R.string.opp_try), { act.begin(idea.id, plan.mark) }, primary = idea.worth, enabled = not == null)
            MoneyGo(stringResource(R.string.opp_pass), Modifier.padding(horizontal = Space.md), Cp.colors.labelSecondary) { act.pass(idea.id) }
        }
    }
}

@Composable
private fun terms(plan: TrialPlan): String {
    val look = MoneyLook(false, res().configuration.locales[0])
    val ends =
        if (plan.money == 0L) {
            stringResource(
                R.string.opp_terms_free,
                duration(res(), plan.minutes * MINUTE),
            )
        } else {
            stringResource(R.string.opp_terms_money, look.lira(plan.money), duration(res(), plan.minutes * MINUTE))
        }
    return stringResource(R.string.opp_terms, stringResource(plan.way.comes(), plan.need), plan.views) + " " + ends
}

/** The running trial: where it stands, the next text, the numbers and the ledger's lines. */
@Composable
internal fun TrialPage(
    t: Trial,
    ui: OppUi,
    act: OppActions,
) {
    val need = t.plan.needed(t.views)
    MoneyPage(t.plan.title, act.back) {
        MoneyHeadline(if (t.counts.isEmpty()) stringResource(R.string.opp_trial_new, t.day(ui.today)) else stringResource(R.string.opp_trial_head, t.day(ui.today), t.came, need))
        said(t, ui, need)?.let { MoneyText(it) }
        TrialChart(t, ui.today)
        Row(Modifier.fillMaxWidth().padding(top = Space.lg), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.opp_seen), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
            Text(stringResource(R.string.opp_seen_of, t.views, t.plan.views), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
        }
        SeenBar(t)
        MoneyNote(stringResource(R.string.opp_seen_note, t.plan.views))
        if (ui.late) {
            Numbers(t, act)
            NextText(t, ui, act)
        } else {
            NextText(t, ui, act)
            Numbers(t, act)
        }
        Lines(t, ui, act)
        Leave(act)
        Column(Modifier.padding(top = Space.lg)) {
            if (ui.ideas.isNotEmpty() || ui.older.isNotEmpty()) MoneyGo(stringResource(R.string.opp_ideas), Modifier, onClick = act.ideas)
            MoneyGo(stringResource(R.string.opp_ledger), Modifier, onClick = act.ledger)
            MoneyGo(stringResource(R.string.opp_how), Modifier, onClick = act.how)
        }
    }
}

@Composable
private fun said(
    t: Trial,
    ui: OppUi,
    need: Int,
): String? {
    val pace = TrialRules.pace(t, ui.today)
    return when {
        ui.late -> stringResource(R.string.opp_trial_late)
        t.counts.isEmpty() -> stringResource(R.string.opp_trial_none)
        pace == null -> stringResource(R.string.opp_trial_early)
        pace < need -> stringResource(R.string.opp_trial_low, pace)
        else -> stringResource(R.string.opp_trial_high, pace)
    }
}

/** The agent's text word for word; sharing it is the user's hand, and the page is told afterwards. */
@Composable
private fun NextText(
    t: Trial,
    ui: OppUi,
    act: OppActions,
) {
    val next = t.posts.firstOrNull { it.state == PostState.READY }
    val shared = t.posts.any { it.state == PostState.SHARED && it.on == ui.today }
    MoneySection(stringResource(if (shared) R.string.opp_post_tomorrow else R.string.opp_post)) {
        if (next == null) {
            MoneyText(ui.halt?.why ?: stringResource(if (ui.going != null) R.string.opp_post_writing else R.string.opp_post_none))
            return@MoneySection
        }
        Text(
            next.text,
            Modifier.fillMaxWidth().padding(vertical = Space.sm).clip(Radius.lg).background(Cp.colors.bgLayer2).padding(Space.lg),
            style = MaterialTheme.typography.bodyLarge,
            color = Cp.colors.labelPrimary,
        )
        CpButton(stringResource(R.string.opp_post_copy), { act.copy(next.text) }, Modifier.padding(top = Space.sm))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
            MoneyGo(stringResource(R.string.opp_post_done), Modifier) { act.post(next.id, PostState.SHARED) }
            MoneyGo(stringResource(R.string.opp_post_skip), Modifier, Cp.colors.labelSecondary) { act.post(next.id, PostState.SKIPPED) }
        }
        MoneyNote(stringResource(R.string.opp_post_note))
    }
}

private fun digits(text: String) = text.filter(Char::isDigit).take(DIGITS)

private const val DIGITS = 7

@Composable
private fun Field(
    value: String,
    label: String,
    keyboard: KeyboardType,
    modifier: Modifier = Modifier,
    onValue: (String) -> Unit,
) = OutlinedTextField(value, onValue, modifier, label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = keyboard))

/** All so far, from the user: nothing here can read the platform. */
@Composable
private fun Numbers(
    t: Trial,
    act: OppActions,
) {
    var views by rememberSaveable(t.id, t.counts.size) { mutableStateOf("") }
    var came by rememberSaveable(t.id, t.counts.size) { mutableStateOf("") }
    val v = views.toIntOrNull()
    val n = came.toIntOrNull()
    MoneySection(stringResource(R.string.opp_numbers), stringResource(R.string.opp_numbers_text)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Field(views, stringResource(R.string.opp_seen), KeyboardType.Number, Modifier.weight(1f)) { views = digits(it) }
            Field(came, stringResource(R.string.opp_came), KeyboardType.Number, Modifier.weight(1f)) { came = digits(it) }
        }
        if (v != null && n != null && n > v) MoneyNote(stringResource(R.string.opp_numbers_wrong))
        CpButton(stringResource(R.string.opp_save), { act.count(v!!, n!!) }, Modifier.padding(top = Space.md), primary = false, enabled = v != null && n != null && n <= v)
    }
}

@Composable
private fun Lines(
    t: Trial,
    ui: OppUi,
    act: OppActions,
) {
    var adding by rememberSaveable { mutableStateOf<LineKind?>(null) }
    MoneySection(stringResource(R.string.opp_lines), if (t.running) stringResource(R.string.opp_lines_text, exact(t.plan.money), duration(res(), t.plan.minutes * MINUTE)) else null) {
        t.lines.sortedByDescending { it.on }.forEach { l -> LineRow(l) { act.unline(t.id, l.id) } }
        val kind = adding
        if (kind != null) {
            Adding(kind) { amount, text ->
                if (amount != null) act.line(t.id, kind, amount, text)
                adding = null
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
                MoneyGo(stringResource(R.string.opp_add_money), Modifier) { adding = LineKind.SPENT }
                MoneyGo(stringResource(R.string.opp_add_time), Modifier) { adding = LineKind.TIME }
            }
        }
        Incomes(t, ui.incomes, act)
    }
}

@Composable
private fun LineRow(
    l: Line,
    onRemove: () -> Unit,
) {
    val name =
        when {
            l.by == LineBy.PAGE -> stringResource(R.string.opp_line_page)
            l.text.isNotEmpty() -> l.text
            l.kind == LineKind.TIME -> stringResource(R.string.opp_line_time)
            else -> stringResource(R.string.opp_line_money)
        }
    val look = MoneyLook(false, res().configuration.locales[0])
    val amount =
        when (l.kind) {
            LineKind.TIME -> duration(res(), l.amount)
            LineKind.SPENT -> exact(-l.amount)
            LineKind.EARNED -> "+" + exact(l.amount)
        }
    MoneyLine(name, look.day(l.on), amount, action = if (l.by == LineBy.PAGE) null else stringResource(R.string.opp_unwish), onAction = onRemove)
}

/** [onDone] with null: the user thought better of it. */
@Composable
private fun Adding(
    kind: LineKind,
    onDone: (Long?, String) -> Unit,
) {
    var amount by rememberSaveable { mutableStateOf("") }
    var what by rememberSaveable { mutableStateOf("") }
    val money = kind == LineKind.SPENT
    val value = if (money) Money.parse(amount) else amount.toLongOrNull()?.times(MINUTE)
    Column(Modifier.padding(top = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Field(
            amount,
            if (money) stringResource(R.string.opp_add_lira, Money.sign) else stringResource(R.string.opp_add_minutes),
            if (money) KeyboardType.Decimal else KeyboardType.Number,
            Modifier.fillMaxWidth(),
        ) {
            amount = if (money) Money.quickInputFilter(it) else digits(it)
        }
        Field(what, stringResource(R.string.opp_add_what), KeyboardType.Text, Modifier.fillMaxWidth()) { what = it }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.lg), verticalAlignment = Alignment.CenterVertically) {
            CpButton(stringResource(R.string.opp_save), { onDone(value, what) }, primary = false, enabled = value != null && value > 0)
            MoneyGo(stringResource(R.string.opp_cancel), Modifier, Cp.colors.labelSecondary) { onDone(null, "") }
        }
    }
}

/** Money counts once it is an income in the budget; the user says which one came from here. */
@Composable
private fun Incomes(
    t: Trial,
    incomes: List<Entry>,
    act: OppActions,
) {
    if (incomes.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    if (!open) {
        MoneyGo(stringResource(R.string.opp_income), Modifier) { open = true }
        return
    }
    val look = MoneyLook(false, res().configuration.locales[0])
    MoneyNote(stringResource(R.string.opp_income_text))
    incomes.forEach { e ->
        MoneyLine(e.note.ifBlank { e.category }, look.day(e.date), exact(e.amount), stringResource(R.string.opp_income_do), {
            act.income(t.id, e)
            open = false
        })
    }
}

/** Ending it cannot be taken back, so it is asked once in place. */
@Composable
private fun Leave(act: OppActions) {
    var sure by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(top = Space.xl)) {
        if (!sure) {
            MoneyGo(stringResource(R.string.opp_leave), Modifier, Cp.colors.warn) { sure = true }
        } else {
            MoneyText(stringResource(R.string.opp_leave_sure))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
                MoneyGo(stringResource(R.string.opp_leave_yes), Modifier, Cp.colors.warn, act.leave)
                MoneyGo(stringResource(R.string.opp_cancel), Modifier, Cp.colors.labelSecondary) { sure = false }
            }
        }
    }
}

/** How a trial ended and what was thought against what came. */
@Composable
internal fun OverPage(
    t: Trial,
    ui: OppUi,
    act: OppActions,
) {
    MoneyPage(t.plan.title, act.back) {
        MoneyHeadline(over(t))
        MoneyText(meant(t))
        if (t.state == TrialState.UNCLEAR && !t.extended && ui.doc.trial == null && ui.doc.on) {
            CpButton(stringResource(R.string.opp_go_on), { act.again(t.id) }, Modifier.padding(top = Space.md))
        }
        LedgerChart(listOf(t), ui.today)
        Thought(t)
        Lines(t, ui, act)
        t.posts.count { it.state == PostState.SHARED }.takeIf { it > 0 }?.let { MoneyNote(res().getQuantityString(R.plurals.opp_shared, it, it), Modifier.padding(top = Space.lg)) }
    }
}

@Composable
private fun over(t: Trial): String =
    when (t.state) {
        TrialState.PASSED -> stringResource(R.string.opp_over_passed)
        TrialState.UNCLEAR -> stringResource(R.string.opp_over_unclear)
        TrialState.LEFT -> stringResource(R.string.opp_over_left)
        else ->
            when (t.end) {
                TrialEnd.MONEY -> stringResource(R.string.opp_over_money)
                TrialEnd.HOURS -> stringResource(R.string.opp_over_hours)
                else -> stringResource(R.string.opp_over_failed, t.plan.needed(t.views), t.came)
            }
    }

@Composable
private fun meant(t: Trial): String =
    stringResource(
        when {
            t.state == TrialState.PASSED -> R.string.opp_over_passed_text
            t.state == TrialState.UNCLEAR -> R.string.opp_over_unclear_text
            t.state == TrialState.LEFT -> R.string.opp_over_left_text
            t.end == TrialEnd.DAYS -> R.string.opp_over_failed_text
            else -> R.string.opp_over_limit_text
        },
    )

@Composable
private fun Thought(t: Trial) {
    val c = Cp.colors
    val small = MaterialTheme.typography.labelMedium
    val rows =
        listOf(
            Triple(stringResource(R.string.opp_seen), "${t.plan.views}", "${t.views}" to (t.views < t.plan.views)),
            Triple(stringResource(R.string.opp_came), "${t.plan.needed(t.views)}", "${t.came}" to (t.came < t.plan.needed(t.views))),
            Triple(stringResource(R.string.opp_line_time), duration(res(), t.plan.minutes * MINUTE), duration(res(), t.seconds) to (t.seconds >= t.plan.minutes * MINUTE)),
            Triple(stringResource(R.string.opp_line_money), exact(t.plan.money), exact(t.spent) to (t.spent > t.plan.money)),
        )
    Column(Modifier.fillMaxWidth().padding(top = Space.xl)) {
        Three("", stringResource(R.string.opp_plan_was), stringResource(R.string.opp_plan_became)) { Text(it, style = small, color = c.labelTertiary) }
        for ((name, plan, was) in rows) {
            HorizontalDivider(color = c.border)
            Row(Modifier.fillMaxWidth().padding(vertical = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                Text(name, Modifier.weight(WIDE), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
                Text(plan, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = c.labelTertiary)
                Text(was.first, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = if (was.second) c.warn else c.labelPrimary)
            }
        }
    }
}

private const val WIDE = 1.3f

@Composable
private fun Three(
    a: String,
    b: String,
    d: String,
    cell: @Composable (String) -> Unit,
) = Row(Modifier.fillMaxWidth().padding(bottom = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
    Column(Modifier.weight(WIDE)) { cell(a) }
    Column(Modifier.weight(1f)) { cell(b) }
    Column(Modifier.weight(1f)) { cell(d) }
}

/** All trials together: what went into the pocket, and what is left when the hours count. */
@Composable
internal fun LedgerPage(
    ui: OppUi,
    act: OppActions,
) {
    val trials = ui.doc.trials
    val look = MoneyLook(false, res().configuration.locales[0])
    val pocket = trials.sumOf { it.pocket() }
    val real = trials.sumOf { it.real() }
    MoneyPage(stringResource(R.string.opp_ledger), act.back) {
        MoneyHeadline(
            stringResource(if (pocket >= 0) R.string.opp_pocket_in else R.string.opp_pocket_out, look.lira(abs(pocket))) + " " +
                stringResource(if (real >= 0) R.string.opp_real_up else R.string.opp_real_down, look.lira(abs(real))),
        )
        if (trials.isNotEmpty()) LedgerChart(trials, ui.today)
        Column(Modifier.padding(top = Space.lg)) {
            Sum(stringResource(R.string.opp_sum_in), exact(trials.sumOf { it.earned }))
            Sum(stringResource(R.string.opp_sum_out), exact(-trials.sumOf { it.spent }))
            Sum(stringResource(R.string.opp_sum_model), stringResource(R.string.opp_unknown))
            Sum(stringResource(R.string.opp_sum_pocket), exact(pocket), total = true)
            Sum(stringResource(R.string.opp_sum_time, duration(res(), trials.sumOf { it.seconds })), exact(real - pocket))
            Sum(stringResource(R.string.opp_sum_real), exact(real), total = true, bad = real < 0)
        }
        if (ui.doc.looks.any { it.tokens > 0 }) MoneyNote(stringResource(R.string.opp_model_note, tokens(ui)))
        MoneySection(stringResource(R.string.opp_trials)) {
            trials.asReversed().forEachIndexed { n, t ->
                MoneyLine(
                    t.plan.title,
                    if (t.running) stringResource(R.string.opp_trial_until, look.day(t.lastDay)) else over(t),
                    exact(t.real()),
                    onClick = { act.open(t.id) },
                    last = n == trials.lastIndex,
                )
            }
        }
    }
}

@Composable
private fun tokens(ui: OppUi): String = NumberFormat.getIntegerInstance(res().configuration.locales[0]).format((ui.doc.looks.sumOf { it.tokens } / ROUND.toDouble()).roundToInt() * ROUND)

private val ROUND: Long get() = (Home.now.pocket / 5) * Money.one

@Composable
private fun Sum(
    name: String,
    amount: String,
    total: Boolean = false,
    bad: Boolean = false,
) {
    val c = Cp.colors
    val style = if (total) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge
    if (total) HorizontalDivider(Modifier.padding(top = Space.xs), color = c.borderStrong)
    Row(Modifier.fillMaxWidth().padding(vertical = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Text(name, Modifier.weight(1f), style = style, color = if (total) c.labelPrimary else c.labelSecondary)
        Text(amount, style = style, color = if (bad) c.warn else c.labelPrimary)
    }
}
