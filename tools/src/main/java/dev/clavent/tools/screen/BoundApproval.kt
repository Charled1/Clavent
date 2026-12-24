package dev.clavent.tools.screen

import kotlin.math.abs

/**
 * Research 8.3: an approval is for one target in one app. While the card is up the screen can change (a message
 * arrives, the list scrolls, another app comes forward), so after the user says yes the screen is read again and the
 * tap or send goes through only if the approved element is still there. One approval covers one call; it is never
 * reused (the card is asked per call and the binding lives only inside that call).
 */
object BoundApproval {
    /** How far (px) the approved element may move and still count as the same one: a banner or IME shift, not a scroll. */
    const val MOVE_TOLERANCE = 120

    data class Bound(
        val pkg: String?,
        /** The element approved, or for a coordinate tap the innermost element under the point (null on canvas). */
        val node: UiNode?,
        val x: Int?,
        val y: Int?,
    )

    sealed interface Recheck {
        /** Still the approved target; [index] is the fresh node to act on (null for a coordinate tap). */
        data class Same(val index: Int?) : Recheck

        /** [reason] goes to the agent; [why] and [pkg] build the user's notice. */
        data class Changed(
            val reason: String,
            val why: ScreenChange.Why = ScreenChange.Why.GONE,
            val pkg: String? = null,
        ) : Recheck
    }

    fun bind(
        pkg: String?,
        node: UiNode?,
        x: Int?,
        y: Int?,
        containing: List<UiNode> = emptyList(),
    ): Bound = if (node != null) Bound(pkg, node, null, null) else Bound(pkg, containing.firstOrNull(), x, y)

    fun recheck(
        bound: Bound,
        pkg: String?,
        nodes: List<UiNode>,
    ): Recheck {
        if (pkg != bound.pkg) return Recheck.Changed("another app is in front now (${pkg ?: "?"})", ScreenChange.Why.OTHER_APP, pkg)
        if (bound.x != null && bound.y != null) {
            val now = nodesAt(nodes, bound.x, bound.y).firstOrNull()
            val same = (now == null && bound.node == null) || (now != null && bound.node != null && sameElement(bound.node, now, 0))
            return if (same) Recheck.Same(null) else Recheck.Changed("a different element is under that point now", ScreenChange.Why.DIFFERENT)
        }
        val approved = bound.node ?: return Recheck.Changed("nothing was bound")
        val index = nodes.indexOfFirst { sameElement(approved, it, MOVE_TOLERANCE) }
        return if (index >= 0) Recheck.Same(index) else Recheck.Changed("\"${approved.label ?: approved.shortViewId ?: "the element"}\" is no longer on screen")
    }

    /** Same kind, id and name, near the same place. A field's own text is a draft that may change; its hint does not. */
    private fun sameElement(
        a: UiNode,
        b: UiNode,
        tolerance: Int,
    ): Boolean {
        if (a.className != b.className || a.viewId != b.viewId || a.editable != b.editable) return false
        val named = if (a.editable) a.hint == b.hint else a.text == b.text && a.desc == b.desc
        return named && abs(a.centerX - b.centerX) <= tolerance && abs(a.centerY - b.centerY) <= tolerance
    }
}
