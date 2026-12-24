package dev.clavent.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.settings.HealthInputs
import dev.clavent.settings.HealthIssue
import dev.clavent.setup.ShizukuSetup
import dev.clavent.ui.theme.Cp
import java.text.DateFormat
import java.util.Date

/** How a way out of Clavent stands: [NOW] and [LATER] are only for the first setup, where it is still being made. */
internal enum class LinkState { WORKS, BROKEN, NOW, LATER }

/** One way out of Clavent: what it is for, and what carries it. */
internal data class LinkLine(
    val name: String,
    val detail: String,
    val state: LinkState,
)

/** The ways Clavent reaches the model and the phone, in the order they are drawn. */
internal enum class Way(
    val issue: HealthIssue,
) {
    THINK(HealthIssue.ENGINE),
    TOUCH(HealthIssue.ACCESSIBILITY),
    CHANGE(HealthIssue.PRIVILEGED),
    HEAR(HealthIssue.LISTENER),
    LIVE(HealthIssue.BATTERY),
}

/** The ways that are cut. A held accessibility service is cut too, though the user has nothing to fix there. */
internal fun cutWays(health: HealthInputs): List<Way> =
    Way.entries.filter {
        when (it) {
            Way.THINK -> !health.engineReady
            Way.TOUCH -> !health.accessibility
            Way.CHANGE -> !health.privileged
            Way.HEAR -> !health.notificationListener
            Way.LIVE -> !health.batteryUnrestricted
        }
    }

/** Whether the page can offer a way to put [way] right; another tool holding accessibility gives it back by itself. */
internal fun fixable(
    way: Way,
    health: HealthInputs,
): Boolean = way != Way.TOUCH || !health.a11ySuspended

/** The five ways as the drawing shows them, each with what carries it now. */
@Composable
internal fun linkLines(
    health: HealthInputs,
    model: String,
): List<LinkLine> {
    val cut = cutWays(health)
    return Way.entries.map { LinkLine(stringResource(it.title()), wayDetail(it, health, model), if (it in cut) LinkState.BROKEN else LinkState.WORKS) }
}

/**
 * The ways drawn from one point: a whole line for one that works, a cut one for one that does not, and dots for one
 * that is still to be made.
 */
@Composable
internal fun LinksDrawing(
    lines: List<LinkLine>,
    modifier: Modifier = Modifier,
    onLine: ((Int) -> Unit)? = null,
) {
    val c = Cp.colors
    val tall = LocalDensity.current.fontScale >= LARGE_LETTERS
    val row = if (tall) 88.dp else 54.dp
    Row(modifier.fillMaxWidth().testTag("links")) {
        Canvas(Modifier.width(128.dp).height(row * lines.size)) {
            val middle = size.height / 2
            lines.forEachIndexed { i, line ->
                val y = row.toPx() * (i + 0.5f)
                way(line.state, middle, y, wayColor(line.state, c.success, c.warn, c.accent, c.labelTertiary), c.bgBase)
            }
            val r = 17.dp.toPx()
            drawCircle(c.accent, r, Offset(20.dp.toPx(), middle))
            listOf(14.5.dp, 25.5.dp).forEach { x ->
                drawLine(c.onAccent, Offset(x.toPx(), middle - 3.dp.toPx()), Offset(x.toPx(), middle + 3.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
            }
        }
        Column(Modifier.weight(1f)) {
            lines.forEachIndexed { i, line ->
                val tap = if (onLine != null) Modifier.clickable(role = Role.Button) { onLine(i) } else Modifier.semantics(mergeDescendants = true) {}
                Column(Modifier.fillMaxWidth().height(row).then(tap), verticalArrangement = Arrangement.Center) {
                    Text(line.name, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary, maxLines = if (tall) 2 else 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        line.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (line.state == LinkState.BROKEN) c.warn else c.labelTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun wayColor(
    state: LinkState,
    works: Color,
    broken: Color,
    now: Color,
    later: Color,
): Color =
    when (state) {
        LinkState.WORKS -> works
        LinkState.BROKEN -> broken
        LinkState.NOW -> now
        LinkState.LATER -> later
    }

/** One way from the point at [middle] to its end at [y]. */
private fun DrawScope.way(
    state: LinkState,
    middle: Float,
    y: Float,
    color: Color,
    ground: Color,
) {
    val from = 34.dp.toPx()
    val end = 118.dp.toPx()
    val line = 2.2.dp.toPx()
    if (state == LinkState.BROKEN) {
        drawLine(color, Offset(from, middle), Offset(56.dp.toPx(), middle + (y - middle) * 0.35f), line, StrokeCap.Round)
        drawLine(color, Offset(90.dp.toPx(), y), Offset(end - 6.dp.toPx(), y), line, StrokeCap.Round)
        listOf(70.dp, 80.dp).forEach { x ->
            drawLine(color, Offset(x.toPx() + 2.dp.toPx(), y - 8.dp.toPx()), Offset(x.toPx() - 2.dp.toPx(), y + 8.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
        }
        ring(Offset(end, y), 4.dp.toPx(), line, color, ground)
        return
    }
    val path =
        Path().apply {
            moveTo(from, middle)
            cubicTo(80.dp.toPx(), middle, 76.dp.toPx(), y, end, y)
        }
    if (state == LinkState.WORKS) {
        drawPath(path, color, style = Stroke(line))
        drawCircle(color, 4.6.dp.toPx(), Offset(end, y))
        return
    }
    val now = state == LinkState.NOW
    val width = if (now) 3.dp.toPx() else line
    drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.1f, 7.dp.toPx()))))
    ring(Offset(end, y), if (now) 6.dp.toPx() else 4.dp.toPx(), width, color, ground)
}

private fun DrawScope.ring(
    at: Offset,
    radius: Float,
    width: Float,
    color: Color,
    ground: Color,
) {
    drawCircle(ground, radius, at)
    drawCircle(color, radius, at, style = Stroke(width))
}

/** What is cut, and what that means, in one sentence. */
@Composable
internal fun cutSentence(
    way: Way,
    health: HealthInputs,
): String =
    stringResource(
        when (way) {
            Way.THINK -> R.string.links_cut_think
            Way.TOUCH -> if (health.a11ySuspended) R.string.links_cut_touch_held else R.string.links_cut_touch
            Way.CHANGE ->
                when (health.shizuku) {
                    ShizukuSetup.NOT_INSTALLED -> R.string.links_cut_change_missing
                    ShizukuSetup.NO_PERMISSION -> R.string.links_cut_change_permission
                    ShizukuSetup.UNSUPPORTED -> R.string.links_cut_change_old
                    ShizukuSetup.NOT_RUNNING, ShizukuSetup.READY -> R.string.links_cut_change
                }
            Way.HEAR -> R.string.links_cut_hear
            Way.LIVE -> R.string.links_cut_live
        },
    )

@Composable
internal fun fixLabel(
    way: Way,
    shizuku: ShizukuSetup,
): String =
    stringResource(
        when (way) {
            Way.THINK -> R.string.links_fix_think
            Way.TOUCH -> R.string.links_fix_touch
            Way.CHANGE ->
                when (shizuku) {
                    ShizukuSetup.NOT_INSTALLED -> R.string.links_fix_change_get
                    ShizukuSetup.NO_PERMISSION -> R.string.links_fix_change_allow
                    ShizukuSetup.UNSUPPORTED, ShizukuSetup.READY -> R.string.links_fix_change_look
                    ShizukuSetup.NOT_RUNNING -> R.string.links_fix_change
                }
            Way.HEAR -> R.string.links_fix_hear
            Way.LIVE -> R.string.links_fix_live
        },
    )

@Composable
private fun wayDetail(
    way: Way,
    h: HealthInputs,
    model: String,
): String =
    when (way) {
        Way.THINK -> if (h.engineReady) model else stringResource(R.string.links_state_think_off)
        Way.TOUCH ->
            stringResource(
                when {
                    h.accessibility -> R.string.perm_a11y
                    h.a11ySuspended -> R.string.links_state_touch_held
                    else -> R.string.links_state_touch_off
                },
            )
        Way.CHANGE ->
            stringResource(
                when (h.shizuku) {
                    ShizukuSetup.READY -> R.string.settings_privileged_backend_shizuku
                    ShizukuSetup.NOT_INSTALLED -> R.string.links_state_change_missing
                    ShizukuSetup.NO_PERMISSION -> R.string.links_state_change_permission
                    ShizukuSetup.UNSUPPORTED -> R.string.links_state_change_old
                    ShizukuSetup.NOT_RUNNING -> R.string.links_state_change_off
                },
            )
        Way.HEAR -> stringResource(if (h.notificationListener) R.string.perm_listener else R.string.links_state_hear_off)
        Way.LIVE -> stringResource(if (h.batteryUnrestricted) R.string.links_state_live_on else R.string.links_state_live_off)
    }

internal fun Way.title(): Int =
    when (this) {
        Way.THINK -> R.string.links_think
        Way.TOUCH -> R.string.links_touch
        Way.CHANGE -> R.string.links_change
        Way.HEAR -> R.string.links_hear
        Way.LIVE -> R.string.links_live
    }

internal fun Way.cannotRes(): Int =
    when (this) {
        Way.THINK -> R.string.links_cannot_think
        Way.TOUCH -> R.string.links_cannot_touch
        Way.CHANGE -> R.string.links_cannot_change
        Way.HEAR -> R.string.links_cannot_hear
        Way.LIVE -> R.string.links_cannot_live
    }

/** When the engine last fell over lately, as the page says it; null when it has not. */
@Composable
internal fun lastEngineCrash(app: ClaventApp): String? {
    val at = app.dshEngine.crashGuard.recentCrashes().lastOrNull()?.atMs ?: return null
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
    return stringResource(R.string.links_engine_fell_at, time)
}

/** From this letter size on a way's name may take two lines. */
private const val LARGE_LETTERS = 1.3f
