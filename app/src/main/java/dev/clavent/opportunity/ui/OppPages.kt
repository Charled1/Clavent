package dev.clavent.opportunity.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyChoice
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyLook
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyPage
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.country.Home
import dev.clavent.opportunity.Dropped
import dev.clavent.opportunity.Idea
import dev.clavent.opportunity.LookKind
import dev.clavent.opportunity.OppDoc
import dev.clavent.opportunity.Pages
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpSlider
import dev.clavent.ui.theme.Space

/** Two answers and one button; nothing runs before it. */
@Composable
internal fun StartPage(
    doc: OppDoc,
    act: OppActions,
) {
    var hours by rememberSaveable { mutableIntStateOf(doc.hours) }
    var topics by rememberSaveable { mutableStateOf(doc.topics.joinToString(", ")) }
    MoneyPage(stringResource(R.string.opp_title), act.back) {
        MoneyHeadline(stringResource(R.string.opp_start_head))
        MoneyText(stringResource(R.string.opp_start_text))
        EmptyScale()
        Answers(hours, topics, { hours = it }, { topics = it })
        CpButton(stringResource(R.string.opp_start_do), { act.start(hours, topicsOf(topics)) }, Modifier.padding(top = Space.xl))
        MoneyNote(stringResource(R.string.opp_start_note))
    }
}

@Composable
internal fun WeekPage(
    ui: OppUi,
    act: OppActions,
) {
    MoneyPage(stringResource(R.string.opp_title), act.back) {
        MoneyHeadline(headline(ui))
        said(ui)?.let { MoneyText(it) }
        if (ui.halt?.model == true) CpButton(stringResource(R.string.goals_halt_do), act.models, Modifier.padding(top = Space.md), primary = false)
        if (!ui.doc.on) CpButton(stringResource(if (ui.doc.rest) R.string.opp_rest_go else R.string.opp_again), { act.start(ui.doc.hours, ui.doc.topics) }, Modifier.padding(top = Space.md))
        if (ui.ideas.isNotEmpty()) Scale(ui.ideas)
        ui.ideas.forEach { IdeaBlock(it, act) }
        if (ui.ideas.isEmpty() && ui.older.isEmpty() && ui.dropped.isEmpty()) EmptyScale()
        Older(ui, act)
        Gone(ui.dropped)
        Wishes(ui, act)
        Column(Modifier.padding(top = Space.xl)) {
            if (ui.may) MoneyGo(stringResource(R.string.opp_now), Modifier, onClick = act.now)
            MoneyGo(stringResource(R.string.opp_mine), Modifier, onClick = act.tell)
            if (ui.doc.trials.isNotEmpty()) MoneyGo(stringResource(R.string.opp_ledger), Modifier, onClick = act.ledger)
            MoneyGo(stringResource(R.string.opp_how), Modifier, onClick = act.how)
        }
    }
}

/** What matters now: a run, a block, the week's result, or when the next look comes. */
@Composable
private fun headline(ui: OppUi): String =
    when {
        ui.going?.kind == LookKind.SEARCH -> stringResource(R.string.opp_head_searching)
        ui.going != null -> stringResource(R.string.opp_head_countering)
        ui.doc.rest -> stringResource(R.string.opp_head_rest)
        ui.ideas.isNotEmpty() -> pluralStringResource(R.plurals.opp_head_ready, ui.ideas.size, ui.ideas.size) + " " + worth(ui.ideas)
        !ui.doc.on -> stringResource(R.string.opp_head_off)
        ui.halt != null -> stringResource(R.string.opp_head_halt)
        ui.searched -> stringResource(R.string.opp_head_none)
        ui.broken -> stringResource(R.string.opp_head_failed)
        ui.doc.looks.isEmpty() -> stringResource(R.string.opp_head_first)
        else -> stringResource(R.string.opp_head_wait)
    }

@Composable
private fun worth(ideas: List<Idea>): String {
    val good = ideas.count(Idea::worth)
    return when {
        ideas.size == 1 -> stringResource(if (good == 1) R.string.opp_worth_yes else R.string.opp_worth_no)
        good == 0 -> stringResource(R.string.opp_worth_none)
        good == ideas.size -> stringResource(R.string.opp_worth_all)
        else -> pluralStringResource(R.plurals.opp_worth_some, good, good)
    }
}

/** The line under it: a reason before a count, and nothing when there is neither. */
@Composable
private fun said(ui: OppUi): String? {
    val read = if (ui.pages > 0) pluralStringResource(R.plurals.opp_read, ui.pages, ui.pages) else null
    val went = if (ui.droppedNow > 0) pluralStringResource(R.plurals.opp_dropped_n, ui.droppedNow, ui.droppedNow) else null
    return when {
        ui.going != null -> stringResource(R.string.opp_looking_text)
        ui.doc.rest -> stringResource(R.string.opp_rest_text)
        !ui.doc.on -> stringResource(R.string.opp_off_text)
        ui.halt != null -> ui.halt.why
        ui.looks.isEmpty() -> stringResource(R.string.opp_start_note)
        else -> listOfNotNull(read, went).joinToString(" ").ifEmpty { null }
    }
}

@Composable
private fun IdeaBlock(
    idea: Idea,
    act: OppActions,
) {
    Column(Modifier.fillMaxWidth().padding(top = Space.xl)) {
        HorizontalDivider(Modifier.padding(bottom = Space.lg), color = Cp.colors.border)
        Text(idea.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
        MoneyText(idea.what, Modifier.padding(top = Space.xs))
        MoneyNote(needs(res(), idea))
        Row(Modifier.padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.lg), verticalAlignment = Alignment.CenterVertically) {
            CpButton(stringResource(R.string.opp_proof_do), { act.open(idea.id) }, primary = idea.worth)
            MoneyGo(stringResource(R.string.opp_pass), Modifier.padding(horizontal = Space.md), Cp.colors.labelSecondary) { act.pass(idea.id) }
        }
    }
}

@Composable
private fun Older(
    ui: OppUi,
    act: OppActions,
) {
    if (ui.older.isEmpty()) return
    MoneySection(stringResource(R.string.opp_older)) {
        ui.older.forEachIndexed { n, i ->
            MoneyLine(i.title, verdict(i).first, action = stringResource(R.string.opp_open), onAction = { act.open(i.id) }, onClick = { act.open(i.id) }, last = n == ui.older.lastIndex)
        }
    }
}

@Composable
private fun Gone(dropped: List<Dropped>) {
    if (dropped.isEmpty()) return
    var all by rememberSaveable { mutableStateOf(false) }
    val shown = if (all) dropped else dropped.take(FIRST)
    MoneySection(stringResource(R.string.opp_dropped)) {
        shown.forEachIndexed { n, d -> MoneyLine(d.title, d.why.ifEmpty { d.barred?.let { stringResource(it.text()) } }, last = n == shown.lastIndex) }
        if (shown.size < dropped.size) MoneyGo(stringResource(R.string.opp_dropped_more), Modifier) { all = true }
    }
}

@Composable
private fun Wishes(
    ui: OppUi,
    act: OppActions,
) {
    if (ui.doc.wishes.isEmpty()) return
    MoneySection(stringResource(R.string.opp_wishes)) {
        ui.doc.wishes.forEachIndexed { n, w -> MoneyLine(w, action = stringResource(R.string.opp_unwish), onAction = { act.unwish(w) }, last = n == ui.doc.wishes.lastIndex) }
    }
}

private const val FIRST = 4

private val MOST: Int get() = Home.now.pocket * 10
private val STEP: Int get() = (Home.now.pocket / 2).coerceAtLeast(1)
private val HOUR_VALUES: IntRange get() = Home.now.pocket..MOST

/** One idea with both its sides; a tap on a reason opens the page it stands on. */
@Composable
internal fun IdeaPage(
    idea: Idea,
    ui: OppUi,
    act: OppActions,
) {
    val look = MoneyLook(false, res().configuration.locales[0])
    MoneyPage(idea.title, act.back) {
        MoneyHeadline(stringResource(if (idea.worth) R.string.opp_idea_worth else R.string.opp_idea_thin))
        MoneyText(idea.what)
        MoneySection(stringResource(R.string.opp_pros)) {
            idea.proofs.forEach { p ->
                Reason(MarkKind.PRO, p.text, stringResource(R.string.opp_source, stringResource(p.kind.text()), Pages.host(p.url), look.day(p.written))) { act.web(p.url) }
            }
        }
        MoneySection(stringResource(R.string.opp_cons)) {
            for (a in idea.against.sortedBy { it.unknown }) {
                val url = a.url
                when {
                    a.unknown -> Reason(MarkKind.LOST, a.text, stringResource(R.string.opp_con_unknown), null)
                    url != null -> Reason(MarkKind.CON, a.text, Pages.host(url)) { act.web(url) }
                    else -> Reason(MarkKind.CON, a.text, stringResource(R.string.opp_con_mine), null)
                }
            }
        }
        MoneySection(stringResource(R.string.opp_cost)) {
            MoneyText(needs(res(), idea) + " " + stringResource(idea.way.text()))
            if (idea.hands > 0) MoneyNote(stringResource(R.string.opp_cost_hands))
        }
        MoneyNote(stringResource(R.string.opp_checked), Modifier.padding(top = Space.lg))
        Offer(idea, ui, act)
    }
}

@Composable
private fun Reason(
    kind: MarkKind,
    text: String,
    from: String,
    onOpen: (() -> Unit)?,
) {
    val c = Cp.colors
    val tap = if (onOpen != null) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier
    Row(Modifier.fillMaxWidth().then(tap).heightIn(min = Space.touch).padding(vertical = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Mark(kind, Modifier.size(width = 14.dp, height = 24.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
            Text(from, style = MaterialTheme.typography.bodySmall, color = if (onOpen != null) c.accentText else c.labelTertiary)
        }
    }
}

@Composable
internal fun HowPage(
    ui: OppUi,
    act: OppActions,
) {
    val doc = ui.doc
    val old = doc.topics.joinToString(", ")
    var hours by rememberSaveable { mutableIntStateOf(doc.hours) }
    var topics by rememberSaveable { mutableStateOf(old) }
    var money by rememberSaveable { mutableIntStateOf((doc.money / MoneyLook.LIRA).toInt()) }
    var hour by rememberSaveable { mutableIntStateOf((doc.hour / MoneyLook.LIRA).toInt()) }
    val next = Answer(hours, topicsOf(topics), money * MoneyLook.LIRA, hour * MoneyLook.LIRA)
    val look = MoneyLook(false, res().configuration.locales[0])
    MoneyPage(stringResource(R.string.opp_how), act.back) {
        MoneyText(stringResource(R.string.opp_how_say), Modifier.padding(top = Space.md))
        Answers(hours, topics, { hours = it }, { topics = it })
        Column(Modifier.padding(top = Space.lg)) {
            MoneyChoice(stringResource(R.string.opp_set_money), look.lira(next.money))
            CpSlider(money, 0..MOST, STEP) { money = it }
            MoneyChoice(stringResource(R.string.opp_set_hour), look.lira(next.hour))
            CpSlider(hour, HOUR_VALUES, STEP) { hour = it }
            MoneyNote(stringResource(R.string.opp_set_note, look.lira(OppDoc.MONTH)))
        }
        CpButton(stringResource(R.string.opp_save), { act.change(next) }, Modifier.padding(top = Space.lg), enabled = next != Answer(doc.hours, doc.topics, doc.money, doc.hour))
        MoneySection(stringResource(R.string.opp_fixed)) {
            MoneyText(stringResource(R.string.opp_fixed_text))
            if (ui.looks.isNotEmpty()) MoneyNote(pluralStringResource(R.plurals.opp_runs, ui.looks.size, ui.looks.size))
        }
        if (doc.on) {
            Column(Modifier.padding(top = Space.xl)) {
                MoneyLine(
                    stringResource(R.string.opp_stop),
                    stringResource(if (doc.trial != null) R.string.opp_stop_trial else R.string.opp_stop_text),
                    action = stringResource(R.string.opp_stop_do),
                    onAction = act.stop,
                    last = true,
                )
            }
        }
    }
}
