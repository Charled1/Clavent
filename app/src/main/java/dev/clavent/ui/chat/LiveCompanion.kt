package dev.clavent.ui.chat

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalInspectionMode
import dev.clavent.brain.Motion
import dev.clavent.crew.CrewInk
import dev.clavent.ui.theme.LivePalette
import kotlin.math.PI
import kotlin.math.abs

private val mint = LivePalette.mint
private val pearl = LivePalette.pearl

enum class VoiceOrbState { IDLE, LISTENING, THINKING, SPEAKING }

/** The winged phone. Its pose is driven by the actual voice session, never a second timer for state. */
@Composable
internal fun LiveCompanion(
    modifier: Modifier,
    state: VoiceOrbState,
    level: Float = 0f,
    animate: Boolean = true,
) {
    val still = !animate || LocalInspectionMode.current || !ValueAnimator.areAnimatorsEnabled()
    val phase =
        if (still) {
            null
        } else {
            val clock = rememberInfiniteTransition(label = "Clavent Live")
            clock.animateFloat(0f, 1f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "flight")
        }
    val input = if (state == VoiceOrbState.LISTENING && level.isFinite()) level.coerceIn(0f, 1f) else 0f
    val volume = animateFloatAsState(input, tween(90), label = "sound")
    val focus = animateFloatAsState(if (state == VoiceOrbState.THINKING) 1f else 0f, tween(260), label = "focus")
    val wing = remember { Path() }
    Canvas(modifier) {
        drawCompanion(wing, center, size.minDimension, phase?.value ?: 0.1f, state, volume.value, focus.value)
    }
}

/** Shared artwork in a 100-unit square, also used by the floating assistant and the Atlas flight. */
internal fun DrawScope.drawCompanion(
    wing: Path,
    at: Offset,
    diameter: Float,
    cycle: Float,
    state: VoiceOrbState = VoiceOrbState.IDLE,
    energy: Float = 0f,
    thinking: Float = 0f,
    look: Offset = Offset.Zero,
    flap: Float = 0f,
    /** How far the eyes are open: 0 asleep, 1 awake. */
    eyes: Float = 1f,
) {
    val t = cycle * (2 * PI).toFloat()
    val speaking = state == VoiceOrbState.SPEAKING
    translate(at.x, at.y) {
        scale(diameter / 100f, diameter / 100f, Offset.Zero) {
            drawCircle(CrewInk.sun, 31f, Offset(0f, -8f))
            if (thinking > 0f) {
                repeat(12) { i ->
                    val a = t * 3f - i * 0.14f
                    drawCircle(mint, 1.6f - i * 0.1f, Offset(41f * Motion.swing(a), 38f * Motion.wave(a)), alpha = thinking * (1f - i / 12f))
                }
            }
            val lift = Motion.wave(t * 2f) * 1.8f - energy * 3f
            translate(0f, lift) {
                val flutter = flap + 2.5f * Motion.wave(t * 4f) + 8f * energy + if (speaking) 3f * Motion.wave(t * 14f) else 0f
                drawWing(wing, flutter)
                scale(-1f, 1f, Offset.Zero) { drawWing(wing, flutter) }
                drawRoundRect(CrewInk.ink, Offset(-22.4f, -30.4f), Size(44.8f, 60.8f), CornerRadius(17.4f))
                drawRoundRect(CrewInk.wing, Offset(-21f, -29f), Size(42f, 58f), CornerRadius(16f))
                drawRoundRect(CrewInk.ink, Offset(-17.6f, -25.6f), Size(35.2f, 51.2f), CornerRadius(12.6f))
                val gaze = look + Offset(3f * thinking * Motion.swing(t * 3f), -6f - 2f * thinking)
                val blink = if (cycle in 0.70f..0.727f) 0.8f else (6.3f + energy * 1.4f) * eyes.coerceAtLeast(0.16f)
                repeat(2) { i ->
                    val x = if (i == 0) -7f else 7f
                    drawRoundRect(mint, gaze + Offset(x - 2.9f, -blink), Size(5.8f, blink * 2f), CornerRadius(minOf(2.9f, blink)))
                }
                if (speaking) {
                    repeat(5) { i ->
                        val h = 1.8f + 1.1f * Motion.wave(t * 16f + i * 1.6f)
                        drawLine(pearl, Offset(i * 2.6f - 5.2f, 13f - h), Offset(i * 2.6f - 5.2f, 13f + h), 1.3f)
                    }
                }
            }
            if (state == VoiceOrbState.LISTENING) {
                repeat(13) { i ->
                    val h = 0.8f + energy * (2f + 4f * (0.5f + 0.5f * Motion.wave(t * 10f + i))) * (1f - abs(i - 6) / 8f)
                    val x = (i - 6) * 3.6f
                    drawLine(mint, Offset(x, 40f - h), Offset(x, 40f + h), 1.6f, StrokeCap.Round)
                }
            }
        }
    }
}

/** The two feathers of the mark; [lift] turns them up from the shoulder. */
private fun DrawScope.drawWing(
    path: Path,
    lift: Float,
) = rotate(-1.2f * lift, Offset(14f, 2f)) {
    path.reset()
    path.moveTo(14f, -17f)
    path.cubicTo(24f, -14f, 34f, -16f, 41.5f, -23f)
    path.cubicTo(41.5f, -8f, 32f, 1.5f, 14f, 2f)
    path.close()
    path.moveTo(14f, -2f)
    path.cubicTo(22f, 2.5f, 29f, 2.5f, 35.5f, -0.5f)
    path.cubicTo(33f, 10f, 25f, 15.5f, 14f, 14.5f)
    path.close()
    drawPath(path, CrewInk.ink, style = Stroke(2.4f, join = StrokeJoin.Round))
    drawPath(path, CrewInk.wing)
}
