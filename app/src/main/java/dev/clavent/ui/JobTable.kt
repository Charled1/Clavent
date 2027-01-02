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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.automation.*
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.*
import dev.clavent.ui.home.hourAt
import dev.clavent.ui.theme.*
import dev.clavent.ui.theme.rubOut
import dev.clavent.ui.theme.rubOutLayer
import java.time.*
import java.time.format.DateTimeFormatter

private val clock = DateTimeFormatter.ofPattern("HH:mm")
private const val DAY_S = 86_400

@Composable
internal fun JobTable(
    day: JobDay,
    running: String?,
    actions: (AgentTask) -> JobActions,
) {
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0]
    val now = day.now.toLocalTime()

    fun at(time: LocalTime) = hourAt(time, time.format(clock), locale.language == "tr")
    val next = day.next
    MoneyHeadline(
        when {
            next != null && next.second.toLocalDate() == day.now.toLocalDate() ->
                stringResource(R.string.jd_next, at(next.second.toLocalTime()), next.first.name)
            next != null -> stringResource(R.string.jd_later, next.second.format(DateTimeFormatter.ofPattern("d MMMM", locale)), at(next.second.toLocalTime()), next.first.name)
            day.rows.isEmpty() && day.paused.isEmpty() && day.mine.isEmpty() -> stringResource(R.string.jobs_none)
            else -> stringResource(R.string.jd_none)
        },
    )
    MoneyText(if (day.today.isEmpty()) stringResource(R.string.jd_stats_none) else stringResource(R.string.jd_stats, day.today.size))
    day.today.firstOrNull { it.state == TaskRunState.FAILED }?.let {
        val time = Instant.ofEpochMilli(it.startedAt ?: it.createdAt).atZone(ZoneId.systemDefault()).toLocalTime()
        MoneyNote(stringResource(R.string.jd_error, at(time), it.result?.takeIf(String::isNotBlank)?.lineSequence()?.first() ?: it.request.name))
    }
    val c = Cp.colors
    Column(Modifier.padding(top = Space.lg)) {
        day.rows.forEach { row ->
            val task = row.task
            val act = actions(task)
            val schedule = task.trigger.describe(locale) { id, args -> context.getString(id, *args.toTypedArray()) }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).semantics { contentDescription = task.name }.clickable(onClick = act.onEdit), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(.42f).padding(vertical = Space.sm, horizontal = Space.xs)) {
                    Text(task.name, style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary)
                    Text(
                        if (running == task.id) stringResource(R.string.jd_running) else schedule,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.labelTertiary,
                    )
                    jobSkipRes(task.lastSkipReason)?.let { Text(stringResource(it), color = c.warn) }
                }
                Box(Modifier.weight(.58f).fillMaxHeight().rubOutLayer(), contentAlignment = Alignment.CenterEnd) {
                    val event = task.trigger.type in listOf("notification", "event")
                    Canvas(Modifier.fillMaxSize()) {
                        fun x(t: LocalTime) = axis(t.toSecondOfDay(), DAY_S, size.width - 5.dp.toPx(), 5.dp.toPx())
                        drawLine(c.accent, Offset(x(now), 0f), Offset(x(now), size.height), 1.dp.toPx())
                        if (event) {
                            drawLine(
                                c.labelTertiary,
                                Offset(0f, center.y),
                                Offset(size.width, center.y),
                                2.dp.toPx(),
                                StrokeCap.Round,
                                PathEffect.dashPathEffect(floatArrayOf(1f, 6.dp.toPx())),
                            )
                        }
                        row.marks.forEach {
                            val point = Offset(x(it.time), center.y)
                            val color =
                                when (it.state) {
                                    TaskRunState.FAILED -> c.warn
                                    TaskRunState.SUCCEEDED -> c.success
                                    TaskRunState.RUNNING -> c.accent
                                    else -> c.labelTertiary
                                }
                            if (task.trigger.type == "interval" && it.state != TaskRunState.FAILED) {
                                val half = Offset(0f, 7.dp.toPx())
                                drawLine(color, point - half, point + half, 2.dp.toPx(), StrokeCap.Round)
                            } else if (it.state == TaskRunState.FAILED || it.state == null) {
                                drawCircle(c.bgBase, 3.dp.toPx(), point)
                                drawCircle(color, 3.dp.toPx(), point, style = Stroke(2.dp.toPx()))
                            } else {
                                drawCircle(color, 4.dp.toPx(), point)
                            }
                        }
                    }
                    if (!event && row.marks.isEmpty()) {
                        Text(
                            stringResource(R.string.jd_absent),
                            Modifier.rubOut(),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.labelTertiary,
                        )
                    }
                }
                JobMenu(act)
            }
            HorizontalDivider(color = c.border)
        }
        if (day.rows.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(end = 48.dp)) {
                Spacer(Modifier.weight(.42f))
                val measure = rememberTextMeasurer()
                val style = MaterialTheme.typography.bodySmall.copy(color = c.labelTertiary)
                val hour = measure.measure(now.format(clock), style.copy(color = c.labelPrimary))
                val axisHeight = with(LocalDensity.current) { hour.size.height.toDp() }
                Canvas(Modifier.weight(.58f).height(axisHeight)) {
                    val pad = 5.dp.toPx()
                    val x = axis(now.toSecondOfDay(), DAY_S, size.width - pad, pad)
                    val left = (x - hour.size.width / 2f).coerceIn(0f, (size.width - hour.size.width).coerceAtLeast(0f))
                    drawText(hour, topLeft = Offset(left, 0f))
                    for (h in listOf(0, 24, 18)) {
                        val label = measure.measure(h.toString().padStart(2, '0'), style)
                        val start =
                            (axis(h, 24, size.width - pad, pad) - label.size.width / 2f)
                                .coerceIn(0f, (size.width - label.size.width).coerceAtLeast(0f))
                        if (start + label.size.width + pad < left || start > left + hour.size.width + pad) {
                            if (h != 18 || start + 2 * label.size.width + pad < size.width) {
                                drawText(label, topLeft = Offset(start, 0f))
                            }
                        }
                    }
                }
            }
        }
    }
    if (day.findings.isNotEmpty()) {
        MoneySection(stringResource(R.string.jd_find)) {
            day.findings.forEach { task ->
                val stamp = Instant.ofEpochMilli(task.lastRunAt).atZone(ZoneId.systemDefault())
                val time = if (stamp.toLocalDate() == day.now.toLocalDate()) stamp.format(clock) else stamp.format(DateTimeFormatter.ofPattern("d MMM HH:mm", locale))
                MoneyLine(
                    jobLastText(task).orEmpty(),
                    listOf(time, task.name).joinToString(", "),
                    action = stringResource(R.string.jd_open),
                    onAction = actions(task).onEdit,
                )
            }
        }
    }
    for ((id, jobs) in listOf(R.string.jd_paused to day.paused, R.string.jd_agent to day.mine)) {
        if (jobs.isEmpty()) continue
        var expanded by remember(id) { mutableStateOf(false) }
        MoneyLine(
            stringResource(id, jobs.size),
            action = stringResource(if (expanded) R.string.jd_collapse else R.string.jd_show),
            onAction = { expanded = !expanded },
        )
        if (expanded) jobs.forEach { InstalledJob(it, running == it.id, actions(it)) }
    }
}
