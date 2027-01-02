package dev.clavent.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.chat.AgentStatus
import dev.clavent.chat.AgentTree
import dev.clavent.chat.AgentTreeNode
import dev.clavent.ui.settings.durationText
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

/** One line of the drawing: the agent itself ([node] null) or a helper, and the line that called it. */
internal data class HelperRow(
    val node: AgentTreeNode?,
    val by: Int,
)

/** The agent first, then every helper under whoever called it, in the order they were called. */
internal fun helperRows(tree: AgentTree): List<HelperRow> {
    val out = mutableListOf(HelperRow(null, -1))

    fun add(
        nodes: List<AgentTreeNode>,
        by: Int,
    ) {
        nodes.sortedBy { it.startedAt ?: Long.MAX_VALUE }.forEach {
            out += HelperRow(it, by)
            add(it.children, out.lastIndex)
        }
    }
    add(tree.children, 0)
    return out
}

/** Where a bar starts and ends on the shared time, 0..1; null when the engine never said when it began or ended. */
internal fun helperSpan(
    node: AgentTreeNode,
    from: Long,
    to: Long,
): Pair<Float, Float>? {
    val start = node.startedAt ?: return null
    val end = node.finishedAt ?: if (node.running) to else return null
    val whole = (to - from).coerceAtLeast(1L)
    val a = axis(start, whole, 1f, origin = from, clip = true)
    return a to axis(end, whole, 1f, origin = from).coerceIn(a, 1f)
}

/** Everyone on one line of time: the thin line down shows who called whom and when; a ring still moves on. */
@Composable
internal fun HelpersDrawing(
    tree: AgentTree,
    now: Long,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    val rows = remember(tree) { helperRows(tree) }
    val working = tree.runningCount > 0
    val from = tree.rootStartedAt ?: now
    val to = tree.rootFinishedAt ?: now
    val tall = LocalDensity.current.fontScale >= LARGE_LETTERS
    val row = if (tall) 92.dp else 62.dp
    val spans = rows.map { r -> if (r.node == null) (0f to 1f).takeIf { tree.rootStartedAt != null } else helperSpan(r.node, from, to) }

    fun tone(status: AgentStatus): Color =
        when (status) {
            AgentStatus.RUNNING, AgentStatus.STOPPING -> c.accent
            AgentStatus.COMPLETED -> c.success
            AgentStatus.FAILED, AgentStatus.KILLED, AgentStatus.STOPPED, AgentStatus.UNKNOWN -> c.warn
        }
    BoxWithConstraints(modifier.fillMaxWidth().testTag("helpers")) {
        val full = maxWidth
        val room = full - EDGE * 2
        Canvas(Modifier.fillMaxWidth().height(row * rows.size)) {
            fun x(f: Float) = axis(f, 1, EDGE.toPx() + room.toPx(), EDGE.toPx())

            fun y(i: Int) = row.toPx() * (i + 1) - LIFT.toPx()
            rows.forEachIndexed { i, r ->
                val start = spans[i]?.first ?: return@forEachIndexed
                if (r.by >= 0) drawLine(c.borderStrong, Offset(x(start), y(r.by)), Offset(x(start), y(i)), 1.4.dp.toPx())
            }
            rows.forEachIndexed { i, r ->
                val color = tone(r.node?.status ?: if (working) AgentStatus.RUNNING else AgentStatus.COMPLETED)
                val span = spans[i]
                if (span == null) {
                    dots(x(0f), x(1f), y(i), if (r.node?.running == true) color else c.labelTertiary)
                } else {
                    bar(x(span.first), x(span.second), y(i), if (r.node == null) color.copy(alpha = 0.5f) else color)
                    if (r.node?.running ?: working) ring(x(span.second), y(i), color, c.bgBase)
                }
            }
        }
        Column {
            rows.forEachIndexed { i, r ->
                val left = if (r.by < 0) 0.dp else minOf(room * (spans[i]?.first ?: 0f) + EDGE + Space.sm, full * NAME_FROM)
                Row(
                    Modifier.height(row).fillMaxWidth().padding(start = left).semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    OverLine(r.node?.label ?: stringResource(R.string.helpers_me), MaterialTheme.typography.bodyLarge, c.labelPrimary, tall, Modifier.weight(1f, fill = false))
                    val state = r.node?.let { helperState(it) } ?: stringResource(if (working) R.string.helpers_me_working else R.string.helpers_me_done)
                    val status = r.node?.status ?: AgentStatus.RUNNING
                    OverLine(
                        state,
                        MaterialTheme.typography.bodySmall,
                        if (status == AgentStatus.RUNNING) c.labelSecondary else tone(status),
                        tall,
                        Modifier.widthIn(max = (full - left) * STATE_ROOM).padding(start = Space.sm, top = Space.xxs),
                        TextAlign.End,
                    )
                }
            }
        }
    }
    if (tree.rootStartedAt != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.helpers_zero), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
            Text(durationText(to - from), style = MaterialTheme.typography.bodySmall, color = c.labelPrimary)
        }
    }
}

/** Words over the drawing: the ground behind them keeps the lines out. */
@Composable
private fun OverLine(
    text: String,
    style: TextStyle,
    color: Color,
    tall: Boolean,
    modifier: Modifier,
    align: TextAlign = TextAlign.Start,
) {
    Text(
        text,
        modifier.background(Cp.colors.bgBase),
        style = style,
        color = color,
        textAlign = align,
        maxLines = if (tall) 2 else 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun DrawScope.bar(
    from: Float,
    to: Float,
    y: Float,
    color: Color,
) = drawLine(color, Offset(from, y), Offset(to, y), 7.dp.toPx(), StrokeCap.Round)

/** Its times are not known: only that it was there. */
private fun DrawScope.dots(
    from: Float,
    to: Float,
    y: Float,
    color: Color,
) = drawLine(color, Offset(from, y), Offset(to, y), 2.2.dp.toPx(), StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(0.1f, 7.dp.toPx())))

private fun DrawScope.ring(
    x: Float,
    y: Float,
    color: Color,
    ground: Color,
) {
    drawCircle(ground, 6.5.dp.toPx(), Offset(x, y))
    drawCircle(color, 6.5.dp.toPx(), Offset(x, y), style = Stroke(3.dp.toPx()))
}

/** What a helper does now, or how it ended. */
@Composable
internal fun helperState(node: AgentTreeNode): String {
    val start = node.startedAt
    val end = node.finishedAt
    return when (node.status) {
        AgentStatus.RUNNING ->
            node.currentTool?.takeIf { it.isNotBlank() }?.let { stringResource(StepVoice.of(it, "").now) }
                ?: stringResource(R.string.helpers_state_working)
        AgentStatus.STOPPING -> stringResource(R.string.job_stopping)
        AgentStatus.COMPLETED ->
            if (start != null && end != null) {
                stringResource(R.string.helpers_state_done_in, durationText(end - start))
            } else {
                stringResource(R.string.job_completed)
            }
        AgentStatus.FAILED -> stringResource(R.string.helpers_state_failed)
        AgentStatus.KILLED, AgentStatus.STOPPED -> stringResource(R.string.job_killed)
        AgentStatus.UNKNOWN -> stringResource(R.string.job_unknown)
    }
}

private val EDGE = 7.dp
private val LIFT = 20.dp
private const val NAME_FROM = 0.42f

/** The most a state may take of its line; the name has the rest. */
private const val STATE_ROOM = 0.5f
private const val LARGE_LETTERS = 1.3f
