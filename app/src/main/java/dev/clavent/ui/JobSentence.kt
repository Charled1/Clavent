package dev.clavent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.*
import dev.clavent.ui.theme.*
import androidx.compose.ui.draw.drawBehind
import dev.clavent.automation.*
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.TextStyle

private enum class Word { DAYS, TIME, REQUEST, DELIVERY, CONDITION }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JobSentence(
    state: TaskEditorState,
    runs: List<QueuedTaskRun>,
    onSave: (AgentTask) -> Unit,
    onRun: (() -> Unit)?,
    onToggle: ((Boolean) -> Unit)?,
    more: () -> Unit,
) {
    var open by remember { mutableStateOf<Word?>(null) }
    val c = Cp.colors
    val locale = LocalContext.current.resources.configuration.locales[0]
    val weekdays = (1..5).toList()
    val days = when {
        state.type == "daily" -> stringResource(R.string.jd_every)
        state.days.sorted() == weekdays -> stringResource(R.string.jd_week)
        state.days.isEmpty() -> stringResource(R.string.trig_weekly)
        else -> state.days.joinToString(", ") { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, locale) }
    }
    val feed = state.delivery == AgentTask.DELIVER_FEED
    val delivery = stringResource(if (feed) R.string.jd_feed else R.string.jd_notify)
    @Composable fun part(text: String, word: Word? = null) {
        val mod = if (word == null) Modifier else Modifier.clickable { open = word.takeUnless { open == it } }
            .drawBehind {
                drawLine(c.accent, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())))
            }
        Text(text, mod, style = MaterialTheme.typography.headlineSmall, color = if (word == null) c.labelPrimary else c.accentText)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        part(days, Word.DAYS)
        part(stringResource(R.string.jd_at))
        part(state.time, Word.TIME)
        part(stringResource(R.string.jd_then))
        part(state.prompt.ifBlank { stringResource(R.string.jd_prompt) } + stringResource(R.string.jd_comma), Word.REQUEST)
        part(stringResource(R.string.jd_send))
        part(delivery, Word.DELIVERY)
        part(stringResource(R.string.jd_end))
    }
    when (open) {
        Word.DAYS -> {
            MoneyGo(stringResource(R.string.jd_every), Modifier) { state.type = "daily"; open = null }
            MoneyGo(stringResource(R.string.jd_week), Modifier) { state.type = "weekly"; state.days = weekdays; open = null }
            FlowRow {
                DayOfWeek.values().forEach { day ->
                    val selected = state.type == "daily" || day.value in state.days
                    Text(day.getDisplayName(TextStyle.SHORT, locale), Modifier.clickable {
                        val current = if (state.type == "daily") (1..7).toList() else state.days
                        state.type = "weekly"
                        state.days = if (selected) current - day.value else current + day.value
                    }.padding(Space.md), color = if (selected) c.accentText else c.labelTertiary)
                }
            }
            TriggerError(state.error)
        }
        Word.TIME -> {
            MoneyNote(stringResource(R.string.jd_time))
            val time = runCatching { LocalTime.parse(state.time) }.getOrDefault(LocalTime.MIDNIGHT)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                for (hours in listOf(true, false)) {
                    if (!hours) Text(":", style = MaterialTheme.typography.headlineMedium, color = c.labelPrimary)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        for (delta in -1L..1L) {
                            val candidate = if (hours) time.plusHours(delta) else time.plusMinutes(delta)
                            val value = if (hours) candidate.hour else candidate.minute
                            Text(value.toString().padStart(2, '0'), Modifier.clickable {
                                state.time = candidate.toString()
                                if (delta == 0L) open = null
                            }.padding(horizontal = Space.xxl, vertical = Space.sm),
                                color = if (delta == 0L) c.labelPrimary else c.labelTertiary,
                                style = if (delta == 0L) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
        Word.REQUEST -> OutlinedTextField(state.prompt, state::onPromptChange, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.jd_prompt)) })
        Word.DELIVERY -> {
            MoneyGo(stringResource(R.string.jd_notify), Modifier) { state.delivery = AgentTask.DELIVER_NOTIFY; open = null }
            MoneyGo(stringResource(R.string.jd_feed), Modifier) { state.delivery = AgentTask.DELIVER_FEED; open = null }
        }
        else -> Unit
    }
    Text(state.condition.ifBlank { stringResource(R.string.jd_condition) }, Modifier.clickable {
        open = if (open == Word.CONDITION) null else Word.CONDITION
    }.padding(vertical = Space.md), color = c.accentText)
    if (open == Word.CONDITION) OutlinedTextField(state.condition, { state.condition = it }, Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.task_section_condition)) })
    val history = runs.filter { it.state != TaskRunState.QUEUED }.take(14).reversed()
    if (history.isEmpty()) {
        if (state.initial.lastRunAt == 0L) MoneyNote(stringResource(R.string.jd_empty))
    } else MoneySection(stringResource(R.string.jd_last, history.size)) {
        Canvas(Modifier.fillMaxWidth().height(32.dp)) {
            val step = size.width / 14
            history.forEachIndexed { i, run ->
                val point = Offset(step * (i + .5f), center.y)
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
    state.initial.lastResult?.let { MoneySection(stringResource(R.string.jd_result)) { MoneyText(it) } }
    FlowRow(Modifier.padding(top = Space.lg), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        CpButton(stringResource(R.string.save), { onSave(state.build()) }, enabled = state.canSave)
        if (onRun != null) CpButton(stringResource(R.string.jd_try), onRun, primary = false, enabled = state.build() == state.initial)
        if (onToggle != null) MoneyGo(stringResource(if (state.initial.enabled) R.string.jd_pause else R.string.jd_resume), Modifier) {
            onToggle(!state.initial.enabled)
        }
    }
    MoneyGo(stringResource(R.string.jd_more), Modifier, onClick = more)
}
