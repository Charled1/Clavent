package dev.clavent.tools.screen

/** Plain description of one accessibility node, free of Android types so it can be unit tested. */
data class UiNode(
    val className: String,
    val text: String?,
    val desc: String?,
    val hint: String? = null,
    val viewId: String?,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val clickable: Boolean = false,
    val longClickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val focused: Boolean = false,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val password: Boolean = false,
) {
    /**
     * Something the tree can read or act on. A non-actionable node with only a description (Unity's
     * "Game view" SurfaceView) does not count: desc/hint alone are decoration without a way to use them
     * (M-11, found on device with Royal Match).
     */
    val useful
        get() = text != null || clickable || longClickable || editable || scrollable || checkable

    /** A10: a real password field, or an editable field that only looks like one (unmarked app). */
    val passwordLike: Boolean
        get() =
            password ||
                looksLikePasswordField(
                    className = className,
                    viewId = viewId,
                    hint = hint,
                    editable = editable,
                )

    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2

    /** Text a person would use to name this element. */
    val label: String? get() = text?.takeIf { it.isNotBlank() } ?: desc?.takeIf { it.isNotBlank() } ?: hint?.takeIf { it.isNotBlank() }

    val shortViewId: String? get() = viewId?.substringAfter(":id/")

    /** Identity across reads: same element if class, id, label and position match. */
    fun signature() = "$className|$viewId|${text.orEmpty()}|${desc.orEmpty()}|$left,$top,$right,$bottom"

    fun isInteresting() = label != null || clickable || editable || scrollable || checkable
}

/** Elements under a screen point, innermost first: a bare icon button has no label but must still be found (K1). */
fun nodesAt(
    nodes: List<UiNode>,
    x: Int,
    y: Int,
): List<UiNode> =
    nodes
        .filter { x in it.left..it.right && y in it.top..it.bottom }
        .sortedBy { (it.right - it.left) * (it.bottom - it.top) }

/**
 * Masks fields `password_fill` filled (G0/Y-2): a field the app did not mark as a
 * password field would otherwise return the saved password in plain text on the
 * next read. Matching nodes (same package + view id) become password nodes with
 * the text replaced by bullets; a description repeating the secret is dropped.
 */
fun maskFilledPasswordFields(
    packageName: String?,
    nodes: List<UiNode>,
    maskedFields: Set<Pair<String, String>>,
): List<UiNode> {
    if (packageName.isNullOrBlank() || maskedFields.isEmpty()) return nodes
    return nodes.map { node ->
        val viewId = node.viewId
        if (viewId == null || (packageName to viewId) !in maskedFields) {
            node
        } else {
            node.copy(
                password = true,
                text = if (node.text.isNullOrEmpty()) node.text else "••••",
                desc = node.desc?.takeUnless { it == node.text },
            )
        }
    }
}

/**
 * Gives elements short ids (e1, e2, …) that stay stable while the element is unchanged,
 * so the model can act by id instead of guessing coordinates. Resets when the app changes.
 */
class IdTable {
    private var pkg: String? = null
    private val ids = HashMap<String, String>()
    private var next = 1
    var reads = 0
        private set

    // O-7: one IdTable serves every screen tool, and MCP calls can run concurrently;
    // unsynchronized HashMap/counter access could hand one element two ids (or corrupt).
    @Synchronized
    fun assign(
        packageName: String?,
        nodes: List<UiNode>,
    ): List<String> {
        if (packageName != pkg) {
            pkg = packageName
            ids.clear()
            next = 1
        }
        reads++
        return nodes.map { n -> ids.getOrPut(n.signature()) { "e${next++}" } }
    }
}

object ScreenRender {
    private const val MAX_LABEL = 120

    fun line(
        id: String,
        n: UiNode,
    ): String =
        buildString {
            append('[').append(id).append("] ")
            append(n.className.substringAfterLast('.'))
            val label =
                when {
                    n.passwordLike && n.text != null -> "••••"
                    else -> n.text?.takeIf { it.isNotBlank() }
                }
            label?.let { append(" \"").append(it.oneLine().take(MAX_LABEL)).append('"') }
            // A10: a password field's description can repeat the typed secret; it never renders.
            n.desc?.takeIf { !n.passwordLike && it.isNotBlank() && it != n.text }?.let {
                append(" (").append(it.oneLine().take(MAX_LABEL)).append(')')
            }
            if (n.text.isNullOrBlank()) {
                n.hint?.takeIf { it.isNotBlank() }?.let {
                    append(
                        " hint=\"",
                    ).append(it.oneLine().take(MAX_LABEL)).append('"')
                }
            }
            n.shortViewId?.let { append(" #").append(it) }
            val flags = flags(n)
            if (flags.isNotEmpty()) append(" {").append(flags.joinToString(",")).append('}')
            append(" @").append(n.centerX).append(',').append(n.centerY)
        }

    private fun flags(n: UiNode): List<String> =
        buildList {
            if (n.clickable) add("click")
            if (n.longClickable) add("long")
            if (n.editable) add("edit")
            if (n.scrollable) add("scroll")
            if (n.checkable) add(if (n.checked) "checked" else "unchecked")
            if (n.focused) add("focused")
            if (n.selected) add("selected")
            if (!n.enabled) add("disabled")
        }

    /** One element as JSON (gap list 2026-12-05, ui_dump_json): same id, text rules and flags as [line]. */
    fun json(
        id: String,
        n: UiNode,
    ): kotlinx.serialization.json.JsonObject =
        kotlinx.serialization.json.buildJsonObject {
            put("id", kotlinx.serialization.json.JsonPrimitive(id))
            put("type", kotlinx.serialization.json.JsonPrimitive(n.className.substringAfterLast('.')))
            val text =
                if (n.passwordLike && n.text != null) {
                    "••••"
                } else {
                    n.text?.takeIf { it.isNotBlank() }?.take(MAX_LABEL)
                }
            text?.let { put("text", kotlinx.serialization.json.JsonPrimitive(it)) }
            if (!n.passwordLike) {
                n.desc?.takeIf { it.isNotBlank() && it != n.text }?.let {
                    put("desc", kotlinx.serialization.json.JsonPrimitive(it.take(MAX_LABEL)))
                }
            }
            n.hint?.takeIf { it.isNotBlank() }?.let {
                put("hint", kotlinx.serialization.json.JsonPrimitive(it.take(MAX_LABEL)))
            }
            n.shortViewId?.let { put("view_id", kotlinx.serialization.json.JsonPrimitive(it)) }
            put(
                "bounds",
                kotlinx.serialization.json.JsonArray(
                    listOf(n.left, n.top, n.right, n.bottom).map { kotlinx.serialization.json.JsonPrimitive(it) },
                ),
            )
            put("x", kotlinx.serialization.json.JsonPrimitive(n.centerX))
            put("y", kotlinx.serialization.json.JsonPrimitive(n.centerY))
            put("flags", kotlinx.serialization.json.JsonArray(flags(n).map { kotlinx.serialization.json.JsonPrimitive(it) }))
            if (n.passwordLike) put("password", kotlinx.serialization.json.JsonPrimitive(true))
        }

    /** The whole screen as one JSON document; [hidden] elements are left out, at most [maxNodes] are listed. */
    fun document(
        packageName: String?,
        ids: List<String>,
        nodes: List<UiNode>,
        hidden: Set<Int>,
        maxNodes: Int,
    ): String {
        val shown = nodes.indices.filter { it !in hidden }
        val doc =
            kotlinx.serialization.json.buildJsonObject {
                put("package", kotlinx.serialization.json.JsonPrimitive(packageName.orEmpty()))
                put("elements", kotlinx.serialization.json.JsonArray(shown.take(maxNodes).map { json(ids[it], nodes[it]) }))
                if (shown.size > maxNodes) put("more", kotlinx.serialization.json.JsonPrimitive(shown.size - maxNodes))
                if (hidden.isNotEmpty()) put("hidden", kotlinx.serialization.json.JsonPrimitive(hidden.size))
            }
        return doc.toString()
    }

    fun fingerprint(
        packageName: String?,
        nodes: List<UiNode>,
    ): Int = (packageName.orEmpty() + nodes.joinToString("\n") { it.signature() + it.checked + it.focused }).hashCode()

    private fun String.oneLine() = replace('\n', ' ').replace('\r', ' ')
}
