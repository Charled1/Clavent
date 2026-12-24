package dev.clavent.tools.screen

/** Finds where a text is on screen: the element tree first, OCR lines only when the tree has no match (screen_find_text). */
object TextFinder {
    data class Hit(val index: Int, val text: String, val x: Int, val y: Int, val source: String, val rank: Int)

    private val FOLD = mapOf('ı' to 'i', 'İ' to 'i', 'ş' to 's', 'Ş' to 's', 'ğ' to 'g', 'Ğ' to 'g', 'ü' to 'u', 'Ü' to 'u', 'ö' to 'o', 'Ö' to 'o', 'ç' to 'c', 'Ç' to 'c')

    fun fold(s: String): String = s.map { FOLD[it] ?: it.lowercaseChar() }.joinToString("").trim().replace(Regex("""\s+"""), " ")

    /** 3 exact, 2 starts with, 1 contains, 0 no match. */
    private fun rank(
        q: String,
        text: String,
    ): Int {
        val t = fold(text)
        return when {
            t == q -> 3
            t.startsWith(q) -> 2
            t.contains(q) -> 1
            else -> 0
        }
    }

    fun find(
        query: String,
        nodes: List<UiNode>,
        ocr: List<OcrLine>,
    ): List<Hit> {
        val q = fold(query)
        if (q.isEmpty()) return emptyList()
        val tree =
            nodes.mapIndexedNotNull { i, n ->
                val best = listOfNotNull(n.text.takeUnless { n.password }, n.desc, n.hint).filter { it.isNotBlank() }.maxByOrNull { rank(q, it) } ?: return@mapIndexedNotNull null
                rank(q, best).takeIf { it > 0 }?.let { Hit(i, best, n.centerX, n.centerY, "tree", it) }
            }
        val hits =
            tree.ifEmpty {
                ocr.mapIndexedNotNull { i, l -> rank(q, l.text).takeIf { it > 0 }?.let { Hit(i, l.text, l.centerX, l.centerY, "ocr", it) } }
            }
        return hits.sortedWith(compareByDescending<Hit> { it.rank }.thenBy { it.y }.thenBy { it.x })
    }
}
