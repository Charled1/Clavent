package dev.clavent.live

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.brain.Motion
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.LivePalette
import kotlin.math.abs

/** The user's voice is green, Clavent's and its hands' work violet, in both themes with enough contrast. */
internal val liveYou: Color @Composable get() = if (Cp.colors.isDark) LivePalette.mint else YOU_LIGHT
internal val liveHand: Color @Composable get() = if (Cp.colors.isDark) LivePalette.iris else Cp.colors.accent

/** A stretch of the tape on the picture: both ends as a share of its width. */
internal data class StripPart(val span: LiveSpan, val start: Float, val end: Float)

/** Places [tape] on a picture whose time runs from [from] to [to], cut at both edges. */
internal fun stripParts(
    tape: List<LiveSpan>,
    from: Long,
    to: Long,
): List<StripPart> {
    val length = (to - from).coerceAtLeast(1).toFloat()
    return tape.mapNotNull {
        val a = (it.from - from) / length
        val b = ((it.to ?: to) - from) / length
        if (b < 0f || a > 1f) null else StripPart(it, a.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
    }
}

/**
 * Two lines of time: talk above, hands below. Running ([now] given) it moves and ends at a white "now" from which the
 * thread to the touched place starts; finished it shows the whole talk and its work can be tapped.
 */
@Composable
internal fun LiveStrip(
    tape: List<LiveSpan>,
    from: Long,
    to: Long,
    label: String,
    modifier: Modifier = Modifier,
    now: Boolean = false,
    picked: LiveSpan? = null,
    onPick: ((LiveSpan) -> Unit)? = null,
    onNow: (Offset) -> Unit = {},
) {
    val you = liveYou
    val hand = liveHand
    val line = Cp.colors.border
    val dot = Cp.colors.labelPrimary
    val still = LocalInspectionMode.current
    val nowX = with(LocalDensity.current) { NOW_Y.toPx() }
    var width by remember { mutableStateOf(0) }
    // Between two views of the session the strip runs on by itself.
    var ahead by remember { mutableLongStateOf(0L) }
    LaunchedEffect(to, now) {
        if (!now || still) return@LaunchedEffect
        val began = withFrameMillis { it }
        ahead = 0
        while (ahead < AHEAD_MS) withFrameMillis { ahead = (it - began).coerceAtMost(AHEAD_MS) }
    }
    val end = to + if (now) ahead else 0L
    val share = if (now) NOW_SHARE else 1f
    val tap =
        if (onPick == null) {
            Modifier
        } else {
            Modifier.pointerInput(tape) {
                detectTapGestures { at ->
                    val x = at.x / size.width
                    stripParts(tape, from, to).filter { it.span.lane == LiveLane.HANDS || it.span.lane == LiveLane.TAKEN }
                        .minByOrNull { abs((it.start + it.end) / 2 - x) }
                        ?.let { onPick(it.span) }
                }
            }
        }
    Canvas(
        modifier.fillMaxWidth().height(STRIP_HEIGHT).semantics { contentDescription = label }.then(tap)
            .onGloballyPositioned {
                if (width != it.size.width) width = it.size.width
                onNow(it.positionInWindow() + Offset(it.size.width * NOW_SHARE, nowX))
            },
    ) {
        val middle = NOW_Y.toPx()
        drawLine(line, Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
        stripParts(tape, from + (end - to), end).forEach { part ->
            val a = part.start * size.width * share
            val b = part.end * size.width * share
            when (part.span.lane) {
                LiveLane.YOU -> voiceBars(you, a, b, part.span.from)
                LiveLane.CLAVENT -> voiceBars(hand, a, b, part.span.from)
                LiveLane.HANDS, LiveLane.TAKEN -> {
                    val faded = picked != null && picked != part.span
                    val colour = if (part.span.lane == LiveLane.TAKEN) you else hand
                    val y = HANDS_Y.toPx()
                    val half = HANDS_WIDTH.toPx() / 2
                    drawLine(
                        colour.copy(alpha = if (faded) FADED else 1f),
                        Offset(a + half, y),
                        Offset(maxOf(a + half + 1, b - half), y),
                        HANDS_WIDTH.toPx(),
                        StrokeCap.Round,
                    )
                }
            }
        }
        if (now) drawCircle(dot, 5.dp.toPx(), Offset(size.width * share, middle))
    }
}

/** Not a recording: a drawn pattern that only says for how long somebody spoke. */
private fun DrawScope.voiceBars(
    colour: Color,
    from: Float,
    to: Float,
    seed: Long,
) {
    val step = 4.6.dp.toPx()
    val base = SPEECH_Y.toPx()
    var x = from + step / 2
    var i = (seed % SEEDS).toInt()
    while (x < maxOf(to, from + step)) {
        val tall = 3.dp.toPx() + 17.dp.toPx() * (QUIET_SHARE + (1 - QUIET_SHARE) * abs(Motion.wave(i * 1.7f) * Motion.swing(i * 0.61f + 1f)))
        drawLine(colour, Offset(x, base - tall), Offset(x, base), 2.4.dp.toPx(), StrokeCap.Round)
        x += step
        i++
    }
}

private val YOU_LIGHT = Color(0xff0b7f6e)
private val STRIP_HEIGHT = 44.dp
private val SPEECH_Y = 24.dp
private val NOW_Y = 28.5.dp
private val HANDS_Y = 35.dp
private val HANDS_WIDTH = 7.dp
internal const val NOW_SHARE = 0.8f
private const val QUIET_SHARE = 0.35f
private const val FADED = 0.45f
private const val SEEDS = 97
private const val AHEAD_MS = 1_500L
