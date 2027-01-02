package dev.clavent.ui.welcome

import android.animation.ValueAnimator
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import dev.clavent.brain.Motion
import dev.clavent.ui.chat.drawCompanion

/**
 * The first start (ADR-0124): the face the system opened the app with falls asleep in the dark, half opens its eyes once,
 * then wakes, shakes its wings and the light comes on. Every value is a function of the time since the start, so any moment of it can be tested.
 */
internal object Waking {
    const val TOTAL_MS = 3_600L

    /** 0 closed, 1 open; falls asleep first and is half open once before it really wakes. */
    fun eyes(ms: Long): Float = Motion.of(Motion.Curve.WAKING_EYES, ms)

    /** How bright the face is: dim while it sleeps. */
    fun light(ms: Long): Float = Motion.of(Motion.Curve.WAKING_LIGHT, ms)

    /** The page's own colour comes up from black behind it. */
    fun day(ms: Long): Float = Motion.of(Motion.Curve.WAKING_DAY, ms)

    fun flap(ms: Long): Float = Motion.of(Motion.Curve.WAKING_FLAP, ms)

    fun words(ms: Long): Float = Motion.of(Motion.Curve.WAKING_WORDS, ms)
}

/** Milliseconds since the waking began; stands at its end at once when [still] or after a tap set [skip]. */
@Composable
internal fun wakingTime(skip: Boolean): Long {
    var ms by remember { mutableLongStateOf(if (skip || !ValueAnimator.areAnimatorsEnabled()) Waking.TOTAL_MS else 0L) }
    LaunchedEffect(skip) {
        if (skip) ms = Waking.TOTAL_MS
        val start = withFrameMillis { it } - ms
        while (ms < Waking.TOTAL_MS) withFrameMillis { ms = it - start }
    }
    return ms.coerceAtMost(Waking.TOTAL_MS)
}

/** The face at [ms] of its waking; afterwards it breathes and blinks as everywhere else ([cycle] 0..1). */
@Composable
internal fun WakingFace(
    ms: Long,
    cycle: () -> Float,
    modifier: Modifier,
) {
    val wing = remember { Path() }
    Canvas(modifier.graphicsLayer { alpha = Waking.light(ms) }) {
        drawCompanion(wing, center, size.minDimension, cycle(), look = Offset.Zero, flap = Waking.flap(ms), eyes = Waking.eyes(ms))
    }
}
