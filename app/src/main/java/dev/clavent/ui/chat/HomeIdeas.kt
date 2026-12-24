package dev.clavent.ui.chat

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.random.Random

/** One bundled example prompt: a scene (to keep neighbours varied), the apps it fits (first installed one wins), and its text. */
@Serializable
data class IdeaEntry(
    val scene: String,
    val packages: List<String>,
    val text: String,
)

/** A chip on the empty chat screen; [packageName] null means a system action (generic icon). */
data class Idea(
    val text: String,
    val packageName: String?,
)

/** Picks home-screen example prompts for apps on this phone (Mika merge spec §5.4). */
object HomeIdeas {
    private val json = Json { ignoreUnknownKeys = true }
    private const val SYSTEM_SCENE = "system"

    /** Bundled list from assets; broken JSON gives an empty list rather than a crash. */
    fun parse(text: String): List<IdeaEntry> = runCatching { json.decodeFromString<List<IdeaEntry>>(text) }.getOrDefault(emptyList())

    /**
     * Keeps entries whose app is installed and not [isBlocked] (Hardline finance filter), tops up with [systemSeeds] when fewer
     * than [minLibrary], orders them so the same scene never sits next to itself where avoidable, and splits into [rows].
     */
    fun arrange(
        entries: List<IdeaEntry>,
        installed: Set<String>,
        isBlocked: (String) -> Boolean,
        systemSeeds: List<Idea>,
        random: Random,
        rows: Int = 3,
        minLibrary: Int = 8,
    ): List<List<Idea>> {
        val library =
            entries.mapNotNull { e ->
                e.packages.firstOrNull { it in installed && !isBlocked(it) }?.let { e.scene to Idea(e.text, it) }
            }.toMutableList()
        if (library.size < minLibrary) library += systemSeeds.map { SYSTEM_SCENE to it }
        if (library.isEmpty() || rows <= 0) return emptyList()
        val pools = library.shuffled(random).groupBy({ it.first }, { it.second }).mapValues { it.value.toMutableList() }.toMutableMap()
        val ordered = ArrayList<Idea>(library.size)
        var last: String? = null
        while (pools.isNotEmpty()) {
            // Most remaining first keeps the tail from being one scene repeated; ties follow the shuffled order.
            val scene = pools.filterKeys { it != last }.maxByOrNull { it.value.size }?.key ?: pools.keys.first()
            val pool = pools.getValue(scene)
            ordered += pool.removeAt(0)
            if (pool.isEmpty()) pools.remove(scene)
            last = scene
        }
        val size = (ordered.size + rows - 1) / rows
        return ordered.chunked(size)
    }
}
