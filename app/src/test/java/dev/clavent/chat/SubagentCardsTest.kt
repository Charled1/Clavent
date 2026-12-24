package dev.clavent.chat

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/** Gece tasarımı C: a card per subagent in the chat; the user stops one and the main task goes on. */
class SubagentCardsTest {
    private val reply =
        Json.parseToJsonElement(
            """{"agents":[{"id":"A","name":"a","running":true,"depth":1},{"id":"AX","name":"a/x","running":true,"depth":2},""" +
                """{"id":"B","name":"b","running":false,"depth":1},{"id":"C","name":"c","running":true,"depth":1},{"bad":1}]}""",
        )

    @Test fun `the engine's list becomes rows, broken rows left out`() {
        assertEquals(listOf("A", "AX", "B", "C"), SubagentCards.parse(reply).map { it.id })
        assertEquals(SubagentRow("AX", "a/x", true, 2), SubagentCards.parse(reply)[1])
        assertEquals(emptyList<SubagentRow>(), SubagentCards.parse(null))
    }

    @Test fun `cards show the running top-level agents`() {
        val cards = SubagentCards.cards(SubagentCards.parse(reply), stopped = emptySet())
        assertEquals(listOf("A" to SubagentState.RUNNING, "C" to SubagentState.RUNNING), cards.map { it.id to it.state })
    }

    @Test fun `a stopped agent stays as a dimmed card, a finished one goes`() {
        val rows = listOf(SubagentRow("A", "a", false, 1), SubagentRow("C", "c", true, 1), SubagentRow("B", "b", false, 1))
        val cards = SubagentCards.cards(rows, stopped = setOf("A", "C"))
        assertEquals(listOf("A" to SubagentState.STOPPED, "C" to SubagentState.STOPPED), cards.map { it.id to it.state })
    }

    @Test fun `lifecycle fields parse when the engine sends them, absent ones stay null`() {
        val rich =
            Json.parseToJsonElement(
                """{"agents":[{"id":"A","name":"a","running":true,"depth":1,"parentId":"ROOT","activity":"running",""" +
                    """"startedAt":1000,"finishedAt":9000,"toolCount":7,"currentTool":"budget_list",""" +
                    """"tokens":11200,"costCny":0.5,"result":"done"}]}""",
            )
        val row = SubagentCards.parse(rich).single()
        assertEquals("ROOT", row.parentId)
        assertEquals("running", row.activity)
        assertEquals(1000L, row.startedAt)
        assertEquals(9000L, row.finishedAt)
        assertEquals(7, row.toolCount)
        assertEquals("budget_list", row.currentTool)
        assertEquals(11200L, row.tokens)
        assertEquals(0.5, row.costCny ?: -1.0, 0.0001)
        assertEquals("done", row.result)
        val plain = SubagentCards.parse(reply).first()
        assertEquals(null, plain.parentId)
        assertEquals(null, plain.activity)
        assertEquals(null, plain.startedAt)
        assertEquals(null, plain.finishedAt)
        assertEquals(null, plain.toolCount)
        assertEquals(null, plain.currentTool)
        assertEquals(null, plain.tokens)
        assertEquals(null, plain.costCny)
        assertEquals(null, plain.result)
    }
}
