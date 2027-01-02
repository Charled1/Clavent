package dev.clavent.navpaths

import dev.clavent.tools.screen.TextFinder
import dev.clavent.tools.screen.UiNode
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** One kind of recorded step (spec 2026-11-27-nav-paths-design §5.1). TYPE only marks where the main model types. */
enum class StepKind { LAUNCH, TAP, LONG_TAP, SCROLL, KEY, TYPE }

/** How an element is found again: class, view id and visible name; never coordinates or the e12-style ids. */
@Serializable
data class Target(
    val viewId: String?,
    val className: String,
    val label: String?,
) {
    /** Without an id or a name the element cannot be found again safely. */
    val recordable: Boolean get() = viewId != null || label != null

    /** A keypad digit, a time or a day: what the user asked for this once, so it is input like typed text. */
    val isInput: Boolean get() = label != null && INPUT.matches(label.trim())

    fun matches(n: UiNode): Boolean = className == n.className && viewId == n.viewId && label == labelOf(n)

    companion object {
        private val INPUT = Regex("""\d[\d.,:/]*""")

        fun of(n: UiNode) = Target(n.viewId, n.className, labelOf(n))

        // A field's text is what the user typed (or a draft): it is never stored, so fields are found by id alone.
        private fun labelOf(n: UiNode) = if (n.editable) null else n.text?.takeIf(String::isNotBlank) ?: n.desc?.takeIf(String::isNotBlank)
    }
}

@Serializable
data class NavStep(
    val kind: StepKind,
    val pkg: String?,
    val target: Target? = null,
    val direction: String? = null,
    val key: String? = null,
    val packageVersion: Long? = null,
    val screen: String? = null,
    val beforeScreen: String? = null,
)

/**
 * E9 (spec 2026-11-28-skill-lifecycle-design): a new route is on TRIAL; a full replay makes it ACTIVE; a replay that
 * finds a different screen or fails a step SUSPENDS it (never offered). Routes saved before E9 read as ACTIVE.
 */
enum class RouteState { TRIAL, ACTIVE, SUSPENDED }

/** A saved route: the taps of a successful chat turn, up to its first typing step. */
data class NavPath(
    val id: Long = 0,
    val pkg: String,
    val request: String,
    val steps: List<NavStep>,
    val createdAt: Long,
    val lastUsedAt: Long,
    val uses: Int = 0,
    val state: RouteState = RouteState.ACTIVE,
) {
    fun sameSteps(o: NavPath): Boolean = pkg == o.pkg && steps.map { it.copy(screen = null, beforeScreen = null) } == o.steps.map { it.copy(screen = null, beforeScreen = null) }

    /** Names of the tapped elements, for summaries; the app itself is named by the caller. */
    fun labels(): List<String> =
        steps.filter { it.kind == StepKind.TAP || it.kind == StepKind.LONG_TAP }
            .mapNotNull { s -> s.target?.let { it.label ?: it.viewId?.substringAfter(":id/") } }

    /**
     * Whether this route may serve [message]. A tapped name that came from the first request (a person, a page) must be
     * asked for again; a route saved with input keys never fits. The decision model alone is not sure enough (2026-12-22).
     */
    fun fits(message: String): Boolean {
        if (steps.any { it.target?.isInput == true }) return false
        val then = words(request)
        val now = words(message)
        return labels().flatMap(::words).filter { w -> then.any { it.startsWith(w) } }.all { w -> now.any { it.startsWith(w) } }
    }

    private fun words(s: String): List<String> = TextFinder.fold(s).split(NOT_WORD).filter { it.length > 1 }

    val endsInTyping: Boolean get() = steps.lastOrNull()?.kind == StepKind.TYPE

    private companion object {
        val NOT_WORD = Regex("""[^\p{L}\d]+""")
    }
}

object NavPathCodec {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(NavStep.serializer())

    fun encode(steps: List<NavStep>): String = json.encodeToString(serializer, steps)

    fun decode(text: String): List<NavStep> = json.decodeFromString(serializer, text)
}

/** Derived from the saved paths, so forgetting a path also drops its private transitions. */
data class ScreenMap(val screens: Set<String>, val edges: Set<Pair<String, String>>)

fun screenMap(
    paths: List<NavPath>,
    pkg: String,
): ScreenMap {
    val nodes = mutableSetOf<String>()
    val edges = mutableSetOf<Pair<String, String>>()
    for (path in paths) {
        var last: String? = null
        for (step in path.steps) {
            val here = step.screen?.takeIf { step.pkg == pkg }
            if (here != null) {
                nodes += here
                if (last != null && last != here) edges += last to here
            }
            last = here
        }
    }
    return ScreenMap(nodes, edges)
}

/** Structural identity only. Labels, editable contents and coordinates do not enter the map. */
fun screenKey(nodes: List<UiNode>): String? {
    val structure =
        nodes.mapNotNull { node ->
            node.viewId?.takeIf { it.isNotBlank() }?.let { node.className + "/" + it }
        }.distinct().sorted()
    if (structure.isEmpty()) return null
    return java.security.MessageDigest.getInstance("SHA-256").digest(structure.joinToString("\n").toByteArray())
        .take(12).joinToString("") { "%02x".format(it) }
}
