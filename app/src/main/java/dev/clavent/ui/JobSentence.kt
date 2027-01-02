package dev.clavent.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.EventKinds
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.Schedule
import dev.clavent.automation.TaskOrigin
import dev.clavent.automation.TaskRunState
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.SayField
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordChoices
import dev.clavent.ui.theme.WordSentence
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

/** What starts a job, as the user picks it. */
internal enum class JobWhen(val label: Int, val type: String, val event: String? = null) {
    EVERY_DAY(R.string.jd_every, "daily"),
    WEEKDAYS(R.string.jd_week, "weekly"),
    DAYS(R.string.jd_days, "weekly"),
    INTERVAL(R.string.jd_each, "interval"),
    ONCE(R.string.trig_once, "once"),
    NOTICE(R.string.trig_event_notification, "notification"),
    APP(R.string.jd_app, "event", EventKinds.APP_FOREGROUND),
    CHARGING(R.string.trig_event_charging, "event", EventKinds.CHARGING),
    SCREEN_ON(R.string.trig_event_screen_on, "event", EventKinds.SCREEN_ON),
    SCREEN_OFF(R.string.trig_event_screen_off, "event", EventKinds.SCREEN_OFF),
    NETWORK(R.string.jd_net, "event", EventKinds.NETWORK),
    BY_HAND(R.string.jd_me, "manual"),
}

private val WORK_DAYS = (1..5).toList()

internal val TaskEditorState.starts: JobWhen
    get() =
        when (type) {
            "daily" -> JobWhen.EVERY_DAY
            "weekly" -> if (days.sorted() == WORK_DAYS) JobWhen.WEEKDAYS else JobWhen.DAYS
            "interval" -> JobWhen.INTERVAL
            "once" -> JobWhen.ONCE
            "event" -> JobWhen.entries.firstOrNull { it.event != null && it.event == eventKind } ?: JobWhen.NOTICE
            "notification" -> JobWhen.NOTICE
            else -> JobWhen.BY_HAND
        }

/** Another start. What only the old one had goes with it: a plain reminder has a moment, chosen days are the user's to choose. */
internal fun TaskEditorState.startOn(choice: JobWhen) {
    if (choice == starts) return
    if (choice == JobWhen.WEEKDAYS) days = WORK_DAYS
    if (choice == JobWhen.DAYS) days = emptyList()
    if (choice != JobWhen.ONCE) remindOnly = false
    type = choice.type
    choice.event?.let { eventKind = it }
}

private enum class Part { WHEN, REQUEST, DELIVERY, WORDS, CONDITION, NAME }

@Composable
internal fun JobSentence(
    state: TaskEditorState,
    runs: List<QueuedTaskRun>,
    onSave: (AgentTask) -> Unit,
    onRun: (() -> Unit)?,
    onToggle: ((Boolean) -> Unit)?,
) {
    var open by remember { mutableStateOf(Part.REQUEST.takeIf { state.prompt.isBlank() }) }
    val flip = { part: Part -> open = part.takeUnless { it == open } }
    Column {
        Saying(state, flip)
        Changing(state, open, flip) { open = null }
        TriggerError(state.error)
        Around(state, open, flip)
        if (TaskOrigin.isAgent(state.initial)) JobLimits(state)
        JobPast(state.initial, runs)
        JobDoing(state, onSave, onRun, onToggle)
    }
}

/** The whole job in one sentence; its own words are what can be changed. */
@Composable
private fun Saying(
    state: TaskEditorState,
    flip: (Part) -> Unit,
) {
    val starts = state.starts
    val at = SentenceWord(whenWords(state)) { flip(Part.WHEN) }
    val ask = SentenceWord(shortAsk(state.prompt).ifBlank { stringResource(R.string.jd_prompt) }) { flip(Part.REQUEST) }
    val send = SentenceWord(stringResource(deliveryRes(state))) { flip(Part.DELIVERY) }
    val app = SentenceWord(appWords(state)) { state.picker = "app" }
    val (template, words) =
        when (starts) {
            JobWhen.EVERY_DAY, JobWhen.WEEKDAYS, JobWhen.DAYS ->
                R.string.jd_say_timed to listOf(at, SentenceWord(state.time) { state.picker = "time" }, ask, send)
            JobWhen.ONCE ->
                (if (state.remindOnly) R.string.jd_say_remind else R.string.jd_say_timed) to
                    listOf(at, SentenceWord(state.onceTime) { state.picker = "onceTime" }, ask, send)
            JobWhen.NOTICE -> {
                val what = if (state.contains.isBlank()) stringResource(R.string.jd_notice_any) else stringResource(R.string.jd_notice_with, state.contains.trim())
                R.string.jd_say_notice to listOf(app, SentenceWord(what) { flip(Part.WORDS) }, ask, send, at)
            }
            JobWhen.APP -> R.string.jd_say_app to listOf(app, at, ask, send)
            else -> R.string.jd_say_when to listOf(at, ask, send)
        }
    WordSentence(
        stringResource(template),
        words,
        MaterialTheme.typography.headlineSmall,
        Modifier.padding(top = Space.md, bottom = Space.lg),
        Cp.colors.labelPrimary,
    )
}

@Composable
private fun whenWords(state: TaskEditorState): String {
    val locale = LocalContext.current.resources.configuration.locales[0]
    return when (state.starts) {
        JobWhen.DAYS ->
            state.days.sorted().joinToString(", ") { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, locale) }
                .ifBlank { stringResource(R.string.jd_days) }
        JobWhen.INTERVAL -> {
            val m = state.minutes
            if (m % HOUR == 0) pluralStringResource(R.plurals.jd_each_hours, m / HOUR, m / HOUR) else pluralStringResource(R.plurals.jd_each_minutes, m, m)
        }
        JobWhen.ONCE -> dayWords(state.date)
        JobWhen.NOTICE -> stringResource(R.string.jd_comes)
        JobWhen.APP -> stringResource(R.string.jd_opens)
        else -> stringResource(state.starts.label)
    }
}

@Composable
private fun appWords(state: TaskEditorState): String {
    val context = LocalContext.current
    val name = remember(state.pkg) { state.pkg?.let { appLabel(context, it) } }
    return if (state.starts == JobWhen.APP) {
        name ?: stringResource(R.string.jd_some_app)
    } else {
        name?.let { stringResource(R.string.jd_from_app, it) } ?: stringResource(R.string.jd_from_any)
    }
}

private fun appLabel(
    context: Context,
    pkg: String,
): String = runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)

private fun deliveryRes(state: TaskEditorState): Int =
    when {
        state.starts == JobWhen.ONCE && state.remindOnly -> R.string.jd_only_remind
        state.delivery == AgentTask.DELIVER_FEED -> R.string.jd_feed
        else -> R.string.jd_notify
    }

/** A long request keeps its beginning in the sentence; the field below holds all of it. */
internal fun shortAsk(prompt: String): String {
    val line = prompt.trim().replace(Regex("\\s+"), " ").trimEnd('.', ',', ';')
    return if (line.length <= MAX_ASK) line else line.take(MAX_ASK).substringBeforeLast(' ').trimEnd(',', '.', ';') + "…"
}

/** "26 Aralık", with the year only when it is another one. */
@Composable
internal fun dayWords(day: LocalDate): String {
    val locale = LocalContext.current.resources.configuration.locales[0]
    return day.format(DateTimeFormatter.ofPattern(if (day.year == LocalDate.now().year) "d MMMM" else "d MMMM yyyy", locale))
}

/** What the tapped word can become. */
@Composable
private fun Changing(
    state: TaskEditorState,
    open: Part?,
    flip: (Part) -> Unit,
    done: () -> Unit,
) {
    when (open) {
        Part.WHEN -> WhenChoices(state, done)
        Part.REQUEST -> SayField(state.prompt, state::onPromptChange, stringResource(R.string.jd_prompt), lines = 2, most = 10)
        Part.WORDS -> SayField(state.contains, { state.contains = it }, stringResource(R.string.jd_notice_hint), most = 1)
        Part.DELIVERY -> {
            val ways = listOfNotNull(R.string.jd_notify, R.string.jd_feed, R.string.jd_only_remind.takeIf { state.starts == JobWhen.ONCE })
            WordChoices(ways.map { stringResource(it) }, ways.indexOf(deliveryRes(state))) {
                state.remindOnly = ways[it] == R.string.jd_only_remind
                if (!state.remindOnly) state.delivery = if (ways[it] == R.string.jd_feed) AgentTask.DELIVER_FEED else AgentTask.DELIVER_NOTIFY
                flip(Part.DELIVERY)
            }
        }
        else -> Unit
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhenChoices(
    state: TaskEditorState,
    done: () -> Unit,
) {
    val locale = LocalContext.current.resources.configuration.locales[0]
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        JobWhen.entries.forEach { choice ->
            CpFilterChip(selected = state.starts == choice, onClick = {
                state.startOn(choice)
                // Those with something more to choose stay open.
                if (choice !in setOf(JobWhen.WEEKDAYS, JobWhen.DAYS, JobWhen.INTERVAL, JobWhen.ONCE)) done()
            }, label = stringResource(choice.label))
        }
    }
    when (state.type) {
        "weekly" ->
            FlowRow(Modifier.padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                DayOfWeek.entries.forEach { day ->
                    val on = day.value in state.days
                    CpFilterChip(
                        selected = on,
                        onClick = { state.days = if (on) state.days - day.value else state.days + day.value },
                        label = day.getDisplayName(TextStyle.SHORT, locale),
                        multi = true,
                    )
                }
            }
        "interval" ->
            FlowRow(Modifier.padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Schedule.intervalChoices(state.minutes).forEach { m ->
                    CpFilterChip(selected = m == state.minutes, onClick = {
                        state.minutes = m
                        done()
                    }, label = intervalLabel(m))
                }
            }
        "once" -> MoneyGo(stringResource(R.string.jd_pick_day), Modifier) { state.picker = "date" }
    }
}

/** What goes with the job but not into its sentence. */
@Composable
private fun Around(
    state: TaskEditorState,
    open: Part?,
    flip: (Part) -> Unit,
) {
    val style = MaterialTheme.typography.bodyLarge
    val gap = Modifier.padding(top = Space.md)
    if (!state.remindOnly) {
        if (state.condition.isBlank()) {
            MoneyGo(stringResource(R.string.jd_condition), Modifier) { flip(Part.CONDITION) }
        } else {
            WordSentence(stringResource(R.string.jd_only_if), listOf(SentenceWord(state.condition.trim()) { flip(Part.CONDITION) }), style, gap)
        }
        if (open == Part.CONDITION) SayField(state.condition, { state.condition = it }, stringResource(R.string.task_condition_hint), Modifier.padding(top = Space.sm))
        if (state.timed) {
            val waits = stringResource(if (state.idleOnly) R.string.jd_waits else R.string.jd_goes_on)
            WordSentence(stringResource(R.string.jd_chatting), listOf(SentenceWord(waits) { state.idleOnly = !state.idleOnly }), style, gap)
        }
        ToolsLine(state.allowed, gap) { state.allowed = it }
        if (state.starts == JobWhen.NOTICE) MoneyNote(stringResource(R.string.task_untrusted_note))
    }
    if (state.finalName.isNotBlank()) {
        WordSentence(stringResource(R.string.jd_name), listOf(SentenceWord(state.finalName) { flip(Part.NAME) }), style, gap)
        if (open == Part.NAME) {
            SayField(state.name, {
                state.name = it
                state.nameTouched = true
            }, stringResource(R.string.mcp_name), Modifier.padding(top = Space.sm), most = 1)
        }
    }
}

/** What a job may do without asking first. */
@Composable
internal fun ToolsLine(
    allowed: List<String>,
    modifier: Modifier = Modifier,
    onChange: (List<String>) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val names = toolNames(allowed, stringResource(R.string.jd_nothing))
    WordSentence(stringResource(R.string.jd_may), listOf(SentenceWord(names) { open = !open }), MaterialTheme.typography.bodyLarge, modifier)
    if (open) ToolChips(allowed, onChange)
}

@Composable
private fun JobPast(
    job: AgentTask,
    runs: List<QueuedTaskRun>,
) {
    val c = Cp.colors
    val history = runs.filter { it.state != TaskRunState.QUEUED }.take(EDITOR_RECENT_RUNS).reversed()
    if (history.isNotEmpty()) {
        MoneySection(stringResource(R.string.jd_last, history.size)) {
            Canvas(Modifier.fillMaxWidth().height(32.dp)) {
                history.forEachIndexed { i, run ->
                    val point = Offset(axis(i + .5f, EDITOR_RECENT_RUNS, size.width), center.y)
                    when (run.state) {
                        TaskRunState.SUCCEEDED -> drawCircle(c.success, 5.dp.toPx(), point)
                        TaskRunState.FAILED -> drawCircle(c.warn, 5.dp.toPx(), point, style = Stroke(2.dp.toPx()))
                        else -> drawCircle(c.labelTertiary, 4.dp.toPx(), point)
                    }
                }
            }
            MoneyText(stringResource(R.string.jd_done, history.count { it.state == TaskRunState.SUCCEEDED }))
            history.lastOrNull { it.state == TaskRunState.FAILED }?.result?.let { MoneyNote(it) }
        }
    }
    job.lastResult?.let { MoneySection(stringResource(R.string.jd_result)) { MoneyText(it) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun JobDoing(
    state: TaskEditorState,
    onSave: (AgentTask) -> Unit,
    onRun: (() -> Unit)?,
    onToggle: ((Boolean) -> Unit)?,
) = FlowRow(Modifier.padding(top = Space.xxl), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
    CpButton(stringResource(R.string.save), { onSave(state.build()) }, enabled = state.canSave)
    if (onRun != null) CpButton(stringResource(R.string.jd_try), onRun, primary = false, enabled = state.build() == state.initial)
    if (onToggle != null) {
        MoneyGo(stringResource(if (state.initial.enabled) R.string.jd_pause else R.string.jd_resume), Modifier) { onToggle(!state.initial.enabled) }
    }
}

private const val HOUR = 60
private const val MAX_ASK = 90
