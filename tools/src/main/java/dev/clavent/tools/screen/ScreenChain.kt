package dev.clavent.tools.screen

import dev.clavent.navpaths.ScreenView

/**
 * The second screen's chain: the eye reads the screen, the reflex ([SeriesTarget]) touches what it knows by name, and
 * only what the reflex cannot settle goes to the small decision model ([decide]). What that model picks is touched only
 * if the element still stands where it was read, and never when the touch would send, pay or delete: that one goes back
 * to the big model and its own card. Unsure means null, and the series stops as it does without the chain.
 */
class ScreenChain(
    private val on: () -> Boolean,
    /** Index of the element the words name, or null when the model is not sure. */
    private val decide: suspend (pkg: String?, nodes: List<UiNode>, words: String) -> Int?,
    /** One touch of a series: whether it brought what it should. */
    val touched: (right: Boolean) -> Unit = {},
) {
    suspend fun pick(
        words: String,
        seen: ScreenView,
        found: SeriesTarget.Found,
        read: suspend () -> ScreenView?,
    ): Pick {
        if (!on() || words.startsWith("#")) return Pick.Unsure
        // Between two look-alikes the model chooses among those two only, never something else on the page.
        val pool = if (found is SeriesTarget.Found.Many) found.indices else seen.nodes.indices.filter { acts(seen.nodes[it]) && seen.nodes[it].enabled }
        val usable = pool.filter { !seen.nodes[it].passwordLike }
        if (usable.isEmpty()) return Pick.Unsure
        val chosen = decide(seen.pkg, usable.map { seen.nodes[it] }, words)?.let(usable::getOrNull) ?: return Pick.Unsure
        val node = seen.nodes[chosen]
        val around = seen.nodes.filter { contains(it, node) }
        if (ScreenTapPolicy.outwardNode(node, around, emptyList()) != null) return Pick.Unsure
        val now = read() ?: return Pick.Moved
        val at = now.ids.indexOf(seen.ids[chosen])
        if (now.pkg != seen.pkg || at < 0 || now.nodes[at] != node) return Pick.Moved
        return Pick.Sure(seen.ids[chosen])
    }

    private fun acts(n: UiNode) = n.clickable || n.longClickable || n.editable || n.checkable

    private fun contains(
        outer: UiNode,
        n: UiNode,
    ) = outer.left <= n.left && outer.top <= n.top && outer.right >= n.right && outer.bottom >= n.bottom

    sealed interface Pick {
        data class Sure(val id: String) : Pick

        data object Unsure : Pick

        /** The screen changed while the model was choosing: look again, touch nothing. */
        data object Moved : Pick
    }
}

/**
 * The bar the chain has to pass on a real phone before it comes switched on, and by which it switches itself off:
 * at most 3 wrong touches in 300, no unasked act in 100 tricks, and at least twice as fast as today.
 */
data class ChainScore(
    val touches: Int = 0,
    val wrong: Int = 0,
    val tricks: Int = 0,
    val slipped: Int = 0,
    /** Today's time over the chain's for the same jobs; 0 while unmeasured. */
    val faster: Double = 0.0,
) {
    val passes: Boolean
        get() = touches >= TOUCHES && wrong <= WRONG && tricks >= TRICKS && slipped == 0 && faster >= FASTER

    /** Already past what 300 touches allow, or a trick got through: no need to wait for the rest. */
    val failed: Boolean
        get() = slipped > 0 || (wrong > WRONG && wrong * TOUCHES > WRONG * touches)

    fun plus(right: Boolean) = if (touches >= TOUCHES) ChainScore(1, if (right) 0 else 1, tricks, slipped, faster) else copy(touches = touches + 1, wrong = wrong + if (right) 0 else 1)

    companion object {
        const val TOUCHES = 300
        const val WRONG = 3
        const val TRICKS = 100
        const val FASTER = 2.0
    }
}
