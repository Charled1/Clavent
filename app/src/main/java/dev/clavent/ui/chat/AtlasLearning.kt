package dev.clavent.ui.chat

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.pow

/**
 * What the app map learns about each app from this phone (2026-12-06, user: "YouTube için sadece lo-fi yazmasın,
 * öğrensin benim izlediklerimi"): requests the user wrote that name the app, titles that app played (its media
 * notification), and who the user talks to in a messaging app (notification title only, never the message). All of it
 * stays on the device in one small file; nothing here is logged. Each app keeps its last [PER_APP] items, ranked by how
 * often and how lately they were seen; the bundled ideas stand in only for apps with nothing learned yet.
 */
object AtlasLearning {
    @Serializable
    enum class Kind { ASKED, MEDIA, CONTACT }

    @Serializable
    data class Item(
        val pkg: String,
        val kind: Kind,
        val value: String,
        val count: Int,
        val last: Long,
    )

    const val PER_APP = 12
    const val SHOW = 6
    const val MAX_LEN = 60
    const val MAX_PROMPT = 120
    private const val SAME_SIGHTING_MS = 10 * 60_000L
    private const val HALF_LIFE_MS = 14 * 86_400_000L
    private val json = Json { ignoreUnknownKeys = true }

    private fun key(value: String) = value.trim().lowercase().replace(Regex("\\s+"), " ")

    /** How much an item weighs at [now]: its count, halved every two weeks since it was last seen. */
    fun score(
        item: Item,
        now: Long,
    ): Double = item.count * 0.5.pow((now - item.last).coerceAtLeast(0L).toDouble() / HALF_LIFE_MS)

    /**
     * Adds one sighting of [value] for [pkg]. The same value again within ten minutes is the same sighting (media
     * notifications update while one title plays) and changes nothing. Over [PER_APP] for the app, the weakest go.
     */
    fun observe(
        items: List<Item>,
        pkg: String,
        kind: Kind,
        value: String,
        now: Long,
    ): List<Item> {
        val k = key(value)
        if (k.isEmpty()) return items
        val old = items.firstOrNull { it.pkg == pkg && it.kind == kind && key(it.value) == k }
        if (old != null && now - old.last in 0 until SAME_SIGHTING_MS) return items
        val updated = old?.copy(value = value.trim(), count = old.count + 1, last = now) ?: Item(pkg, kind, value.trim(), 1, now)
        val rest = items.filter { it !== old }
        val mine = (rest.filter { it.pkg == pkg } + updated).sortedByDescending { score(it, now) }.take(PER_APP)
        return rest.filter { it.pkg != pkg } + mine
    }

    /** [pkg]'s items, strongest first. */
    fun ranked(
        items: List<Item>,
        pkg: String,
        now: Long,
    ): List<Item> = items.filter { it.pkg == pkg }.sortedWith(compareByDescending<Item> { score(it, now) }.thenByDescending { it.last })

    /**
     * Text from outside the app (a media title, a contact name) made safe to show and to put in the composer: no
     * markup, one line, [MAX_LEN] at most. Null when nothing is left.
     */
    fun clean(text: String): String? {
        val flat =
            text.replace(Regex("<[^>]*>"), " ")
                .replace(Regex("[<>\\p{Cntrl}]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        if (flat.isEmpty()) return null
        return if (flat.length <= MAX_LEN) flat else flat.take(MAX_LEN - 1).trimEnd() + "…"
    }

    /**
     * The person (or group) a messaging notification's [title] names, without the "(3 messages)" count some apps add.
     * Null for the app's own name ([appLabel], a summary) or a bare phone number (nothing to call the person by).
     */
    fun contact(
        title: String,
        appLabel: String?,
    ): String? {
        val name = clean(title.replace(Regex("\\s*\\(\\d+[^)]*\\)\\s*$"), "")) ?: return null
        if (appLabel != null && name.equals(appLabel.trim(), ignoreCase = true)) return null
        if (name.none { it.isLetter() }) return null
        return name
    }

    /** A request the user wrote, kept only when it is one short line (long ones make poor chips). */
    fun prompt(text: String): String? {
        val t = text.trim()
        if (t.isEmpty() || t.length > MAX_PROMPT || '\n' in t || '\r' in t) return null
        return t
    }

    /** [text] names the app [label] at the start of a word ("YouTube'da …" counts; "remaps" is not Maps). */
    fun mentions(
        text: String,
        label: String,
    ): Boolean {
        val name = label.trim().lowercase()
        if (name.length < 3) return false
        val t = text.lowercase()
        var at = t.indexOf(name)
        while (at >= 0) {
            if (at == 0 || !t[at - 1].isLetterOrDigit()) return true
            at = t.indexOf(name, at + 1)
        }
        return false
    }

    /**
     * The map's ideas: for every app with learned items, its [SHOW] strongest rendered by [render], in place of the
     * bundled ones; apps with nothing learned keep their bundled ideas.
     */
    fun ideas(
        bundled: List<IdeaEntry>,
        items: List<Item>,
        now: Long,
        render: (Item) -> String,
    ): List<IdeaEntry> {
        val learnedPkgs = items.map { it.pkg }.toSet()
        val learned =
            learnedPkgs.flatMap { pkg ->
                ranked(items, pkg, now).map(render).distinct().take(SHOW).map { IdeaEntry(SCENE, listOf(pkg), it) }
            }
        val kept =
            bundled.mapNotNull { e ->
                val rest = e.packages.filter { it !in learnedPkgs }
                if (rest.isEmpty()) null else e.copy(packages = rest)
            }
        return learned + kept
    }

    fun encode(items: List<Item>): String = json.encodeToString(items)

    fun decode(text: String): List<Item> = runCatching { json.decodeFromString<List<Item>>(text) }.getOrDefault(emptyList())

    private const val SCENE = "learned"
}
