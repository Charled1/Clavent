package dev.clavent.assistant

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.clavent.ui.nebula.ClaventNebula
import dev.clavent.ui.theme.ClaventPalette
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Round 3: what the full-screen Clavent is doing. */
enum class VoiceLook { IDLE, LISTEN, THINK, TALK, WORK }

object VoiceNebula {
    /**
     * Round 3 · A: where a star at ([x], [y]) sits when the stars make room for the live screen. [progress] 0 = its own
     * place, 1 = a faint ring near the screen edge in the same direction from the centre; [depth] 0..1 spreads the ring.
     */
    fun edgeTarget(
        x: Float,
        y: Float,
        cx: Float,
        cy: Float,
        halfW: Float,
        halfH: Float,
        progress: Float,
        depth: Float,
    ): Pair<Float, Float> {
        val dx = x - cx
        val dy = y - cy
        val angle = if (dx == 0f && dy == 0f) depth * 6.2831855f else atan2(dy / halfH, dx / halfW)
        val ring = 0.88f + 0.1f * depth
        val ex = cx + cos(angle) * halfW * ring
        val ey = cy + sin(angle) * halfH * ring
        val p = progress.coerceIn(0f, 1f)
        return (x + (ex - x) * p) to (y + (ey - y) * p)
    }
}

/** The full-screen Clavent: breathes with the voice, lights the belt while thinking, makes room for the live screen. */
@Composable
fun VoiceNebula(
    look: VoiceLook,
    level: Float,
    room: Float,
    modifier: Modifier = Modifier,
) {
    val cloud = remember { ClaventNebula.constellation(CLOUD, seed = 31) }
    val depths = remember { val r = java.util.Random(5); List(CLOUD) { r.nextFloat() } }
    var t by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        val start = withFrameMillis { it }
        while (true) withFrameMillis { t = it - start }
    }
    Canvas(modifier) {
        val cx = size.width / 2
        val cy = size.height * 0.46f
        val r = size.minDimension * 0.28f
        val breath =
            when (look) {
                VoiceLook.LISTEN -> 1f + 0.18f * level
                VoiceLook.TALK -> 1f + 0.06f * sin(t / 90f)
                else -> 1f + 0.015f * sin(t / 1200f)
            }
        val dot = 1.1.dp.toPx()
        cloud.forEachIndexed { i, p ->
            val jitter = if (look == VoiceLook.TALK) 1.5.dp.toPx() * sin(t / 70f + i) else 0f
            val px = cx + p.x * r * breath + jitter
            val py = cy + p.y * r * breath
            val (x, y) = VoiceNebula.edgeTarget(px, py, cx, cy, size.width / 2, size.height / 2, room, depths[i])
            val c = if (i % 7 == 0) ClaventPalette.white else if (i % 3 == 0) ClaventPalette.indigo else ClaventPalette.cyan
            val a = ((0.45f + 0.4f * sin(t / 1400f + i * 2.4f)) * (1f - 0.45f * room)).coerceIn(0f, 1f)
            drawCircle(c.copy(alpha = a), dot * (0.7f + depths[i]), Offset(x, y))
        }
        val starsAlpha = 1f - room
        if (starsAlpha > 0.01f) {
            val lit = if (look == VoiceLook.THINK) ClaventNebula.BELT[ClaventNebula.beltLit(t)] else -1
            ClaventNebula.STARS.forEachIndexed { i, s ->
                val color =
                    when (s.kind) {
                        ClaventNebula.Kind.BETELGEUSE -> ClaventPalette.betelgeuse
                        ClaventNebula.Kind.RIGEL -> ClaventPalette.rigel
                        ClaventNebula.Kind.PLAIN -> ClaventPalette.white
                    }
                val k = if (i == lit) 1.8f else 1f
                drawCircle(color.copy(alpha = starsAlpha), s.size * 2.2.dp.toPx() * k, Offset(cx + s.x * r * breath, cy + s.y * r * breath))
            }
            if (look == VoiceLook.LISTEN) {
                drawCircle(
                    ClaventPalette.cyan.copy(alpha = (0.25f + 0.5f * level) * starsAlpha),
                    r * 1.35f + level * 14.dp.toPx(),
                    Offset(cx, cy),
                    style = Stroke(1.5.dp.toPx()),
                )
            }
        }
    }
}

private const val CLOUD = 260
