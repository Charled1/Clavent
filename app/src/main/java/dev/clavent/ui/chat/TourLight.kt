package dev.clavent.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WelcomeColors
import dev.clavent.ui.theme.WindowNight
import kotlin.math.abs

private val AIR = 6.dp

/** A round control gets a round hole, a quarter larger than itself, so that a word at its edge is not cut. */
private const val ROUND = 1.25f

internal fun tourHole(
    spot: Rect,
    air: Float,
): Rect = if (abs(spot.width - spot.height) < air) Rect(spot.center, spot.width / 2 * ROUND) else spot.inflate(air)

internal class TourActs(
    /** "Devam", or a tap on what is only shown. */
    val next: () -> Unit,
    val end: () -> Unit,
)

/** The dark over the page with a hole at [spot] (window coordinates), and what is said about it. Null: nothing to point at. */
@Composable
internal fun TourLight(
    step: Int,
    spot: Rect?,
    acts: TourActs,
) {
    val stop = AppTour.stop(step)
    DisposableEffect(Unit) {
        WindowNight.shade = WelcomeColors.shade
        onDispose { WindowNight.shade = Color.Transparent }
    }
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        val density = LocalDensity.current
        val air = with(density) { AIR.toPx() }
        val high = constraints.maxHeight.toFloat()
        val page = Rect(0f, 0f, constraints.maxWidth.toFloat(), high)
        val hole = spot?.translate(-origin)?.let { tourHole(it, air) }?.intersect(page)?.takeIf { it.width > 0 && it.height > 0 }
        Shade(hole)
        Walls(hole, page, real = stop.real, acts.next)
        val below = hole != null && hole.center.y < high / 2
        val place =
            with(density) {
                when {
                    hole == null -> Modifier.align(Alignment.Center)
                    below -> Modifier.align(Alignment.TopCenter).padding(top = hole.bottom.toDp() + Space.lg)
                    else -> Modifier.align(Alignment.BottomCenter).padding(bottom = (high - hole.top).toDp() + Space.lg)
                }
            }
        Tip(stop, step, acts, place)
    }
}

@Composable
private fun Shade(hole: Rect?) {
    val line = Cp.colors.accent
    val path = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        if (hole == null) {
            drawRect(WelcomeColors.shade)
            return@Canvas
        }
        val round = CornerRadius(minOf(hole.width, hole.height) / 2)
        path.reset()
        path.fillType = PathFillType.EvenOdd
        path.addRect(Rect(Offset.Zero, size))
        path.addRoundRect(RoundRect(hole, round))
        drawPath(path, WelcomeColors.shade)
        drawRoundRect(line, hole.topLeft, hole.size, round, style = Stroke(2.dp.toPx()))
    }
}

/** Everything but the hole is out of reach. A real control is left bare, so that the tap goes to it; a shown one goes on. */
@Composable
private fun Walls(
    hole: Rect?,
    page: Rect,
    real: Boolean,
    onShown: () -> Unit,
) {
    if (hole == null) {
        Wall(page)
        return
    }
    Wall(Rect(0f, 0f, page.right, hole.top))
    Wall(Rect(0f, hole.bottom, page.right, page.bottom))
    Wall(Rect(0f, hole.top, hole.left, hole.bottom))
    Wall(Rect(hole.right, hole.top, page.right, hole.bottom))
    if (!real) {
        Box(Modifier.at(hole).clickable(remember { MutableInteractionSource() }, null, onClick = onShown).clearAndSetSemantics {})
    }
}

@Composable
private fun Wall(at: Rect) =
    Box(
        Modifier.at(at).pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
        },
    )

@Composable
private fun Modifier.at(rect: Rect): Modifier =
    with(LocalDensity.current) { offset(rect.left.toDp(), rect.top.toDp()).width(rect.width.coerceAtLeast(0f).toDp()).height(rect.height.coerceAtLeast(0f).toDp()) }

private fun words(stop: AppTour.Stop): Pair<Int, Int> =
    when (stop) {
        AppTour.Stop.WRITE -> R.string.tour_write_title to R.string.tour_write_body
        AppTour.Stop.TALK -> R.string.tour_talk_title to R.string.tour_talk_body
        AppTour.Stop.ADD -> R.string.tour_add_title to R.string.tour_add_body
        AppTour.Stop.TODAY -> R.string.tour_today_title to R.string.tour_today_body
        AppTour.Stop.APPROVAL -> R.string.tour_approval_title to R.string.tour_approval_body
        AppTour.Stop.STOP -> R.string.tour_stop_title to R.string.tour_stop_body
        AppTour.Stop.MENU -> R.string.tour_drawer_title to R.string.tour_drawer_body
        AppTour.Stop.SETTINGS -> R.string.tour_settings_title to R.string.tour_settings_body
    }

@Composable
private fun Tip(
    stop: AppTour.Stop,
    step: Int,
    acts: TourActs,
    modifier: Modifier,
) {
    val c = Cp.colors
    val (title, body) = words(stop)
    Column(
        modifier.padding(horizontal = Space.lg).widthIn(max = 440.dp).fillMaxWidth().clip(Radius.panel).background(c.bgLayer2)
            .verticalScroll(rememberScrollState()).padding(Space.lg).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.labelPrimary)
        Text(stringResource(body), style = MaterialTheme.typography.bodyLarge, color = c.labelSecondary)
        if (stop == AppTour.Stop.APPROVAL) SampleApproval(acts.next)
        if (stop == AppTour.Stop.STOP) SampleJob(acts.next)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Dots(step, Modifier.weight(1f))
            if (AppTour.next(step) != null) {
                TextButton(acts.end) { Text(stringResource(R.string.tour_skip), color = c.labelSecondary) }
            }
            TextButton(acts.next) { Text(stringResource(if (AppTour.next(step) == null) R.string.tour_done else R.string.tour_next), color = c.accentText) }
        }
    }
}

@Composable
private fun Dots(
    step: Int,
    modifier: Modifier,
) {
    val said = stringResource(R.string.tour_step, step + 1, AppTour.Stop.entries.size)
    Row(modifier.clearAndSetSemantics { contentDescription = said }, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        AppTour.Stop.entries.forEach { s ->
            val here = s.ordinal == step
            Box(Modifier.size(if (here) 16.dp else 6.dp, 6.dp).background(if (here) Cp.colors.accent else Cp.colors.borderStrong, CircleShape))
        }
    }
}

/** A question like the real ones; nothing is sent whichever button is tapped. */
@Composable
private fun SampleApproval(onAnswer: () -> Unit) {
    Sample {
        Text(stringResource(R.string.tour_sample_title), style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
        Text(stringResource(R.string.tour_sample_body), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpButton(stringResource(R.string.tour_sample_deny), onAnswer, Modifier.weight(1f), primary = false)
            CpButton(stringResource(R.string.tour_sample_send), onAnswer, Modifier.weight(1f))
        }
    }
}

/** A running job with the stop it always has. */
@Composable
private fun SampleJob(onStop: () -> Unit) {
    Sample {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tour_sample_job), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
            TaskRunningStopPill(onStop)
        }
    }
}

@Composable
private fun Sample(content: @Composable () -> Unit) =
    Column(
        Modifier.fillMaxWidth().clip(Radius.lg).background(Cp.colors.bgBase).padding(Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) { content() }

/** In the first chat: the home and its tour are one tap away once the answer is there. */
@Composable
internal fun TourInvite(
    onShow: () -> Unit,
    onNo: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
        TextButton(onNo) { Text(stringResource(R.string.tour_invite_no), color = Cp.colors.labelSecondary) }
        CpButton(stringResource(R.string.tour_invite), onShow)
    }
}
