package dev.clavent.exam.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.exam.Grade
import dev.clavent.exam.Sitting
import dev.clavent.exam.Subject
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpColors
import dev.clavent.ui.theme.Space

/** Sittings that fit beside the names. */
private const val SHOWN = 6
private const val HALF = 180f
private const val DOWN = 90f
private val CELL = 26.dp
private val MARK = 6.dp

/** The jobs from top to bottom, the sittings from left to right: a job that broke shows as a line that changes its mark at the end. */
@Composable
internal fun ExamGrid(
    done: List<Sitting>,
    now: Sitting?,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    val shown = (done + listOfNotNull(now)).takeLast(SHOWN)
    Column(modifier.fillMaxWidth()) {
        Subject.entries.forEach { subject ->
            val name = stringResource(subject.title())
            val last = shown.lastOrNull()?.grade(subject)
            val spoken = last?.let { stringResource(R.string.exam_spoken_last, stringResource(it.word())) } ?: stringResource(R.string.exam_spoken_open)
            val said = stringResource(R.string.exam_spoken, name, spoken)
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 34.dp).clearAndSetSemantics { contentDescription = said },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    name,
                    Modifier.weight(1f).padding(end = Space.sm, top = Space.xs, bottom = Space.xs),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (last == null && now != null) c.labelTertiary else c.labelPrimary,
                )
                if (shown.isNotEmpty()) {
                    Canvas(Modifier.width(CELL * shown.size).fillMaxHeight()) { marks(shown, subject, now, c) }
                }
            }
        }
        if (shown.isNotEmpty()) ExamKey(shown.zipWithNext().any { (a, b) -> a.model != b.model })
    }
}

private fun DrawScope.marks(
    shown: List<Sitting>,
    subject: Subject,
    now: Sitting?,
    c: CpColors,
) {
    val cell = CELL.toPx()
    // The newest one is the answer; the others say where it comes from.
    drawRect(c.bgLayer2, Offset(cell * shown.lastIndex, 0f), Size(cell, size.height))
    shown.forEachIndexed { i, s ->
        val at = Offset(cell * (i + 0.5f), size.height / 2)
        val before = shown.getOrNull(i - 1)
        if (before != null && before.model != s.model) {
            drawLine(c.labelTertiary, Offset(cell * i, 0f), Offset(cell * i, size.height), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
        }
        val grade = s.grade(subject)
        when {
            grade != null -> mark(grade, at, c)
            s.id == now?.id && s.next == subject -> drawCircle(c.accent, MARK.toPx(), at, style = Stroke(2.dp.toPx()))
            else -> drawCircle(c.borderStrong, 1.5.dp.toPx(), at)
        }
    }
}

/** Told apart by shape as well as by colour. */
private fun DrawScope.mark(
    grade: Grade,
    at: Offset,
    c: CpColors,
) {
    val r = MARK.toPx()
    val line = 2.5.dp.toPx()
    when (grade) {
        Grade.RIGHT -> drawCircle(c.success, r, at)
        Grade.SECOND -> {
            drawCircle(c.success, r - line / 4, at, style = Stroke(line / 2))
            val box = Rect(at, r)
            drawArc(c.success, DOWN, HALF, true, box.topLeft, box.size)
        }
        Grade.WRONG -> {
            val d = r * 0.8f
            drawLine(c.warn, at + Offset(-d, -d), at + Offset(d, d), line, StrokeCap.Round)
            drawLine(c.warn, at + Offset(-d, d), at + Offset(d, -d), line, StrokeCap.Round)
        }
        Grade.NONE -> drawLine(c.labelTertiary, at - Offset(r * 0.8f, 0f), at + Offset(r * 0.8f, 0f), line, StrokeCap.Round)
    }
}

@Composable
private fun ExamKey(changed: Boolean) {
    val c = Cp.colors
    FlowRow(Modifier.padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Grade.entries.forEach { grade ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Canvas(Modifier.size(MARK * 2)) { mark(grade, center, c) }
                Text(stringResource(grade.word()), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
            }
        }
    }
    if (changed) MoneyNote(stringResource(R.string.exam_key_model))
}

@StringRes
private fun Grade.word(): Int =
    when (this) {
        Grade.RIGHT -> R.string.exam_key_right
        Grade.SECOND -> R.string.exam_key_second
        Grade.WRONG -> R.string.exam_key_wrong
        Grade.NONE -> R.string.exam_key_none
    }
