package dev.clavent.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.dp

/** Spacing scale (4 dp grid). Screens use these instead of ad-hoc dp values. */
object Space {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp

    /** Horizontal page margin. */
    val page = 16.dp

    /** Smallest size of anything tappable. */
    val touch = 48.dp
}

/** Motion: short, interruptible, spring-based where something moves; tweens only for fades. */
object Motion {
    const val FAST = 120
    const val NORMAL = 200
    const val SLOW = 320

    val emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Size and position changes (expanding a tool step, the composer growing). */
    fun <T> move(): FiniteAnimationSpec<T> = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

    /** Things that appear under the finger (press scale, send/stop swap). */
    fun <T> snap(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium)

    fun <T> fade(duration: Int = NORMAL): FiniteAnimationSpec<T> = tween(duration, easing = emphasized)
}
