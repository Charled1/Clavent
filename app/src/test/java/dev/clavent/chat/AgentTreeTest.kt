package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Stitch 33: the background-agent tree — jobs and subagents of the open chat under its main agent. */
class AgentTreeTest {
    private fun job(
        id: String,
        status: String = JobInfo.RUNNING,
        startedAt: Long = 1_000L,
        finishedAt: Long? = null,
        kind: String = "bash",
    ) = JobInfo(id, kind, id, startedAt, status, finishedAt, null)

    private fun agent(
        id: String,
        name: String = id,
        running: Boolean = true,
        depth: Int = 1,
        extra: SubagentRow.() -> SubagentRow = { this },
    ) = SubagentRow(id, name, running, depth).extra()

    @Test fun `jobs are leaves under the root with their status mapped`() {
        val done = JobInfo("j3", "bash", "j3", 1_000L, "completed", 5_000L, "exit 0")
        val jobs =
            listOf(
                job("j1"),
                job("j2", status = JobInfo.STOPPING),
                done,
                job("j4", status = "failed"),
                job("j5", status = "killed"),
                job("j6", status = JobInfo.UNKNOWN),
                job("j7", status = "something-else"),
            )
        val tree = buildAgentTree(jobs, emptyList())
        assertEquals(jobs.map { it.id }.toSet(), tree.children.map { it.id }.toSet())
        assertEquals(true, tree.children.all { it.kind == AgentKind.JOB && it.children.isEmpty() })
        val byId = tree.children.associate { it.id to it.status }
        assertEquals(AgentStatus.RUNNING, byId["j1"])
        assertEquals(AgentStatus.STOPPING, byId["j2"])
        assertEquals(AgentStatus.COMPLETED, byId["j3"])
        assertEquals(AgentStatus.FAILED, byId["j4"])
        assertEquals(AgentStatus.KILLED, byId["j5"])
        assertEquals(AgentStatus.UNKNOWN, byId["j6"])
        assertEquals(AgentStatus.UNKNOWN, byId["j7"])
        assertEquals(done, tree.children.first { it.id == "j3" }.job)
        assertEquals("exit 0", tree.children.first { it.id == "j3" }.detail)
    }

    @Test fun `a job label falls back to its kind, then its id`() {
        val jobs =
            listOf(
                JobInfo("j1", "bash", "", 1_000L, JobInfo.RUNNING, null, null),
                JobInfo("j2", "", "", 1_000L, JobInfo.RUNNING, null, null),
            )
        val tree = buildAgentTree(jobs, emptyList())
        assertEquals(listOf("bash", "j2"), tree.children.map { it.label })
    }

    @Test fun `a missing job start is no start, not epoch`() {
        val tree = buildAgentTree(listOf(job("j1", startedAt = 0L)), emptyList())
        assertNull(tree.children.single().startedAt)
        assertNull(tree.rootStartedAt)
    }

    @Test fun `subagents nest by depth in engine order`() {
        val rows =
            listOf(
                agent("A"),
                agent("AX", name = "a/x", depth = 2),
                agent("AXY", name = "a/x/y", depth = 3),
                agent("AY", name = "a/y", depth = 2),
                agent("B"),
            )
        val tree = buildAgentTree(emptyList(), rows)
        assertEquals(listOf("A", "B"), tree.children.map { it.id })
        val a = tree.children[0]
        assertEquals(listOf("AX", "AY"), a.children.map { it.id })
        assertEquals(listOf("AXY"), a.children[0].children.map { it.id })
        assertEquals(
            listOf("A" to 0, "AX" to 1, "AXY" to 2, "AY" to 1, "B" to 0),
            tree.flatten().map { it.first.id to it.second },
        )
    }

    @Test fun `an orphan or depth-jumping row is promoted, never dropped`() {
        val rows =
            listOf(
                agent("X", depth = 2),
                agent("A"),
                agent("DEEP", name = "a/deep", depth = 3),
            )
        val tree = buildAgentTree(emptyList(), rows)
        assertEquals(listOf("X", "A"), tree.children.map { it.id })
        assertEquals(listOf("DEEP"), tree.children[1].children.map { it.id })
        assertEquals(3, tree.flatten().size)
    }

    @Test fun `a user-stopped subagent reads stopped, a finished one completed`() {
        val rows =
            listOf(
                agent("A", running = true),
                agent("B", running = false),
                agent("C", running = true),
            )
        val tree = buildAgentTree(emptyList(), rows, stoppedIds = setOf("A"))
        val byId = tree.children.associate { it.id to it.status }
        assertEquals(AgentStatus.STOPPED, byId["A"])
        assertEquals(AgentStatus.COMPLETED, byId["B"])
        assertEquals(AgentStatus.RUNNING, byId["C"])
        assertEquals("A", tree.children.first { it.id == "A" }.id)
        assertEquals(AgentKind.SUBAGENT, tree.children[0].kind)
    }

    @Test fun `siblings order by status rank, then earliest start`() {
        val jobs =
            listOf(
                job("done", status = "completed", startedAt = 100L),
                job("late", startedAt = 9_000L),
                job("early", startedAt = 500L),
                job("stopping", status = JobInfo.STOPPING, startedAt = 100L),
                job("failed", status = "failed", startedAt = 100L),
                job("unknown", status = JobInfo.UNKNOWN, startedAt = 100L),
            )
        val rows = listOf(agent("sub", running = true))
        val tree = buildAgentTree(jobs, rows)
        assertEquals(
            listOf("early", "late", "sub", "stopping", "unknown", "failed", "done"),
            tree.children.map { it.id },
        )
    }

    @Test fun `running count spans nesting and leaves stopped or finished out`() {
        val rows =
            listOf(
                agent("A"),
                agent("AX", name = "a/x", depth = 2),
                agent("B", running = false),
                agent("C"),
            )
        val jobs = listOf(job("j1"), job("j2", status = "completed"))
        val tree = buildAgentTree(jobs, rows, stoppedIds = setOf("C"))
        assertEquals(3, tree.runningCount)
    }

    @Test fun `root times span the jobs and stay open while one runs`() {
        val running = buildAgentTree(listOf(job("j1", startedAt = 2_000L), job("j2", startedAt = 1_000L)), emptyList())
        assertEquals(1_000L, running.rootStartedAt)
        assertNull(running.rootFinishedAt)
        val done =
            buildAgentTree(
                listOf(
                    job("j1", status = "completed", startedAt = 1_000L, finishedAt = 4_000L),
                    job("j2", status = "failed", startedAt = 500L, finishedAt = 6_000L),
                ),
                emptyList(),
            )
        assertEquals(500L, done.rootStartedAt)
        assertEquals(6_000L, done.rootFinishedAt)
        val agentsOnly = buildAgentTree(emptyList(), listOf(agent("A")))
        assertNull(agentsOnly.rootStartedAt)
        assertNull(agentsOnly.rootFinishedAt)
    }

    @Test fun `empty inputs make an empty tree`() {
        val tree = buildAgentTree(emptyList(), emptyList())
        assertEquals(emptyList<AgentTreeNode>(), tree.children)
        assertEquals(emptyList<Pair<AgentTreeNode, Int>>(), tree.flatten())
        assertEquals(0, tree.runningCount)
    }

    @Test fun `parentId nests exactly, in any engine order`() {
        val rows =
            listOf(
                agent("AX", name = "a/x", depth = 2) { copy(parentId = "A") },
                agent("A") { copy(parentId = "ROOT") },
                agent("AXY", name = "a/x/y", depth = 3) { copy(parentId = "AX") },
                agent("B") { copy(parentId = "ROOT") },
                agent("BY", name = "b/y", depth = 2, running = false) { copy(parentId = "B") },
            )
        val tree = buildAgentTree(emptyList(), rows)
        assertEquals(listOf("A", "B"), tree.children.map { it.id })
        assertEquals(listOf("AX"), tree.children[0].children.map { it.id })
        assertEquals(listOf("AXY"), tree.children[0].children[0].children.map { it.id })
        assertEquals(listOf("BY"), tree.children[1].children.map { it.id })
        assertEquals(
            listOf("A" to 0, "AX" to 1, "AXY" to 2, "B" to 0, "BY" to 1),
            tree.flatten().map { it.first.id to it.second },
        )
    }

    @Test fun `a row whose parent is the root session or missing is promoted, never dropped`() {
        val rows =
            listOf(
                agent("A") { copy(parentId = "ROOT") },
                agent("X", depth = 2) { copy(parentId = "GONE") },
                agent("Y", depth = 3) { copy(parentId = "X") },
            )
        val tree = buildAgentTree(emptyList(), rows)
        assertEquals(listOf("A", "X"), tree.children.map { it.id })
        assertEquals(listOf("Y"), tree.children[1].children.map { it.id })
        assertEquals(3, tree.flatten().size)
    }

    @Test fun `rows without parentId keep nesting by depth, even beside rows that carry one`() {
        val rows =
            listOf(
                agent("A") { copy(parentId = "ROOT") },
                agent("AX", name = "a/x", depth = 2),
                agent("B"),
            )
        val tree = buildAgentTree(emptyList(), rows)
        assertEquals(listOf("A", "B"), tree.children.map { it.id })
        assertEquals(listOf("AX"), tree.children[0].children.map { it.id })
    }

    @Test fun `lifecycle fields land on the node`() {
        val rows =
            listOf(
                agent("A", running = false) {
                    copy(
                        startedAt = 1_000L,
                        finishedAt = 9_000L,
                        tokens = 11_200L,
                        costCny = 0.5,
                        toolCount = 7,
                        currentTool = "budget_list",
                        result = "done",
                    )
                },
            )
        val node = buildAgentTree(emptyList(), rows).children.single()
        assertEquals(1_000L, node.startedAt)
        assertEquals(9_000L, node.finishedAt)
        assertEquals(11_200L, node.tokens)
        assertEquals(0.5, node.costCny ?: -1.0, 0.0001)
        assertEquals(7, node.toolCount)
        assertEquals("budget_list", node.currentTool)
        assertEquals("done", node.resultText)
    }

    @Test fun `totals exist only when every subagent reports them`() {
        val full =
            buildAgentTree(
                emptyList(),
                listOf(
                    agent("A") { copy(tokens = 100L, costCny = 0.1) },
                    agent("AX", name = "a/x", depth = 2) { copy(parentId = "A", tokens = 50L, costCny = 0.2) },
                ),
            )
        assertEquals(150L, full.totalTokens)
        assertEquals(0.3, full.totalCostCny ?: -1.0, 0.0001)
        val partial =
            buildAgentTree(
                emptyList(),
                listOf(agent("A") { copy(tokens = 100L, costCny = 0.1) }, agent("B")),
            )
        assertNull(partial.totalTokens)
        assertNull(partial.totalCostCny)
        val none = buildAgentTree(listOf(job("j1")), emptyList())
        assertNull(none.totalTokens)
        assertNull(none.totalCostCny)
    }

    @Test fun `max depth counts levels below the main agent`() {
        assertEquals(0, buildAgentTree(emptyList(), emptyList()).maxDepth)
        assertEquals(1, buildAgentTree(listOf(job("j1")), emptyList()).maxDepth)
        val nested =
            buildAgentTree(
                emptyList(),
                listOf(
                    agent("A") { copy(parentId = "ROOT") },
                    agent("AX", name = "a/x", depth = 2) { copy(parentId = "A") },
                    agent("AXY", name = "a/x/y", depth = 3) { copy(parentId = "AX") },
                ),
            )
        assertEquals(3, nested.maxDepth)
    }

    @Test fun `the latest finished result wins the result card`() {
        val rows =
            listOf(
                agent("A", running = false) {
                    copy(parentId = "ROOT", startedAt = 1_000L, finishedAt = 5_000L, result = "old")
                },
                agent("B", running = false) {
                    copy(parentId = "ROOT", startedAt = 2_000L, finishedAt = 9_000L, result = "new")
                },
                agent("C") { copy(parentId = "ROOT", startedAt = 3_000L, result = "partial") },
            )
        val tree = buildAgentTree(emptyList(), rows)
        assertEquals("B", tree.latestResult()?.id)
        assertEquals("new", tree.latestResult()?.resultText)
        assertNull(buildAgentTree(listOf(job("j1")), emptyList()).latestResult())
        assertNull(buildAgentTree(emptyList(), listOf(agent("A"))).latestResult())
    }

    @Test fun `a failed activity reads failed, and a user stop still wins`() {
        val rows =
            listOf(
                agent("A", running = false) { copy(activity = "failed") },
                agent("B") { copy(activity = "failed") },
                agent("C", running = false) { copy(activity = "inactive") },
            )
        val tree = buildAgentTree(emptyList(), rows, stoppedIds = setOf("B"))
        val byId = tree.children.associate { it.id to it.status }
        assertEquals(AgentStatus.FAILED, byId["A"])
        assertEquals(AgentStatus.STOPPED, byId["B"])
        assertEquals(AgentStatus.COMPLETED, byId["C"])
    }
}
