package dev.clavent.tools.screen

/** Pure geometry and timing behind screen_drag and screen_pinch, unit tested without a phone. */
object Gestures {
    data class DragPlan(val holdMs: Long, val moveMs: Long)

    data class Line(val x1: Float, val y1: Float, val x2: Float, val y2: Float)

    const val PINCH_MS = 400L

    /** A drag-and-drop: press and hold still (so lists and launchers pick the item up), then move. */
    fun drag(
        holdMs: Int?,
        moveMs: Int?,
    ) = DragPlan((holdMs ?: 600).coerceIn(300, 3_000).toLong(), (moveMs ?: 500).coerceIn(100, 5_000).toLong())

    /**
     * Two fingers on a horizontal line through ([cx], [cy]): zoomIn spreads them from close to wide, otherwise the reverse.
     * Every point stays on the screen.
     */
    fun pinch(
        cx: Int,
        cy: Int,
        zoomIn: Boolean,
        width: Int,
        height: Int,
    ): Pair<Line, Line> {
        val near = width * 0.05f
        val far = width * 0.3f
        val (from, to) = if (zoomIn) near to far else far to near
        val maxX = (width - 1).toFloat()
        val y = cy.toFloat().coerceIn(0f, (height - 1).toFloat())

        fun x(v: Float) = v.coerceIn(0f, maxX)
        return Line(x(cx - from), y, x(cx - to), y) to Line(x(cx + from), y, x(cx + to), y)
    }
}
