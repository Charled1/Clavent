package dev.clavent.ui.chat

import dev.clavent.chat.JobInfo
import dev.clavent.chat.SubagentRow
import dev.clavent.chat.buildAgentTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HelpersTest {
    private fun sub(
        id: String,
        running: Boolean = true,
        start: Long? = null,
        end: Long? = null,
        parent: String = "root",
    ) = SubagentRow(id, id, running, 1, parentId = parent, startedAt = start, finishedAt = end)

    @Test fun `helpers stand under who called them, in the order they were called`() {
        val tree =
            buildAgentTree(
                listOf(JobInfo("j", "bash", "j", 40L, JobInfo.RUNNING, null, null)),
                listOf(sub("late", start = 30L), sub("early", running = false, start = 10L, end = 20L), sub("child", start = 15L, parent = "early")),
            )
        val rows = helperRows(tree)
        assertEquals(listOf(null, "early", "child", "late", "j"), rows.map { it.node?.id })
        assertEquals(listOf(-1, 0, 1, 0, 0), rows.map { it.by })
    }

    @Test fun `a bar runs to its end, or to now while it works`() {
        val nodes = buildAgentTree(emptyList(), listOf(sub("a", running = false, start = 100L, end = 150L), sub("b", start = 150L))).children.associateBy { it.id }
        assertEquals(0f to 0.5f, helperSpan(nodes.getValue("a"), 100L, 200L))
        assertEquals(0.5f to 1f, helperSpan(nodes.getValue("b"), 100L, 200L))
    }

    @Test fun `without its times a helper has no bar`() {
        val nodes = buildAgentTree(emptyList(), listOf(sub("a"), sub("b", running = false, start = 100L))).children.associateBy { it.id }
        assertNull(helperSpan(nodes.getValue("a"), 100L, 200L))
        assertNull(helperSpan(nodes.getValue("b"), 100L, 200L))
    }

    @Test fun `whatever neither works nor finished was cut short`() {
        val rows = listOf(sub("a"), sub("b", running = false), sub("c"), sub("d", running = false).copy(activity = "failed"))
        val nodes = buildAgentTree(emptyList(), rows, stoppedIds = setOf("c")).children
        assertEquals(HelperCount(working = 1, done = 1, cut = 2), helperCount(nodes))
    }
}
