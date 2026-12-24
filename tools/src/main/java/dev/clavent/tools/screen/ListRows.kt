package dev.clavent.tools.screen

import java.util.TreeMap

/** One row of a list as shown now. [index]: its place in the whole list, when the list says it. */
data class ListRow(
    val index: Int?,
    /** The texts in it, top to bottom; a switch reads on or off. */
    val parts: List<String>,
    /** It touches the list's upper or lower edge, so part of it may be out of sight. */
    val top: Boolean,
    val bottom: Boolean,
)

/** What one screen shows of a scrollable list; the bounds say which element it is. */
data class ListPage(
    val pkg: String?,
    val rows: List<ListRow>,
    val canBack: Boolean,
    val canForward: Boolean,
    val left: Int = 0,
    val topEdge: Int = 0,
    val right: Int = 0,
    val bottomEdge: Int = 0,
)

/** The whole list a `collect` step read (ADR-0097). */
data class SeriesList(val rows: List<String>, val complete: Boolean)

/** Joins the pages of one list, each row once. Equal rows are kept apart by their place, never merged by their text. */
class ListRows {
    private val placed = TreeMap<Int, List<String>>()
    private val plain = mutableListOf<List<String>>()

    /** Rows were jumped over, so the list is not whole. */
    var gap = false
        get() = field || (placed.isNotEmpty() && placed.lastKey() - placed.firstKey() + 1 != placed.size)
        private set

    val rows: List<String> get() = (if (placed.isNotEmpty()) placed.values.toList() else plain).map { it.joinToString(" · ") }.filter { it.isNotBlank() }

    val size get() = maxOf(placed.size, plain.size)

    /** False when [page] brought nothing new. */
    fun add(page: ListPage): Boolean = if (placed.isNotEmpty() || page.rows.any { it.index != null }) place(page.rows) else append(page)

    private fun place(rows: List<ListRow>): Boolean {
        val before = placed.size
        for (r in rows) {
            val i = r.index ?: continue
            val known = placed[i].orEmpty()
            placed[i] =
                when {
                    r.parts.containsAll(known) -> r.parts
                    // Cut at the top: its first texts were on the page before.
                    r.top -> known + r.parts.filter { it !in known }
                    else -> known
                }
        }
        return placed.size > before
    }

    private fun append(page: ListPage): Boolean {
        val whole = page.rows.filterNot { (it.top && page.canBack) || (it.bottom && page.canForward) }.map { it.parts }
        val shared = (minOf(plain.size, whole.size) downTo 1).firstOrNull { plain.takeLast(it) == whole.take(it) } ?: 0
        if (shared == 0 && plain.isNotEmpty() && whole.isNotEmpty()) gap = true
        plain += whole.drop(shared)
        return whole.size > shared
    }
}

/** Which scrollable element of a screen is "the list": the largest one, but the one inside when it fills its parent. */
object ListPick {
    class Area(val size: Int, val parent: Int?, val sideways: Boolean)

    fun choose(areas: List<Area>): Int? {
        val lists = areas.indices.filter { !areas[it].sideways }
        var best = lists.maxByOrNull { areas[it].size } ?: return null
        while (true) best = lists.filter { areas[it].parent == best && areas[it].size * 5L >= areas[best].size * 2L }.maxByOrNull { areas[it].size } ?: return best
    }
}
