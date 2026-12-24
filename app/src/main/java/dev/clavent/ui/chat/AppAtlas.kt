package dev.clavent.ui.chat

import dev.clavent.chat.ChatItem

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
    private const val INNER = 8

    fun pick(
        apps: List<App>,
        usage: Map<String, Long>,
        blocked: (String) -> Boolean = { false },
        self: String,
    ): List<App> =
        apps.asSequence()
            .filter { it.pkg != self && !blocked(it.pkg) }
            .filterNot { dev.clavent.policy.Hardline.isFinancialApp(it.pkg, it.label) }
            .distinctBy { it.pkg }
            .sortedWith(
                compareByDescending<App> { usage[it.pkg] ?: 0L }
                    .thenBy { if (usage.isEmpty()) MikrokosmosMatch.fallbackRank(it.label) else 0 }
                    .thenBy { it.label.lowercase() },
            )
            .take(LIMIT)
            .toList()

    /** Inner and outer ring sizes for [n] nodes. */
    fun rings(n: Int): Pair<Int, Int> = minOf(n, INNER) to maxOf(0, n - INNER)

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

    /** The band under the map: every idea for [app], or one plain "open it" line when it has none. */
    fun band(
        app: App,
        ideas: List<IdeaEntry>,
        fallback: (String) -> String,
    ): List<Idea> {
        val own = ideas.filter { app.pkg in it.packages }.map { Idea(it.text, app.pkg) }
        return own.ifEmpty { listOf(Idea(fallback(app.label), app.pkg)) }
    }

    /** Typed text names this app (two letters for the whole text, three for one word of it). */
    fun matches(
        typed: String,
        label: String,
    ): Boolean {
        val q = typed.trim().lowercase()
        val name = label.lowercase()
        if (q.length < 2) return false
        return name.startsWith(q) || q.split(' ', '\'', '’').any { it.length >= 3 && name.startsWith(it) } || q.contains(name)
    }

    /** Stars Clavent throws at the app it picks. */
    const val STARS = 3
    private const val STAR_GAP = 0.15f

    /** How far star [k] has flown (0 at Clavent, 1 on the app) when the throw is [t] (0..1) along; stars leave in turn. */
    fun starProgress(
        t: Float,
        k: Int,
    ): Float = ((t - k * STAR_GAP) / (1f - (STARS - 1) * STAR_GAP)).coerceIn(0f, 1f)

    /**
     * Where star [k] is at flight progress [p], Clavent at (0,0) and the app at ([tx],[ty]): a curve bent to one side,
     * each star a little differently, so they look thrown rather than slid.
     */
    fun starAt(
        p: Float,
        k: Int,
        tx: Float,
        ty: Float,
    ): Pair<Float, Float> {
        val bend = (if (k % 2 == 0) 0.25f else -0.25f) * (1f + k * 0.3f)
        val cx = tx / 2 - ty * bend
        val cy = ty / 2 + tx * bend
        val a = 2 * (1 - p) * p
        val b = p * p
        return (a * cx + b * tx) to (a * cy + b * ty)
    }
}

/** Keep the first map visible until an answer or notice needs the transcript. */
internal fun isAtlasTurn(items: List<ChatItem>): Boolean =
    items.firstOrNull() is ChatItem.User &&
        items.asSequence().drop(1).all { it is ChatItem.Tool || it is ChatItem.Reasoning }
