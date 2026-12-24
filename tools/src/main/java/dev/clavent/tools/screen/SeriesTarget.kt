package dev.clavent.tools.screen

/**
 * Finds the one element a series step means (ADR-0097). A whole name or whole words only, and never a pick between
 * two: "Sil" is not "Silinenler", and two "Sil" buttons are a question for the model, not a guess.
 */
object SeriesTarget {
    sealed interface Found {
        data class One(val index: Int) : Found

        data class Many(val indices: List<Int>) : Found

        data object None : Found
    }

    fun find(
        query: String,
        nodes: List<UiNode>,
        editableOnly: Boolean = false,
    ): Found {
        val pool = nodes.indices.filter { !editableOnly || nodes[it].editable }
        if (query.startsWith("#")) return one(pool.filter { nodes[it].shortViewId == query.drop(1) }, nodes)
        val q = TextFinder.fold(query)
        val exact = pool.filter { i -> names(nodes[i]).any { TextFinder.fold(it) == q } }
        if (exact.isNotEmpty()) return one(exact, nodes)
        val words = words(q)
        val partial = pool.filter { i -> usable(nodes[i], nodes) && names(nodes[i]).any { holds(words(TextFinder.fold(it)), words) } }
        return one(partial, nodes)
    }

    /** Whether the text is on screen anywhere, for `expect` and `wait`. */
    fun shows(
        query: String,
        nodes: List<UiNode>,
    ): Boolean {
        if (query.startsWith("#")) return nodes.any { it.shortViewId == query.drop(1) }
        val words = words(TextFinder.fold(query))
        return nodes.any { n -> names(n).any { TextFinder.fold(it) == TextFinder.fold(query) || holds(words(TextFinder.fold(it)), words) } }
    }

    /** The field a `type` step without a target writes into: the focused one, else the only one. */
    fun field(nodes: List<UiNode>): Found {
        val fields = nodes.indices.filter { nodes[it].editable }
        fields.singleOrNull { nodes[it].focused }?.let { return Found.One(it) }
        return when (fields.size) {
            0 -> Found.None
            1 -> Found.One(fields.single())
            else -> Found.Many(fields)
        }
    }

    private fun names(n: UiNode) = listOfNotNull(n.text.takeUnless { n.passwordLike }, n.desc.takeUnless { n.passwordLike }, n.hint).filter { it.isNotBlank() }

    private fun words(folded: String) = folded.split(NOT_WORD).filter { it.isNotEmpty() }

    private fun holds(
        label: List<String>,
        query: List<String>,
    ) = query.isNotEmpty() && label.windowed(query.size).any { it == query }

    private fun acts(n: UiNode) = n.clickable || n.longClickable || n.editable || n.checkable

    /** A few words of a longer text count only on something that can be used, not in a paragraph. */
    private fun usable(
        n: UiNode,
        nodes: List<UiNode>,
    ) = acts(n) || nodes.any { acts(it) && inside(n, it) }

    /** A row and the label inside it are one place; two places, or two buttons in one place, are not. */
    private fun one(
        hits: List<Int>,
        nodes: List<UiNode>,
    ): Found {
        if (hits.isEmpty()) return Found.None
        val outer = hits.maxBy { area(nodes[it]) }
        val acting = hits.filter { acts(nodes[it]) }
        if (acting.size > 1 || hits.any { !inside(nodes[it], nodes[outer]) }) return Found.Many(hits)
        return Found.One(acting.singleOrNull() ?: hits.minBy { area(nodes[it]) })
    }

    private fun area(n: UiNode) = (n.right - n.left).toLong() * (n.bottom - n.top)

    private fun inside(
        a: UiNode,
        b: UiNode,
    ) = a.left >= b.left && a.top >= b.top && a.right <= b.right && a.bottom <= b.bottom

    private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")
}
