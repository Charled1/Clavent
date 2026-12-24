package dev.clavent.chat

/** Stitch 33: one node of the open chat's background-agent tree — a job, or a subagent. */
enum class AgentKind { JOB, SUBAGENT }

enum class AgentStatus { RUNNING, STOPPING, UNKNOWN, FAILED, KILLED, STOPPED, COMPLETED }

/**
 * A background job or subagent under the chat's main agent. [detail] exists only for jobs (the engine's job list
 * carries it); [tokens]/[costCny]/[toolCount]/[currentTool]/[resultText] exist only for subagents the engine
 * reported them for, else null. [job] is the job itself for JOB nodes.
 */
data class AgentTreeNode(
    val id: String,
    val kind: AgentKind,
    val label: String,
    val status: AgentStatus,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val detail: String? = null,
    val job: JobInfo? = null,
    val tokens: Long? = null,
    val costCny: Double? = null,
    val toolCount: Int? = null,
    val currentTool: String? = null,
    val resultText: String? = null,
    val children: List<AgentTreeNode> = emptyList(),
) {
    val running: Boolean get() = status == AgentStatus.RUNNING || status == AgentStatus.STOPPING
}

/**
 * The tree under the implicit root — the open chat's main agent, which owns every job (`owner == sessionId`) and
 * every subagent (`listDescendants(sessionId)`).
 */
data class AgentTree(
    val children: List<AgentTreeNode>,
    val rootStartedAt: Long? = null,
    val rootFinishedAt: Long? = null,
) {
    /** Pre-order flattening with each node's depth below the root (0 = direct child of the main agent). */
    fun flatten(): List<Pair<AgentTreeNode, Int>> {
        val out = mutableListOf<Pair<AgentTreeNode, Int>>()

        fun walk(
            node: AgentTreeNode,
            depth: Int,
        ) {
            out += node to depth
            node.children.forEach { walk(it, depth + 1) }
        }
        children.forEach { walk(it, 0) }
        return out
    }

    val runningCount: Int get() = flatten().count { it.first.running }

    /** Deepest level below the main agent (0 for an empty tree, 1 for flat jobs/subagents only). */
    val maxDepth: Int get() = flatten().maxOfOrNull { it.second + 1 } ?: 0

    /** Sum of the subagents' tokens, but only when every subagent reported them — a partial sum would lie. */
    val totalTokens: Long?
        get() {
            val subs = flatten().map { it.first }.filter { it.kind == AgentKind.SUBAGENT }
            if (subs.isEmpty()) return null
            val values = subs.mapNotNull { it.tokens }
            return if (values.size == subs.size) values.sum() else null
        }

    /** Sum of the subagents' CNY cost, under the same every-subagent rule as [totalTokens]. */
    val totalCostCny: Double?
        get() {
            val subs = flatten().map { it.first }.filter { it.kind == AgentKind.SUBAGENT }
            if (subs.isEmpty()) return null
            val values = subs.mapNotNull { it.costCny }
            return if (values.size == subs.size) values.sum() else null
        }

    /** The most recently finished subagent that reported a result — the result card's node, if any. */
    fun latestResult(): AgentTreeNode? =
        flatten().map { it.first }
            .filter {
                it.kind == AgentKind.SUBAGENT && it.status == AgentStatus.COMPLETED && !it.resultText.isNullOrBlank()
            }
            .maxByOrNull { it.finishedAt ?: it.startedAt ?: 0L }
}

/**
 * Status order on screen: what still works first, finished last. The enum's declaration order is the rank order,
 * with KILLED and STOPPED sharing one tier. Ties keep input order (stable sort).
 */
private fun statusRank(status: AgentStatus): Int =
    when (status) {
        AgentStatus.RUNNING -> AgentStatus.RUNNING.ordinal
        AgentStatus.STOPPING -> AgentStatus.STOPPING.ordinal
        AgentStatus.UNKNOWN -> AgentStatus.UNKNOWN.ordinal
        AgentStatus.FAILED -> AgentStatus.FAILED.ordinal
        AgentStatus.KILLED, AgentStatus.STOPPED -> AgentStatus.KILLED.ordinal
        AgentStatus.COMPLETED -> AgentStatus.COMPLETED.ordinal
    }

private val siblingOrder =
    compareBy<AgentTreeNode> { statusRank(it.status) }
        .thenBy { it.startedAt ?: Long.MAX_VALUE }

private fun sortSiblings(nodes: List<AgentTreeNode>): List<AgentTreeNode> =
    nodes.sortedWith(siblingOrder).map { it.copy(children = sortSiblings(it.children)) }

private fun jobStatus(status: String): AgentStatus =
    when (status) {
        JobInfo.RUNNING -> AgentStatus.RUNNING
        JobInfo.STOPPING -> AgentStatus.STOPPING
        "completed" -> AgentStatus.COMPLETED
        "failed" -> AgentStatus.FAILED
        "killed" -> AgentStatus.KILLED
        else -> AgentStatus.UNKNOWN
    }

private fun jobNode(job: JobInfo): AgentTreeNode =
    AgentTreeNode(
        id = job.id,
        kind = AgentKind.JOB,
        label = job.label.ifBlank { job.kind }.ifBlank { job.id },
        status = jobStatus(job.status),
        startedAt = job.startedAt.takeIf { it > 0 },
        finishedAt = job.finishedAt,
        detail = job.detail,
        job = job,
    )

private fun subagentNode(
    row: SubagentRow,
    stoppedIds: Set<String>,
): AgentTreeNode =
    AgentTreeNode(
        id = row.id,
        kind = AgentKind.SUBAGENT,
        label = row.name,
        status =
            when {
                row.id in stoppedIds -> AgentStatus.STOPPED
                row.activity == "failed" || row.activity == "error" -> AgentStatus.FAILED
                row.running -> AgentStatus.RUNNING
                else -> AgentStatus.COMPLETED
            },
        startedAt = row.startedAt?.takeIf { it > 0 },
        finishedAt = row.finishedAt?.takeIf { it > 0 },
        tokens = row.tokens,
        costCny = row.costCny,
        toolCount = row.toolCount,
        currentTool = row.currentTool,
        resultText = row.result,
    )

private class MutableAgentNode(
    val node: AgentTreeNode,
    val depth: Int,
) {
    val children = mutableListOf<MutableAgentNode>()

    fun freeze(): AgentTreeNode = node.copy(children = children.map { it.freeze() })
}

/** Subagents nest by their engine depth in list order — the list is a pre-order walk, so a row's parent is the
 *  nearest row above it with a smaller depth; a row whose parent is missing is promoted, never dropped. */
private fun subagentsByDepth(
    rows: List<SubagentRow>,
    stoppedIds: Set<String>,
): List<AgentTreeNode> {
    val roots = mutableListOf<MutableAgentNode>()
    val stack = mutableListOf<MutableAgentNode>()
    rows.forEach { row ->
        val mutable = MutableAgentNode(subagentNode(row, stoppedIds), row.depth.coerceAtLeast(1))
        while (stack.isNotEmpty() && stack.last().depth >= mutable.depth) stack.removeAt(stack.lastIndex)
        if (stack.isEmpty()) roots += mutable else stack.last().children += mutable
        stack += mutable
    }
    return roots.map { it.freeze() }
}

/** Subagents nest by their reported parentId, in any engine order. A parentId naming the root session or a
 *  missing agent promotes the row to the top level; rows trapped in a parent cycle surface as roots too. */
private fun subagentsByParent(
    rows: List<SubagentRow>,
    stoppedIds: Set<String>,
): List<AgentTreeNode> {
    val known = rows.mapTo(mutableSetOf()) { it.id }
    val childrenOf = mutableMapOf<String, MutableList<SubagentRow>>()
    val roots = mutableListOf<SubagentRow>()
    rows.forEach { row ->
        val parent = row.parentId
        if (parent != null && parent in known && parent != row.id) {
            childrenOf.getOrPut(parent) { mutableListOf() } += row
        } else {
            roots += row
        }
    }

    fun build(
        row: SubagentRow,
        seen: Set<String>,
    ): AgentTreeNode =
        subagentNode(row, stoppedIds).copy(
            children = childrenOf[row.id].orEmpty().filter { it.id !in seen }.map { build(it, seen + it.id) },
        )

    val placed = mutableSetOf<String>()

    fun collect(node: AgentTreeNode) {
        placed += node.id
        node.children.forEach(::collect)
    }
    val top = roots.map { build(it, setOf(it.id)) }.onEach(::collect)
    return top + rows.filter { it.id !in placed }.map { build(it, setOf(it.id)) }
}

/**
 * Builds the tree from the chat's flat lists. Jobs are leaves under the main agent (a job has no agents of its
 * own). When every subagent row carries a parentId (unique ids), nesting follows it exactly; otherwise the
 * rows nest by engine depth in list order. Siblings order by status (running first), then earliest start.
 */
fun buildAgentTree(
    jobs: List<JobInfo>,
    subagents: List<SubagentRow>,
    stoppedIds: Set<String> = emptySet(),
): AgentTree {
    val byParent =
        subagents.isNotEmpty() &&
            subagents.all { it.parentId != null } &&
            subagents.map { it.id }.toSet().size == subagents.size
    val frozen = if (byParent) subagentsByParent(subagents, stoppedIds) else subagentsByDepth(subagents, stoppedIds)
    val starts =
        jobs.mapNotNull { it.startedAt.takeIf { start -> start > 0 } } +
            subagents.mapNotNull { it.startedAt?.takeIf { start -> start > 0 } }
    val finishes = jobs.mapNotNull { it.finishedAt } + subagents.mapNotNull { it.finishedAt }
    val stillRunning =
        jobs.any { it.finishedAt == null } ||
            subagents.any { it.running && it.id !in stoppedIds }
    return AgentTree(
        children = sortSiblings(jobs.map(::jobNode) + frozen),
        rootStartedAt = starts.minOrNull(),
        rootFinishedAt = if (finishes.isEmpty() || stillRunning) null else finishes.max(),
    )
}
