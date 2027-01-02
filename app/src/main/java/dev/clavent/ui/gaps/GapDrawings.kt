package dev.clavent.ui.gaps

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.memory.Gap
import dev.clavent.memory.GapStanding
import dev.clavent.memory.GapWay
import dev.clavent.ui.memory.MemoryClock
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

/** Where today stands, from the right edge. */
private val TODAY = 10.dp
private val BRANCH_Y = 11.dp
private val TRUNK_X = 12.dp
private val WAY_X = 40.dp

/** How a gap stands, in a word or two, and its colour. */
@Composable
internal fun standingWord(standing: GapStanding): Pair<String, Color> {
    val c = Cp.colors
    return when (standing) {
        GapStanding.WORKS -> stringResource(R.string.gap_works) to c.success
        GapStanding.WORKED_ONCE -> stringResource(R.string.gap_worked_once) to c.success
        GapStanding.NEEDS_TOOL -> stringResource(R.string.gap_needs_tool) to c.accentText
        GapStanding.NEEDS_APP -> stringResource(R.string.gap_needs_app) to c.labelSecondary
        GapStanding.NEEDS_USER -> stringResource(R.string.gap_needs_user) to c.warn
        GapStanding.NEVER -> stringResource(R.string.gap_never) to c.labelTertiary
    }
}

/** Every gap a line that runs to today: a ring for a day it could not be done, a dot for one it could. */
@Composable
internal fun GapLinesChart(
    gaps: List<Gap>,
    clock: MemoryClock,
    from: Long,
    onOpen: (Gap) -> Unit,
) {
    val c = Cp.colors
    Column(Modifier.fillMaxWidth().padding(top = Space.lg)) {
        Column(Modifier.fillMaxWidth().drawBehind { today(c.labelPrimary) }) {
            gaps.forEach { GapLine(it, clock.nowMs, from) { onOpen(it) } }
        }
        Row(Modifier.fillMaxWidth().padding(top = Space.xs), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(clock.day(from), style = MaterialTheme.typography.labelMedium, color = c.labelTertiary)
            Text(stringResource(R.string.gaps_today), style = MaterialTheme.typography.labelMedium, color = c.labelPrimary)
        }
    }
}

private fun DrawScope.today(color: Color) {
    val x = size.width - TODAY.toPx()
    drawLine(color, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
    drawCircle(color, 3.5.dp.toPx(), Offset(x, 0f))
}

@Composable
private fun GapLine(
    gap: Gap,
    now: Long,
    from: Long,
    onOpen: () -> Unit,
) {
    val c = Cp.colors
    val (word, color) = standingWord(gap.standing)
    val spoken = stringResource(R.string.gap_line_spoken, gap.misses.size, gap.hits.size)
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).padding(top = Space.md)) {
        Row(Modifier.fillMaxWidth().padding(end = TODAY * 2), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(gap.name, Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
            Text(word, Modifier.alignByBaseline(), style = MaterialTheme.typography.bodySmall, color = color)
        }
        Canvas(Modifier.fillMaxWidth().height(26.dp).semantics { contentDescription = spoken }) {
            val y = size.height / 2
            val left = 7.dp.toPx()
            val right = size.width - TODAY.toPx()

            fun x(at: Long) = axis(at, (now - from).coerceAtLeast(1), right, left, from, clip = true)
            val misses = gap.misses.filter { it >= from }.map(::x)
            val hits = gap.hits.filter { it >= from }.map(::x)
            val start = (misses + hits).minOrNull() ?: left
            drawLine(c.borderStrong, Offset(start, y), Offset(right, y), 1.5.dp.toPx())
            gap.worksSince?.let { since ->
                val at = x(since)
                drawLine(c.success, Offset(at, y), Offset(right, y), 2.5.dp.toPx())
                drawLine(c.success, Offset(at, y - 9.dp.toPx()), Offset(at, y + 9.dp.toPx()), 2.5.dp.toPx(), StrokeCap.Round)
            }
            misses.forEach {
                drawCircle(c.bgBase, 5.dp.toPx(), Offset(it, y))
                drawCircle(c.warn, 5.dp.toPx(), Offset(it, y), style = Stroke(2.dp.toPx()))
            }
            hits.forEach { drawCircle(c.success, 4.5.dp.toPx(), Offset(it, y)) }
        }
    }
}

/** An empty book: three lines nothing stands on yet. */
@Composable
internal fun EmptyGapLines() {
    val c = Cp.colors
    Canvas(Modifier.fillMaxWidth().padding(top = Space.lg).height(96.dp)) {
        today(c.labelTertiary)
        repeat(EMPTY_LINES) { i ->
            val y = size.height * (i + 1) / (EMPTY_LINES + 1)
            drawLine(c.border, Offset(0f, y), Offset(size.width - TODAY.toPx(), y), 1.5.dp.toPx())
        }
    }
}

private const val EMPTY_LINES = 3

/** The ways that were tried, each ending at a wall; the dotted one is the way that is missing. */
@Composable
internal fun DeadEnds(
    tried: List<GapWay>,
    missing: String,
    lacks: String,
    lacksColor: Color,
) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().padding(top = Space.lg).drawBehind {
            val x = TRUNK_X.toPx()
            drawCircle(c.accent, 11.dp.toPx(), Offset(x, 11.dp.toPx()))
            for (side in listOf(-4, 4)) {
                val eye = Offset(x + side.dp.toPx(), 11.dp.toPx())
                drawLine(c.onAccent, eye - Offset(0f, 2.5.dp.toPx()), eye + Offset(0f, 2.5.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
            }
        }.padding(top = 22.dp),
    ) {
        tried.forEach { way ->
            Way(Line(c.borderStrong, c.warn), trunk = c.borderStrong) {
                Text(way.how, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
                if (way.stop.isNotBlank()) Text(way.stop, style = MaterialTheme.typography.bodySmall, color = c.warn)
            }
        }
        Way(Line(lacksColor, lacksColor, missing = true), trunk = null) {
            Text(missing, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
            Text(lacks, style = MaterialTheme.typography.bodySmall, color = lacksColor)
        }
    }
}

private class Line(val color: Color, val end: Color, val missing: Boolean = false)

/** One branch off the trunk; [trunk] goes on below it unless this is the last one. */
@Composable
private fun Way(
    line: Line,
    trunk: Color?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val ground = Cp.colors.bgBase
    val stem = Cp.colors.borderStrong
    Column(
        Modifier.fillMaxWidth().drawBehind {
            val x = TRUNK_X.toPx()
            val y = BRANCH_Y.toPx() + Space.sm.toPx()
            val bend = 8.dp.toPx()
            val right = size.width - TODAY.toPx()
            drawLine(stem, Offset(x, 0f), Offset(x, if (trunk == null) y - bend else size.height), 2.dp.toPx())
            val path =
                Path().apply {
                    moveTo(x, y - bend)
                    quadraticTo(x, y, x + bend, y)
                    lineTo(right, y)
                }
            val dots = if (line.missing) PathEffect.dashPathEffect(floatArrayOf(1f, 7.dp.toPx())) else null
            drawPath(path, line.color, style = Stroke((if (line.missing) 3 else 2).dp.toPx(), cap = StrokeCap.Round, pathEffect = dots))
            if (line.missing) {
                drawCircle(ground, 7.dp.toPx(), Offset(right, y))
                drawCircle(line.end, 6.dp.toPx(), Offset(right, y), style = Stroke(3.dp.toPx()))
            } else {
                drawLine(line.end, Offset(right, y - 9.dp.toPx()), Offset(right, y + 9.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
            }
        }.padding(start = WAY_X, end = Space.xl, top = Space.sm + BRANCH_Y + Space.sm, bottom = Space.sm),
        content = content,
    )
}
