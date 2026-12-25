package dev.clavent.ui.chat

import dev.clavent.policy.Hardline

/**
 * Tasarım 5 · uygulama haritası: the installed apps around Clavent. Most used first (usage access, if on), 24 at most,
 * never banks (hardline: Clavent cannot touch them) nor Clavent itself. Each turn of the orbit lights the next app and
 * shows one example request for it.
 */
object AppAtlas {
    data class App(
        val pkg: String,
        val label: String,
    )

    const val LIMIT = 24

    fun pick(
        apps: List<App>,
        usage: Map<String, Long>,
        blocked: (String) -> Boolean = { false },
        self: String,
    ): List<App> =
        apps.asSequence()
            .filter { it.pkg != self && !blocked(it.pkg) }
            .filterNot { Hardline.isFinancialApp(it.pkg, it.label) }
            .distinctBy { it.pkg }
            .sortedWith(
                compareByDescending<App> { usage[it.pkg] ?: 0L }
                    .thenBy { if (usage.isEmpty()) AtlasMatch.fallbackRank(it.label) else 0 }
                    .thenBy { it.label.lowercase() },
            )
            .take(LIMIT)
            .toList()

    /** The node lit on orbit [turn]; -1 with no nodes. */
    fun lit(
        turn: Int,
        size: Int,
    ): Int = if (size <= 0) -1 else Math.floorMod(turn, size)

    /** An example request for [app]: its own ideas in turn, else a plain "open it" line. */
    fun example(
        app: App,
        ideas: List<IdeaEntry>,
        turn: Int,
        fallback: (String) -> String,
    ): String {
        val own = ideas.filter { app.pkg in it.packages }
        return if (own.isEmpty()) fallback(app.label) else own[Math.floorMod(turn, own.size)].text
    }
}
