package dev.clavent.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.delay

private const val WIDE_TEXT = 1.3f
private const val MINUTE = 60L

/** Letters stand a little above the middle of their line; the marks follow the letters. */
private val LIFT = 4.dp

/** Between two quick steps the headline keeps its sentence: it says "thinking" only when the pause is a real one. */
private const val PAUSE_MS = 1_500L

/** The running job (maketler-8): one sentence for what happens now, the plan under it, the live screen beside the plan. */
@Composable
internal fun WorkNowView(
    now: WorkNow,
    seconds: Long?,
    modifier: Modifier = Modifier,
    job: String? = null,
    screen: (@Composable () -> Unit)? = null,
) {
    val c = Cp.colors
    var head by remember { mutableStateOf(now.head) }
    LaunchedEffect(now.head) {
        if (now.head == WorkHead.Thinking && head is WorkHead.Doing) delay(PAUSE_MS)
        head = now.head
    }
    Column(modifier.fillMaxWidth().padding(vertical = Space.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            WorkCloud(workShape(head), size = 48.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    headline(head),
                    Modifier.testTag("task-steps-title").semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    color = c.labelPrimary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                workingFor(seconds, now.left, job)?.let {
                    Text(it, Modifier.padding(top = Space.xs).testTag("task-steps-count"), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
                }
            }
        }
        val wide = LocalConfiguration.current.fontScale >= WIDE_TEXT
        Row(Modifier.padding(top = Space.lg), horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
            Column(Modifier.weight(1f)) { WorkLines(now.earlier, now.lines) }
            if (!wide) screen?.invoke()
        }
        if (wide && screen != null) Box(Modifier.padding(top = Space.lg)) { screen() }
    }
}

@Composable
private fun headline(head: WorkHead): String =
    when (head) {
        is WorkHead.Doing -> spoken(head.voice, now = true) + "."
        WorkHead.Waiting -> stringResource(R.string.say_waiting)
        WorkHead.Thinking -> stringResource(R.string.say_thinking)
    }

/** "34 saniyedir çalışıyorum, 1 adım kaldı." */
@Composable
private fun workingFor(
    seconds: Long?,
    left: Int?,
    job: String?,
): String? {
    val time =
        seconds?.takeIf { it > 0 }?.let {
            if (it < MINUTE) {
                pluralStringResource(R.plurals.say_for_seconds, it.toInt(), it.toInt())
            } else {
                pluralStringResource(R.plurals.say_for_minutes, (it / MINUTE).toInt(), (it / MINUTE).toInt())
            }
        }
    val rest = left?.let { if (it == 0) stringResource(R.string.say_last_step) else pluralStringResource(R.plurals.say_left, it, it) }
    val parts = listOfNotNull(job?.let { stringResource(R.string.say_on_job, it) }, time, rest)
    return if (parts.isEmpty()) null else parts.joinToString(", ").replaceFirstChar { it.uppercase() } + "."
}

@Composable
internal fun spoken(
    voice: Voice,
    now: Boolean,
): String {
    val res = if (now) voice.now else voice.did
    val arg = voice.arg ?: return stringResource(res)
    // A package name reads as the app's own label.
    val app = voice.now == R.string.say_open_of_now
    val ctx = LocalContext.current
    val name = if (app) remember(arg) { InstalledApps(ctx).label(arg) ?: arg } else arg
    return stringResource(res, name)
}

/** The lines on one thread: solid behind what is done, dotted ahead of what is not. */
@Composable
internal fun WorkLines(
    earlier: Int,
    lines: List<WorkLine>,
) {
    if (earlier > 0) {
        Text(
            pluralStringResource(R.plurals.say_earlier, earlier, earlier),
            Modifier.padding(bottom = Space.sm),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelTertiary,
        )
    }
    lines.forEachIndexed { i, line -> WorkRow(line, last = i == lines.lastIndex) }
}

@Composable
private fun WorkRow(
    line: WorkLine,
    last: Boolean,
) {
    val c = Cp.colors
    val state =
        stringResource(
            when (line.mark) {
                WorkMark.DONE -> R.string.say_mark_done
                WorkMark.UNSURE -> R.string.say_mark_unsure
                WorkMark.FAILED -> R.string.say_mark_failed
                WorkMark.NOW -> R.string.say_mark_now
                WorkMark.NEXT -> R.string.say_mark_next
            },
        )
    Row(Modifier.height(IntrinsicSize.Min).semantics(mergeDescendants = true) { stateDescription = state }) {
        val style = MaterialTheme.typography.bodyMedium
        val middle = with(LocalDensity.current) { (style.lineHeight.toPx() - LIFT.toPx()) / 2 }
        Mark(line.mark, last, middle)
        Text(
            lineText(line),
            Modifier.weight(1f).padding(start = Space.md, bottom = if (last) 0.dp else Space.md),
            style = style,
            fontWeight = if (line.mark == WorkMark.NOW) FontWeight.Medium else null,
            color =
                when (line.mark) {
                    WorkMark.NOW -> c.labelPrimary
                    WorkMark.NEXT -> c.labelTertiary
                    WorkMark.FAILED, WorkMark.UNSURE -> c.warn
                    WorkMark.DONE -> c.labelSecondary
                },
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun lineText(line: WorkLine): String {
    val said = line.text ?: line.voice?.let { spoken(it, now = line.mark == WorkMark.NOW) }.orEmpty()
    val counted = if (line.times > 1) pluralStringResource(R.plurals.say_times, line.times, said, line.times) else said
    return when (line.mark) {
        WorkMark.FAILED -> stringResource(R.string.say_line_failed, counted)
        WorkMark.UNSURE -> stringResource(R.string.say_line_unsure, counted)
        else -> counted
    }
}

@Composable
private fun Mark(
    mark: WorkMark,
    last: Boolean,
    middle: Float,
) {
    val c = Cp.colors
    val tone =
        when (mark) {
            WorkMark.DONE -> c.success
            WorkMark.UNSURE, WorkMark.FAILED -> c.warn
            WorkMark.NOW -> c.accent
            WorkMark.NEXT -> c.labelTertiary
        }
    val ahead: Color = c.borderStrong
    Box(Modifier.width(14.dp).fillMaxHeight()) {
        Canvas(Modifier.width(14.dp).fillMaxHeight()) {
            val x = size.width / 2
            val at = Offset(x, middle)
            if (!last) {
                val solid = mark == WorkMark.DONE || mark == WorkMark.UNSURE || mark == WorkMark.FAILED
                drawLine(
                    if (solid) c.success.copy(alpha = 0.5f) else ahead,
                    Offset(x, middle + 10.dp.toPx()),
                    Offset(x, size.height + middle - 10.dp.toPx()),
                    1.6.dp.toPx(),
                    StrokeCap.Round,
                    if (solid) null else PathEffect.dashPathEffect(floatArrayOf(1f, 5.dp.toPx())),
                )
            }
            when (mark) {
                WorkMark.DONE -> drawCircle(tone, 5.dp.toPx(), at)
                WorkMark.UNSURE, WorkMark.FAILED -> drawCircle(tone, 4.2.dp.toPx(), at, style = Stroke(2.2.dp.toPx()))
                WorkMark.NOW -> drawCircle(tone, 5.4.dp.toPx(), at, style = Stroke(3.2.dp.toPx()))
                WorkMark.NEXT -> drawCircle(tone, 4.2.dp.toPx(), at, style = Stroke(1.6.dp.toPx()))
            }
        }
    }
}

/** A quiet word that opens something in place. */
@Composable
internal fun WorkGo(
    text: String,
    tag: String,
    onClick: () -> Unit,
) {
    Text(
        text,
        Modifier.testTag(tag).clickable(role = Role.Button, onClick = onClick).heightIn(min = Space.touch).wrapContentHeight(),
        style = MaterialTheme.typography.labelLarge,
        color = Cp.colors.accentText,
    )
}
