package dev.clavent.ui.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.sin

internal const val FLIGHT_MS = 1540L
private const val OUTBOUND_MS = 680f
private const val RETURN_MS = 900f

/** Accelerate into an arc, touch the near edge of the app, then glide home. */
internal fun flightProgress(elapsed: Long): Float {
    val t =
        when {
            elapsed < 0L || elapsed >= FLIGHT_MS -> return 0f
            elapsed < OUTBOUND_MS -> elapsed / OUTBOUND_MS
            elapsed < RETURN_MS -> return 1f
            else -> (FLIGHT_MS - elapsed) / (FLIGHT_MS - RETURN_MS)
        }
    return t * t * (3f - 2f * t)
}

/** An outbound arc and a lower return arc. Both have zero speed at the contact and home positions. */
internal fun flightPoint(origin: Offset, destination: Offset, elapsed: Long): Offset {
    val p = flightProgress(elapsed)
    val delta = destination - origin
    val normal = Offset(-delta.y, delta.x)
    val bend = if (elapsed < RETURN_MS) 0.29f else -0.18f
    return origin + delta * p + normal * (4f * p * (1f - p) * bend)
}

internal fun DrawScope.drawFlight(
    holder: MikrokosmosHolder,
    cache: MikrokosmosCache,
    now: Long,
) {
    val index = holder.primary
    val k = cache.k
    val origin = Offset(cache.geom.cx, cache.geom.cy)
    val valid = index in holder.init.indices
    val target = if (valid) Offset(holder.x[index], holder.y[index]) * k else origin
    val delta = target - origin
    val distance = delta.getDistance()
    val axis = if (distance > 0f) delta / distance else Offset.Zero
    val elapsed = if (valid && !holder.reduceMotion && holder.mode == MikrokosmosMode.IDLE && holder.flightStartMs >= 0L) {
        now - holder.flightStartMs
    } else -1L
    val radius = if (valid) cache.geom.layout.orbDiameters[index] * k * 0.5f else 0f
    val destination = origin + axis * (distance - radius - 15f * k).coerceAtLeast(0f)
    val p = flightProgress(elapsed)
    val here = flightPoint(origin, destination, elapsed)
    val cycle = if (holder.reduceMotion) 0.1f else (now % 6000L) / 6000f
    if (elapsed in 1L until FLIGHT_MS) {
        // The tail follows the exact path of the character, including the turn home.
        repeat(10) { i ->
            val spot = flightPoint(origin, destination, elapsed - (i + 1) * 19L)
            val strength = (10 - i) / 10f * (p * 5f).coerceAtMost(1f)
            drawCircle(dev.clavent.ui.theme.LivePalette.mint.copy(alpha = 0.65f * strength), (0.6f + strength * 2f) * k, spot)
        }
        val ripple = (elapsed - OUTBOUND_MS) / 540f
        if (ripple in 0f..1f) {
            drawCircle(dev.clavent.ui.theme.LivePalette.mint.copy(alpha = (1f - ripple) * 0.85f),
                radius + (3f + 16f * ripple) * k, target, style = Stroke(1.6f * k))
        }
    }
    val bank = if (elapsed < RETURN_MS) 1f else -1f
    val airborne = 4f * p * (1f - p)
    withTransform({ rotate(axis.x * bank * 18f * airborne, here) }) {
        drawCompanion(
            cache.wing, here, (78f - 39f * p) * k, cycle,
            thinking = if (holder.mode == MikrokosmosMode.WORKING) 1f else 0f,
            look = axis * (2f + p),
            flap = airborne * 10f * sin(elapsed * 0.042f),
        )
    }
}
