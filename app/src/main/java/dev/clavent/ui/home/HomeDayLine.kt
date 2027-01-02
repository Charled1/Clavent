package dev.clavent.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.ui.chat.ThreadPhase
import dev.clavent.ui.theme.Cp

private const val DAY_END = 24
private const val EVENING = 18

/** The day as one drawing: the user's hours above, the agent's jobs below, the same clock under both. */
@Composable
internal fun DayLine(
    mine: List<DayMark>,
    work: List<WorkMark>,
    now: Float,
    clock: String,
    spoken: Pair<String, String>,
    onMine: () -> Unit,
    onWork: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val name = MaterialTheme.typography.labelMedium.copy(color = c.labelPrimary)
    val you = stringResource(R.string.day_lane_you)
    val me = stringResource(R.string.day_lane_me)
    val start = axisStart(mine.map { it.from } + work.map { it.hour }, now)
    // The words set the height, so large text never lies on a lane.
    val line = with(LocalDensity.current) { measurer.measure(you, name).size.height.toDp() }
    val half = line * 2 + 34.dp
    Box(modifier.fillMaxWidth().height(half * 2 + line + 8.dp)) {
        Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
            val pad = 4.dp.toPx()
            val text = line.toPx()
            val lane = text + 16.dp.toPx()
            val below = half.toPx()

            fun x(h: Float) = axis(h, DAY_END - start, size.width - pad, pad, start)

            fun word(
                layout: TextLayoutResult,
                left: Float,
                top: Float,
            ) = drawText(layout, topLeft = Offset(left, top))
            listOf(lane, below + lane).forEach { y ->
                drawLine(c.borderStrong, Offset(pad, y), Offset(size.width - pad, y), 1.2.dp.toPx())
            }
            // Early in the day the present hour stands where the words are: they step to its other side.
            listOf(you to 0f, me to below).forEach { (who, top) ->
                val said = measurer.measure(who, small)
                word(said, laneNameAt(x(now), pad, said.size.width.toFloat(), 8.dp.toPx()), top)
            }

            val names = mine.map { measurer.measure(it.title, name, TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = (size.width / 2).toInt())) }
            val spots = laneLabels(mine.mapIndexed { i, m -> x(m.from) to names[i].size.width.toFloat() }, size.width, 10.dp.toPx())
            mine.forEachIndexed { i, m ->
                val left = x(m.from)
                if (m.to != null) {
                    val wide = (x(m.to) - left).coerceAtLeast(5.dp.toPx())
                    drawRoundRect(c.accent, Offset(left, lane - 10.dp.toPx()), Size(wide, 20.dp.toPx()), CornerRadius(4.dp.toPx()))
                } else {
                    drawLine(c.accent, Offset(left, lane - 9.dp.toPx()), Offset(left, lane + 9.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
                }
            }
            work.sortedBy { it.phase == ThreadPhase.ATTENTION }.forEach { w ->
                val at = Offset(x(w.hour), below + lane)
                val ring = Stroke(1.8.dp.toPx())
                when (w.phase) {
                    ThreadPhase.DONE -> drawCircle(c.success, 5.dp.toPx(), at)
                    ThreadPhase.RUNNING -> {
                        drawCircle(c.bgBase, 6.dp.toPx(), at)
                        drawCircle(c.accent, 5.dp.toPx(), at, style = Stroke(3.dp.toPx()))
                    }
                    ThreadPhase.ATTENTION -> {
                        drawCircle(c.bgBase, 6.dp.toPx(), at)
                        drawCircle(c.warn, 5.dp.toPx(), at, style = Stroke(2.4.dp.toPx()))
                    }
                    ThreadPhase.PLANNED -> {
                        drawCircle(c.bgBase, 5.dp.toPx(), at)
                        drawCircle(c.labelTertiary, 4.4.dp.toPx(), at, style = ring)
                    }
                }
            }

            val floor = below + lane + 18.dp.toPx()
            drawLine(c.labelPrimary, Offset(x(now), lane - 24.dp.toPx()), Offset(x(now), floor), 1.6.dp.toPx())
            drawCircle(c.labelPrimary, 3.6.dp.toPx(), Offset(x(now), lane - 24.dp.toPx()))
            // Over the present hour, so its line does not strike a name through.
            spots.forEachIndexed { i, left ->
                if (left != null) {
                    val top = Offset(left, lane + 13.dp.toPx())
                    if (x(now) in left - 1..left + names[i].size.width + 1) drawRect(c.bgBase, top, Size(names[i].size.width.toFloat(), names[i].size.height.toFloat()))
                    word(names[i], top.x, top.y)
                }
            }

            val hour = measurer.measure(clock, small.copy(color = c.labelPrimary))
            val hourAt = (x(now) - hour.size.width / 2f).coerceIn(0f, size.width - hour.size.width)
            val under = size.height - text
            word(hour, hourAt, under)
            listOf(start, EVENING, DAY_END).forEach { h ->
                val t = measurer.measure("%02d".format(h), small)
                val left = (x(h.toFloat()) - t.size.width / 2f).coerceIn(0f, size.width - t.size.width)
                // Next to the present hour a round hour would lie on it.
                if (left + t.size.width + 8.dp.toPx() < hourAt || left > hourAt + hour.size.width + 8.dp.toPx()) word(t, left, under)
            }
        }
        Column(Modifier.fillMaxSize()) {
            Lane(spoken.first, half, onMine)
            Lane(spoken.second, half, onWork)
        }
    }
}

/** The part of the drawing one tap belongs to, and what a screen reader says for it. */
@Composable
private fun Lane(
    spoken: String,
    height: Dp,
    onClick: () -> Unit,
) {
    Box(
        Modifier.fillMaxWidth().height(height)
            .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = spoken },
    )
}
