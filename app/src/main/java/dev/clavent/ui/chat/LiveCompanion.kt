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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalInspectionMode
import dev.clavent.ui.theme.LivePalette
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private val mint = LivePalette.mint
private val iris = LivePalette.iris
private val ink = LivePalette.ink
private val pearl = LivePalette.pearl
private val wings = Brush.linearGradient(listOf(pearl, iris, LivePalette.wingShade), Offset(12f, -27f), Offset(32f, 22f))
private val shell = Brush.linearGradient(listOf(pearl, iris, LivePalette.shellShade), Offset(-12f, -19f), Offset(8f, 18f))
private val glass = Brush.linearGradient(listOf(LivePalette.visor, ink), Offset(-6f, -10f), Offset(1f, 6f))
private val aura = Brush.radialGradient(listOf(iris.copy(alpha = 0.32f), iris.copy(alpha = 0f)), Offset.Zero, 50f)

enum class VoiceOrbState { IDLE, LISTENING, THINKING, SPEAKING }

/** A folded-wing companion. Its pose is driven by the actual voice session, never a second timer for state. */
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
            drawCircle(aura, 50f, Offset.Zero)
            if (thinking > 0f) {
                repeat(12) { i ->
                    val a = t * 3f - i * 0.14f
                    drawCircle(mint, 1.6f - i * 0.1f, Offset(41f * cos(a), 32f * sin(a)), alpha = thinking * (1f - i / 12f))
                }
            }
            val lift = sin(t * 2f) * 1.8f - energy * 3f
            translate(0f, lift) {
                val flutter = flap + 2.5f * sin(t * 4f) + 8f * energy + if (speaking) 3f * sin(t * 14f) else 0f
                drawWing(wing, flutter)
                scale(-1f, 1f, Offset.Zero) { drawWing(wing, flutter) }
                drawRoundRect(shell, Offset(-24f, -17f), Size(48f, 36f), CornerRadius(17f))
                drawRoundRect(glass, Offset(-21.5f, -14f), Size(43f, 29f), CornerRadius(14f))
                drawRoundRect(pearl.copy(alpha = 0.34f), Offset(-21.5f, -14f), Size(43f, 29f), CornerRadius(14f), style = Stroke(0.6f))
                val gaze = look + Offset(3f * thinking * cos(t * 3f), -1f - 2f * thinking)
                val blink = if (cycle in 0.70f..0.727f) 0.8f else (4.3f + energy * 1.4f) * eyes.coerceAtLeast(0.16f)
                repeat(2) { i ->
                    val x = if (i == 0) -7.5f else 7.5f
                    drawRoundRect(mint, gaze + Offset(x - 2f, -blink), Size(4f, blink * 2f), CornerRadius(2f))
                }
                if (speaking) {
                    repeat(5) { i ->
                        val h = 1.8f + 1.1f * sin(t * 16f + i * 1.6f)
                        drawLine(pearl, Offset(i * 2.6f - 5.2f, 8f - h), Offset(i * 2.6f - 5.2f, 8f + h), 1.3f)
                    }
                }
            }
            if (state == VoiceOrbState.LISTENING) {
                repeat(13) { i ->
                    val h = 0.8f + energy * (2f + 4f * (0.5f + 0.5f * sin(t * 10f + i))) * (1f - abs(i - 6) / 8f)
                    val x = (i - 6) * 3.6f
                    drawLine(mint, Offset(x, 32f - h), Offset(x, 32f + h), 1.6f, StrokeCap.Round)
                }
            }
        }
    }
}

private fun DrawScope.drawWing(
    path: Path,
    lift: Float,
) {
    path.reset()
    path.moveTo(15f, -9f)
    path.cubicTo(22f, -10f, 32f, -15f, 39f, -23f - lift)
    path.cubicTo(42f, -9f, 38f, 3f, 27f, 7f)
    path.lineTo(33f, 16f + lift * 0.35f)
    path.quadraticTo(21f, 16f, 14f, 8f)
    path.close()
    drawPath(path, wings)
    drawPath(path, pearl.copy(alpha = 0.55f), style = Stroke(0.5f))
    drawLine(pearl.copy(alpha = 0.46f), Offset(21f, 3f), Offset(34f, -9f - lift * 0.4f), 0.65f)
}
