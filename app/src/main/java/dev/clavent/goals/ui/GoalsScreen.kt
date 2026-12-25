package dev.clavent.goals.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyAsk
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyLook
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.goals.Goal
import dev.clavent.goals.GoalHint
import dev.clavent.goals.GoalState
import dev.clavent.goals.LogLine
import dev.clavent.goals.LogTone
import dev.clavent.goals.Reading
import dev.clavent.goals.Smaller
import dev.clavent.goals.Turn
import dev.clavent.goals.TurnLimits
import dev.clavent.goals.Wakes
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.rubOut
import dev.clavent.ui.theme.rubOutLayer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Everything the goal pages show. The pages never read a store themselves, so a test can draw any day of any goal. */
internal class GoalsUi(
    val goals: List<Goal>,
    val readings: Map<String, Reading>,
    val today: LocalDate,
    val words: GoalWords,
    val hints: List<GoalHint> = emptyList(),
    /** The draft whose start did not work. */
    val failed: String? = null,
    /** Why due work could not be done today. */
    val halt: String? = null,
    val turns: List<Turn> = emptyList(),
    val limits: TurnLimits = TurnLimits(),
    /** The switch for the agent's own jobs is on. */
    val works: Boolean = true,
    /** The model gets the number of a health goal. */
    val numbers: Boolean = false,
    /** Looks of the opportunity corner today; they come out of the same share. */
    val looks: Int = 0,
) {
    val open = goals.filter { it.state.open }
    val drafts = goals.filter { it.state == GoalState.DRAFT }
    val ended = goals.filter { it.state == GoalState.DONE || it.state == GoalState.DROPPED }
}

internal class GoalActions(
    val back: () -> Unit = {},
    val open: (String) -> Unit = {},
    /** Starts a goal in the chat: with a sentence it is sent, without one the user writes it. */
    val tell: (String?) -> Unit = {},
    /** Puts words into the chat's input; the user finishes the sentence. */
    val write: (String) -> Unit = {},
    val start: (Goal) -> Unit = {},
    val discard: (String) -> Unit = {},
    val answerWish: (Goal, Boolean) -> Unit = { _, _ -> },
    val ask: (String) -> Unit = {},
    val models: () -> Unit = {},
    val restart: (Goal, Smaller, String) -> Unit = { _, _, _ -> },
    val watch: (String) -> Unit = {},
    val pause: (String) -> Unit = {},
    val resume: (String) -> Unit = {},
    val drop: (String) -> Unit = {},
    val finish: (String) -> Unit = {},
    val say: (String, Boolean) -> Unit = { _, _ -> },
    val didStep: (String, Int, Boolean) -> Unit = { _, _, _ -> },
)

@Composable
fun GoalsScreen(
    app: ClaventApp,
    onBack: () -> Unit,
    onChat: (String?) -> Unit,
    onWrite: (String) -> Unit,
    onModels: () -> Unit,
    onSent: () -> Unit,
) {
    val doc by app.goals.goals.store.state.collectAsState()
    val readings by app.goals.readings.collectAsState()
    val hints by app.goals.hints.collectAsState()
    val failed by app.goals.failed.collectAsState()
    val hidden by app.mainMoneyPrefs.hideAmounts.collectAsState()
    val halt by app.goals.halt.collectAsState()
    val jobs by app.settings.agentJobsEnabled.collectAsState()
    val perDay by app.settings.goals.perDay.collectAsState()
    val perGoal by app.settings.goals.perGoal.collectAsState()
    val numbers by app.settings.goals.healthNumbers.collectAsState()
    val corner by app.opportunity.corner.store.state.collectAsState()
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { app.goals.refresh() }
    val res = LocalContext.current.resources
    val today = LocalDate.now()
    val words = remember(hidden, today, res) { GoalWords(res, MoneyLook(hidden), today) }
    val ui = GoalsUi(doc.goals, readings, today, words, hints, failed, halt, doc.turns, TurnLimits(perDay, perGoal), jobs, numbers, corner.looks.count { app.opportunity.corner.day(it.at) == today })
    val host = app.goals
    val act =
        GoalActions(
            back = { if (shown == null) onBack() else shown = null },
            open = { shown = it },
            tell = onChat,
            write = onWrite,
            ask = { asking = it },
            models = onModels,
            restart = host::restart,
            watch = host::watch,
            start = host::start,
            discard = host::discard,
            answerWish = { g, yes -> g.wish?.let { host.answerWish(g.id, it, yes) } },
            pause = host::pause,
            resume = host::resume,
            drop = host::drop,
            finish = host::finish,
            say = host::say,
            didStep = host::didStep,
        )
    BackHandler(enabled = shown != null) { shown = null }
    BackHandler(enabled = asking != null) { asking = null }
    val asked = asking?.let { id -> doc.goal(id) }
    val question = asked?.question
    if (asked != null && question != null) {
        QuestionPage(asked, question, ui, { asking = null }) { option, text ->
            host.answer(asked.id, question, option, text)
            asking = null
            // The request it sends is a message of the user's, so they see it go out.
            if (option?.request != null) onSent()
        }
        return
    }
    val goal = shown?.let { id -> doc.goal(id) }
    if (goal == null) GoalsOverview(ui, act) else GoalPage(goal, ui, act)
}

@Composable
internal fun GoalsOverview(
    ui: GoalsUi,
    act: GoalActions,
) {
    Column(Modifier.fillMaxSize()) {
        CpTopBar(
            stringResource(R.string.goals_title),
            leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), act.back, tint = Cp.colors.labelPrimary) },
            actions = { CpIconButton(CpIcons.Plus, stringResource(R.string.goals_add), { act.tell(null) }, tint = Cp.colors.labelPrimary) },
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl)) {
            Halted(ui, act)
            Asked(ui, act)
            Drafts(ui, act)
            Wishes(ui, act)
            if (ui.open.isEmpty() && ui.drafts.isEmpty()) {
                Nothing(ui, act)
            } else if (ui.open.isNotEmpty()) {
                MoneySection(stringResource(R.string.goals_map)) { GoalMap(ui, act) }
                Worked(ui)
            }
            Ended(ui, act)
        }
    }
}

/** A day it could not work is said as that, never shown as a quiet one. */
@Composable
private fun Halted(
    ui: GoalsUi,
    act: GoalActions,
) {
    val why = ui.halt ?: return
    MoneyHeadline(stringResource(R.string.goals_halt))
    MoneyText(why.trim().trimEnd('.') + ". " + stringResource(R.string.goals_halt_text))
    CpButton(stringResource(R.string.goals_halt_do), act.models, Modifier.padding(top = Space.md), primary = false)
}

/** The oldest question; the others keep their place on their own goals. */
@Composable
private fun Asked(
    ui: GoalsUi,
    act: GoalActions,
) {
    var later by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val (goal, q) = ui.open.mapNotNull { g -> g.question?.let { g to it } }.filter { (_, q) -> q.id !in later }.minByOrNull { (_, q) -> q.askedAt } ?: return
    MoneyAsk(q.text, q.why, stringResource(R.string.goals_ask_look), { act.ask(goal.id) }, stringResource(R.string.goals_ask_later), { later = later + q.id })
}

/** How much of the day's work is left, or why there is none. */
@Composable
private fun share(ui: GoalsUi): String {
    val left = (Wakes.left(ui.turns, ui.today, ZoneId.systemDefault(), ui.limits) - ui.looks).coerceAtLeast(0)
    val most = ui.limits.perDay
    return when {
        !ui.works -> stringResource(R.string.goals_share_jobs_off)
        most == 0 -> stringResource(R.string.goals_share_none)
        left == 0 -> pluralStringResource(R.plurals.goals_share_used, most, most)
        else -> pluralStringResource(R.plurals.goals_share_left, most, most, left)
    }
}

@Composable
private fun Drafts(
    ui: GoalsUi,
    act: GoalActions,
) {
    if (ui.drafts.isEmpty()) return
    val res = LocalContext.current.resources
    for (g in ui.drafts) {
        PlanCard(g, ui.words, ui.today, ui.failed == g.id, { act.start(g) }, { act.write(res.getString(R.string.goals_card_edit, g.title)) }, { act.discard(g.id) })
    }
}

@Composable
private fun Wishes(
    ui: GoalsUi,
    act: GoalActions,
) {
    for (g in ui.open) {
        val wish = g.wish ?: continue
        MoneyLine(stringResource(R.string.goals_wish_for, g.title), wish.why, action = stringResource(R.string.goals_wish_look), onAction = { act.open(g.id) }, onClick = { act.open(g.id) })
    }
}

@Composable
private fun Nothing(
    ui: GoalsUi,
    act: GoalActions,
) {
    EmptyLine()
    MoneyHeadline(stringResource(R.string.goals_empty_title))
    MoneyText(stringResource(R.string.goals_empty_text))
    CpButton(stringResource(R.string.goals_empty_do), { act.tell(null) }, Modifier.padding(top = Space.lg))
    if (ui.hints.isNotEmpty()) {
        MoneySection(stringResource(R.string.goals_hints)) {
            ui.hints.forEachIndexed { i, h ->
                val prompt = ui.words.prompt(h)
                MoneyLine(
                    ui.words.title(h),
                    ui.words.detail(h),
                    action = stringResource(R.string.goals_hint_do),
                    onAction = { act.tell(prompt) },
                    last = i == ui.hints.lastIndex,
                )
            }
        }
    }
}

/** Every goal on one calendar. The one line is today: what is left of it was written down, what is right of it is likely. */
@Composable
private fun GoalMap(
    ui: GoalsUi,
    act: GoalActions,
) {
    val c = Cp.colors
    val span = Span.of(ui.open, ui.readings, ui.today)
    Column(
        Modifier.fillMaxWidth().padding(top = Space.sm).rubOutLayer().drawBehind {
            val x = size.width * span.at(span.today)
            drawLine(c.labelPrimary, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
        },
    ) {
        for (goal in ui.open) {
            val r = ui.readings[goal.id]
            Column(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { act.open(goal.id) }.padding(vertical = Space.sm),
            ) {
                val tone = ui.words.tone(goal, r)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Behind { Text(goal.title, style = MaterialTheme.typography.titleSmall, color = c.labelPrimary) }
                    Behind {
                        Text(
                            ui.words.verdict(goal, r),
                            style = MaterialTheme.typography.labelLarge,
                            color =
                                when (tone) {
                                    Tone.GOOD -> c.success
                                    Tone.LATE -> c.warn
                                    Tone.QUIET -> c.labelTertiary
                                },
                            textAlign = TextAlign.End,
                        )
                    }
                }
                val status = ui.words.status(goal, r)
                if (status.isNotEmpty()) Behind { Text(status, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary) }
                GoalStrip(goal, r, span)
            }
        }
    }
    SpanAxis(span, ui.words.look.short(span.from), ui.words.look.short(span.to))
}

/** Words that stand on the today line hide it behind them. */
@Composable
private fun Behind(content: @Composable () -> Unit) {
    Box(Modifier.widthIn(max = 220.dp).rubOut().padding(end = Space.xs)) { content() }
}

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

@Composable
private fun Worked(ui: GoalsUi) {
    val zone = ZoneId.systemDefault()
    val lines =
        ui.open.flatMap { it.log }.filter { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() == ui.today }.sortedBy { it.at }
    MoneySection(stringResource(R.string.goals_today)) {
        if (lines.isEmpty()) MoneyText(stringResource(R.string.goals_today_none))
        lines.forEach { LogRow(CLOCK.format(Instant.ofEpochMilli(it.at).atZone(zone)), it) }
        MoneyNote(share(ui))
    }
}

@Composable
internal fun LogRow(
    at: String,
    line: LogLine,
) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(vertical = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Text(at, Modifier.widthIn(min = 56.dp), style = MaterialTheme.typography.bodyMedium, color = c.labelTertiary)
        Text(line.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = if (line.tone == LogTone.BAD) c.warn else c.labelPrimary)
    }
}

@Composable
private fun Ended(
    ui: GoalsUi,
    act: GoalActions,
) {
    if (ui.ended.isEmpty()) return
    var shown by rememberSaveable { mutableStateOf(false) }
    val done = ui.ended.count { it.state == GoalState.DONE }
    val parts =
        listOfNotNull(
            done.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.goals_ended_done, it, it) },
            (ui.ended.size - done).takeIf { it > 0 }?.let { pluralStringResource(R.plurals.goals_ended_dropped, it, it) },
        )
    Column(Modifier.padding(top = Space.xl)) {
        MoneyLine(
            parts.mapIndexed { i, p -> if (i == 0) p else p.replaceFirstChar { it.lowercase(LocalConfiguration.current.locales[0]) } }.joinToString(", "),
            action = stringResource(if (shown) R.string.goals_hide else R.string.goals_show),
            onAction = { shown = !shown },
            onClick = { shown = !shown },
            last = !shown,
        )
        if (shown) {
            ui.ended.sortedByDescending { it.endedOn }.forEachIndexed { i, g ->
                MoneyLine(
                    g.title,
                    g.endedOn?.let { stringResource(if (g.state == GoalState.DONE) R.string.goals_ended_on else R.string.goals_dropped_on, ui.words.look.day(it)) },
                    onClick = { act.open(g.id) },
                    last = i == ui.ended.lastIndex,
                )
            }
            MoneyNote(stringResource(R.string.goals_ended_note))
        }
    }
}
