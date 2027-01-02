package dev.clavent.ui.owntools

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.tools.own.OwnRun
import dev.clavent.tools.own.OwnTool
import dev.clavent.tools.own.OwnTry
import dev.clavent.ui.memory.MemoryClock
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

/** What a phone tool is to the user: the place it reads from or writes to. */
@StringRes
internal fun doorWord(tool: String): Int =
    WORDS[tool] ?: when (tool.substringBefore('_')) {
        "budget" -> R.string.own_door_budget
        "file", "document" -> R.string.own_door_files
        "gallery", "image" -> R.string.own_door_photos
        "goal" -> R.string.own_door_goals
        "health" -> R.string.own_door_health
        "market", "fund", "price" -> R.string.own_door_prices
        "notif" -> R.string.own_door_notifications
        "sports" -> R.string.own_door_sports
        else -> R.string.own_door_other
    }

private val WORDS =
    mapOf(
        "budget_add" to R.string.own_door_budget_add,
        "calendar_add" to R.string.own_door_calendar_add,
        "notify_user" to R.string.own_door_notify,
        "archive_search" to R.string.own_door_archive,
        "saved_search" to R.string.own_door_archive,
        "calendar_events" to R.string.own_door_calendar,
        "call_log_read" to R.string.own_door_calls,
        "contact_find" to R.string.own_door_contacts,
        "deposit_list" to R.string.own_door_invest,
        "portfolio_status" to R.string.own_door_invest,
        "device_info" to R.string.own_door_device,
        "site_api_call" to R.string.own_door_site,
        "sms_read" to R.string.own_door_sms,
        "task_list" to R.string.own_door_tasks,
        "usage_stats" to R.string.own_door_usage,
    )

/** Reading these asks the internet through the app, so "internet" is not a closed way for such a tool. */
private val ONLINE = setOf(R.string.own_door_site, R.string.own_door_prices, R.string.own_door_sports)

/** The tool as a box (maketler-9): what goes in on the left, what comes out on the right, and the ways that end at a wall. */
@Composable
internal fun ToolBox(tool: OwnTool) {
    val c = Cp.colors
    val given = listOf(R.string.own_door_given).filter { tool.inputs.isNotEmpty() }
    val from = (given + tool.reads.map(::doorWord)).distinct()
    val to = (listOf(R.string.own_door_result) + tool.writes.map(::doorWord)).distinct()
    val lines = (tool.code.trim() + "\n" + tool.check.trim()).lines().size
    Row(Modifier.fillMaxWidth().padding(top = Space.lg), verticalAlignment = Alignment.CenterVertically) {
        Doors(from, c.accent, Modifier.weight(1f))
        Column(
            Modifier.weight(BOX_WEIGHT).border(2.dp, c.accent, Radius.panel).padding(horizontal = Space.sm, vertical = Space.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(tool.name, style = MaterialTheme.typography.titleMedium, color = c.labelPrimary, textAlign = TextAlign.Center)
            Text(
                pluralStringResource(R.plurals.own_lines, lines, lines),
                Modifier.padding(top = Space.xs),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
            )
        }
        Doors(to, c.success, Modifier.weight(1f).padding(start = Space.xs))
    }
    val shut = listOf(R.string.own_shut_web).filter { from.none { door -> door in ONLINE } } + listOf(R.string.own_shut_messages, R.string.own_shut_pay, R.string.own_shut_delete)
    Row(Modifier.fillMaxWidth().padding(top = Space.md)) {
        shut.forEach { word ->
            Text(
                stringResource(word),
                Modifier.weight(1f).drawBehind { wall(c.labelTertiary) }.padding(top = 26.dp),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private const val BOX_WEIGHT = 1.15f

/** A way that comes up towards the box and stops. */
private fun DrawScope.wall(color: Color) {
    val x = size.width / 2
    drawLine(color, Offset(x, 22.dp.toPx()), Offset(x, 6.dp.toPx()), 2.dp.toPx())
    drawLine(color, Offset(x - 12.dp.toPx(), 4.dp.toPx()), Offset(x + 12.dp.toPx(), 4.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
}

/** The doors on one side, each over its arrow; both sides point the way things go, from left to right. */
@Composable
private fun Doors(
    words: List<Int>,
    color: Color,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.md)) {
        words.forEach { word ->
            Text(
                stringResource(word),
                Modifier.fillMaxWidth().drawBehind {
                    val y = size.height - 4.dp.toPx()
                    val end = size.width - 3.dp.toPx()
                    val head = 5.dp.toPx()
                    drawLine(color, Offset(0f, y), Offset(end, y), 2.dp.toPx(), StrokeCap.Round)
                    drawLine(color, Offset(end - head, y - head), Offset(end, y), 2.dp.toPx(), StrokeCap.Round)
                    drawLine(color, Offset(end - head, y + head), Offset(end, y), 2.dp.toPx(), StrokeCap.Round)
                }.padding(end = Space.xs, bottom = Space.md),
                style = MaterialTheme.typography.bodyMedium,
                color = Cp.colors.labelPrimary,
            )
        }
    }
}

/** The trials the tool passed before it was brought here: a full square and what kind of job it was. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Trials(tries: List<OwnTry>) {
    val c = Cp.colors
    FlowRow(
        Modifier.fillMaxWidth().padding(top = Space.md),
        horizontalArrangement = Arrangement.spacedBy(Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        tries.forEach { t ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Canvas(Modifier.size(14.dp)) { square(t.ok, c.success, c.warn) }
                Text(t.name, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
            }
        }
    }
}

internal fun DrawScope.square(
    ok: Boolean,
    good: Color,
    bad: Color,
) {
    val round = CornerRadius(4.dp.toPx())
    if (ok) return drawRoundRect(good, cornerRadius = round)
    val line = 2.dp.toPx()
    drawRoundRect(bad, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), round, style = Stroke(line))
}

/** The last jobs as squares in one row, the newest on the right; an empty one is a job that did not work out. */
@Composable
internal fun RunMarks(runs: List<OwnRun>) {
    if (runs.isEmpty()) return
    val c = Cp.colors
    val last = runs.takeLast(MARKS)
    val spoken = stringResource(R.string.own_runs_spoken, last.count { it.ok }, last.size)
    Row(
        Modifier.padding(top = Space.xs, bottom = Space.md).semantics(mergeDescendants = true) { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        last.forEach { run -> Canvas(Modifier.size(12.dp)) { square(run.ok, c.success, c.warn) } }
    }
}

private const val MARKS = 18

/** Every job as a bar as high as it took long; an empty bar did not work out, a dotted line is a new version. */
@Composable
internal fun RunBars(
    all: List<OwnRun>,
    clock: MemoryClock,
) {
    val runs = all.takeLast(BARS)
    if (runs.isEmpty()) return
    val c = Cp.colors
    val spoken = stringResource(R.string.own_runs_spoken, runs.count { it.ok }, runs.size)
    val top = runs.maxOf { it.ms }.coerceAtLeast(1)
    Column(Modifier.fillMaxWidth().padding(top = Space.lg)) {
        Text(stringResource(R.string.own_seconds, seconds(top, clock)), style = MaterialTheme.typography.labelMedium, color = c.labelTertiary)
        Canvas(Modifier.fillMaxWidth().height(112.dp).semantics { contentDescription = spoken }) {
            val base = size.height - 1.dp.toPx()
            val step = size.width / BARS
            val wide = step * BAR_SHARE
            val line = 2.dp.toPx()
            drawLine(c.borderStrong, Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
            runs.forEachIndexed { i, run ->
                val x = axis(i, BARS, size.width) + (step - wide) / 2
                val high = axis(run.ms, top, base - 8.dp.toPx()).coerceAtLeast(4.dp.toPx())
                if (run.ok) {
                    drawRoundRect(c.success, Offset(x, base - high), Size(wide, high), CornerRadius(2.dp.toPx()))
                } else {
                    drawRoundRect(c.warn, Offset(x + line / 2, base - high), Size(wide - line, high), CornerRadius(3.dp.toPx()), style = Stroke(line))
                }
                if (i > 0 && runs[i - 1].version != run.version) {
                    val dots = PathEffect.dashPathEffect(floatArrayOf(1f, 6.dp.toPx()))
                    drawLine(c.accent, Offset(step * i, 0f), Offset(step * i, base), line, StrokeCap.Round, dots)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = Space.xs), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(runs.first().at, runs.last().at).map(clock::day).distinct().forEach {
                Text(it, style = MaterialTheme.typography.labelMedium, color = c.labelTertiary)
            }
        }
    }
}

private const val BARS = 20
private const val BAR_SHARE = 0.62f
private const val MS = 1_000.0

/** Under ten seconds with one digit after the point, the way the user's language writes it. */
internal fun seconds(
    ms: Long,
    clock: MemoryClock,
): String = String.format(clock.locale, if (ms < 10 * MS) "%.1f" else "%.0f", ms / MS)
