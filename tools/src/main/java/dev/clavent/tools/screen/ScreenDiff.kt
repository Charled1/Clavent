package dev.clavent.tools.screen

import dev.clavent.mcp.untrusted

/**
 * Before/after diff of two accessibility-tree reads (ADR-0056 B1).
 *
 * Elements pair by the stable ids from [IdTable] (duplicate ids pair by
 * occurrence). A paired element whose node changed (flags, hint, checked
 * state, …) is a change; unpaired elements are additions or removals. Text
 * or bounds changes get fresh ids from [IdTable], so they surface as one
 * removal plus one addition — both lines are shown, so nothing is hidden.
 * Rendering reuses [ScreenRender.line], so password values stay masked.
 */
object ScreenDiff {
    /** Indices into the after list (added/changed) and the before list (removed). */
    data class Diff(
        val added: List<Int>,
        val removed: List<Int>,
        val changed: List<Int>,
    ) {
        val totalChanges: Int get() = added.size + removed.size + changed.size
        val isEmpty: Boolean get() = totalChanges == 0
    }

    /** Rendered diff text plus the untruncated change count. */
    data class Rendered(
        val text: String,
        val totalChanges: Int,
    )

    fun diff(
        beforeIds: List<String>,
        beforeNodes: List<UiNode>,
        afterIds: List<String>,
        afterNodes: List<UiNode>,
    ): Diff {
        require(beforeIds.size == beforeNodes.size) { "before ids and nodes differ in size" }
        require(afterIds.size == afterNodes.size) { "after ids and nodes differ in size" }

        val queues = mutableMapOf<String, MutableList<Int>>()
        beforeIds.indices.forEach { index ->
            queues.getOrPut(beforeIds[index]) { mutableListOf() } += index
        }
        val positions = mutableMapOf<String, Int>()
        val matchedBefore = BooleanArray(beforeNodes.size)
        val added = mutableListOf<Int>()
        val changed = mutableListOf<Int>()

        afterIds.indices.forEach { afterIndex ->
            val id = afterIds[afterIndex]
            val queue = queues[id].orEmpty()
            val position = positions.getOrDefault(id, 0)
            if (position >= queue.size) {
                added += afterIndex
            } else {
                val beforeIndex = queue[position]
                positions[id] = position + 1
                matchedBefore[beforeIndex] = true
                if (beforeNodes[beforeIndex] != afterNodes[afterIndex]) changed += afterIndex
            }
        }
        val removed = beforeNodes.indices.filter { !matchedBefore[it] }
        return Diff(added = added, removed = removed, changed = changed)
    }

    /**
     * Compact screen text: header with change counts, then `+` added, `~`
     * changed and `-` removed lines inside the usual untrusted wrapper.
     * At most [maxChars] of body lines; the rest is summarised in a note.
     */
    fun render(
        packageName: String?,
        appLabel: String?,
        readNumber: Int,
        beforeIds: List<String>,
        beforeNodes: List<UiNode>,
        afterIds: List<String>,
        afterNodes: List<UiNode>,
        maxChars: Int,
    ): Rendered {
        require(maxChars > 0) { "maxChars must be positive" }
        val diff = diff(beforeIds, beforeNodes, afterIds, afterNodes)
        val header =
            "App: ${appLabel ?: "?"} (${packageName ?: "?"}) · read #$readNumber · ${afterNodes.size} elements · " +
                "changes +${diff.added.size} ~${diff.changed.size} -${diff.removed.size}"
        if (diff.isEmpty) return Rendered("$header\n(no element changes)", 0)

        val changedSet = diff.changed.toSet()
        val body = StringBuilder()
        var shown = 0
        var truncated = false

        fun appendLine(line: String) {
            if (truncated) return
            if (body.length + line.length > maxChars) {
                truncated = true
                return
            }
            body.append(line).append('\n')
            shown++
        }

        (diff.added + diff.changed).sorted().forEach { index ->
            val prefix = if (index in changedSet) "~ " else "+ "
            appendLine(prefix + ScreenRender.line(afterIds[index], afterNodes[index]))
        }
        if (!truncated) {
            diff.removed.forEach { index ->
                appendLine("- " + ScreenRender.line(beforeIds[index], beforeNodes[index]))
            }
        }
        if (truncated) {
            val remaining = diff.totalChanges - shown
            body.append("… ($remaining more changes; call screen_read for the full screen)\n")
        }
        return Rendered(header + "\n" + untrusted("screen", body.toString().trimEnd()), diff.totalChanges)
    }
}
