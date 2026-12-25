package dev.clavent.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** E13: reasoning, plan mode and background jobs reach the chat (spec 2026-11-29-dsh-cards-design). */
class DshCardsMapperTest {
    private fun ev(s: String) = Json.parseToJsonElement(s) as JsonObject

    @Test
    fun `reasoning parts become their own event before the reply text`() {
        val out =
            DshEventMapper.map(
                "s1",
                ev("""{"type":"assistant/message","data":{"message":{"content":[{"type":"reasoning","text":"check the list first"},{"type":"text","text":"Done."}]}}}"""),
            )
        assertEquals(listOf(StreamEvent.Reasoning("check the list first"), StreamEvent.Text("Done.")), out)
    }

    @Test
    fun `a step with only reasoning gives no empty reply`() {
        val out = DshEventMapper.map("s1", ev("""{"type":"assistant/message","data":{"message":{"content":[{"type":"reasoning","text":"hmm"}]}}}"""))
        assertEquals(listOf(StreamEvent.Reasoning("hmm")), out)
        assertEquals(emptyList<StreamEvent>(), DshEventMapper.map("s1", ev("""{"type":"assistant/message","data":{"message":{"content":[{"type":"reasoning","text":"  "}]}}}""")))
    }

    @Test
    fun `plan mode changes are reported`() {
        assertEquals(listOf(StreamEvent.PlanMode(true)), DshEventMapper.map("s1", ev("""{"type":"plan/mode","data":{"active":true}}""")))
        assertEquals(listOf(StreamEvent.PlanMode(false)), DshEventMapper.map("s1", ev("""{"type":"plan/mode","data":{"active":false}}""")))
    }

    @Test
    fun `job registration and settlement become job events`() {
        val reg = DshEventMapper.map("s1", ev("""{"type":"job/registered","data":{"jobId":"j1","owner":"s1","kind":"bash","label":"npm test","startedAt":1000}}"""))
        assertEquals(listOf(StreamEvent.Job(JobInfo("j1", "bash", "npm test", 1000, JobInfo.RUNNING, null, null))), reg)
        val done =
            DshEventMapper.map(
                "s1",
                ev(
                    """{"type":"job/settled","data":{"jobId":"j1","owner":"s1","kind":"bash","label":"npm test","startedAt":1000,"finishedAt":4000,"status":"failed","cause":"producer","detail":"exit 1"}}""",
                ),
            )
        assertEquals(listOf(StreamEvent.Job(JobInfo("j1", "bash", "npm test", 1000, "failed", 4000, "exit 1"))), done)
    }

    @Test
    fun `subagent sessions stay out`() {
        assertEquals(emptyList<StreamEvent>(), DshEventMapper.map("s1/c", ev("""{"type":"job/registered","data":{"jobId":"j1","startedAt":1}}""")))
    }
}
