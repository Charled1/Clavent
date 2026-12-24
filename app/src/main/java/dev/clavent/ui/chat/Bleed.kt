package dev.clavent.ui.chat

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainWidth

fun bleedWidth(
    maxWidth: Int,
    bleedPx: Int,
): Int = maxWidth + 2 * bleedPx

fun bleedOffset(bleedPx: Int): Int = -bleedPx

/** Lays the content out [bleed] wider on each side than its parent allows, so a scrolling row reaches the screen edges. */
fun Modifier.bleed(bleed: Dp): Modifier =
    layout { measurable, constraints ->
        val px = bleed.roundToPx()
        if (!constraints.hasBoundedWidth) {
            val p = measurable.measure(constraints)
            return@layout layout(p.width, p.height) { p.place(0, 0) }
        }
        val wide = bleedWidth(constraints.maxWidth, px)
        val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
        layout(constraints.constrainWidth(placeable.width - 2 * px), placeable.height) {
            placeable.place(bleedOffset(px), 0)
        }
    }
