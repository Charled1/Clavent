package dev.clavent.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixtures: `session.event` notifications recorded from the real engine by engine/scripts/record-fixtures.mjs. */
class DshEventMapperTest {
    private fun fixture(name: String): List<Pair<String, JsonObject>> =
        checkNotNull(javaClass.classLoader!!.getResourceAsStream("dsh/$name.jsonl")) { "no fixture $name" }
            .bufferedReader()
            .readLines()
            .filter { it.isNotBlank() }
            .map {
                val params = Json.parseToJsonElement(it).jsonObject["params"]!!.jsonObject
                params["sessionId"]!!.jsonPrimitive.content to params["event"]!!.jsonObject
            }

    private fun mapAll(events: List<Pair<String, JsonObject>>) = events.flatMap { (sid, ev) -> DshEventMapper.map(sid, ev) }

    @Test fun basicTurnMapsToInitTextDone() {
        val out = mapAll(fixture("turn-basic"))
        assertEquals(
            listOf(
                StreamEvent.Init("rec-basic"),
                StreamEvent.Text("Hello from the fake model."),
                StreamEvent.Done("rec-basic", false, null, null, emptyList(), 1010L),
            ),
            out,
        )
    }

    @Test fun toolCallAndResultPair() {
        val out = mapAll(fixture("turn-tool"))
        val uses = out.filterIsInstance<StreamEvent.ToolUse>()
        val results = out.filterIsInstance<StreamEvent.ToolResult>()
        assertEquals(listOf("call_1", "call_2"), uses.map { it.id })
        assertEquals(listOf("read", "bash"), uses.map { it.name })
        assertEquals("file_path: a.txt", uses[0].summary)
        assertEquals("command: echo hi", uses[1].summary)
        assertEquals(listOf("call_1", "call_2"), results.map { it.toolUseId })
        assertEquals(listOf(false, true), results.map { it.isError })
        assertTrue(results[0].text.contains("hello"))
        assertTrue(results[1].text.contains("unknown tool"))
        // Order: the use precedes its result, and the final reply and Done come last.
        assertTrue(out.indexOf(uses[0]) < out.indexOf(results[0]))
        assertEquals(StreamEvent.Text("It said hello."), out[out.size - 2])
        assertEquals(2020L, (out.last() as StreamEvent.Done).tokens) // two model steps of 1010
    }

    @Test fun turnEndErrorBecomesDoneWithError() {
        val done = mapAll(fixture("turn-error")).last() as StreamEvent.Done
        assertTrue(done.isError)
        // The provider code and status ride along so the chat can classify the failure (UX bulgusu 1).
        assertEquals("Incorrect API key provided AUTH 401", done.text)
        assertEquals("rec-error", done.sessionId)
    }

    private fun retryEvent(data: String) = Json.parseToJsonElement("""{"type":"llm/retry","data":$data}""").jsonObject

    @Test fun llmRetryBecomesRetrying() {
        val canonical = retryEvent("""{"attempt":2,"maxAttempts":5,"delayMs":8000}""")
        assertEquals(listOf(StreamEvent.Retrying(2, 5, 8_000L)), DshEventMapper.map("s", canonical))
        assertEquals(listOf(StreamEvent.Retrying(1, 5, null)), DshEventMapper.map("s", retryEvent("{}")))
        val altKeys = retryEvent("""{"attemptNumber":3,"maxRetries":4,"retryAfterMs":1500}""")
        assertEquals(listOf(StreamEvent.Retrying(3, 4, 1_500L)), DshEventMapper.map("s", altKeys))
    }

    @Test fun unknownEventIgnored() {
        val noise =
            setOf(
                "step/start",
                "step/end",
                "session/title",
                "permission/preset",
                "agent/inbox/spliced",
                "plugin:android-guard/turn-outcome",
            )
        for ((sid, ev) in fixture("turn-basic")) {
            if (ev["type"]!!.jsonPrimitive.content in noise) assertEquals(emptyList<StreamEvent>(), DshEventMapper.map(sid, ev))
        }
        val unknown = Json.parseToJsonElement("""{"type":"something/new","data":{"x":1}}""").jsonObject
        assertEquals(emptyList<StreamEvent>(), DshEventMapper.map("s", unknown))
        assertEquals(emptyList<StreamEvent>(), DshEventMapper.map("s", Json.parseToJsonElement("{}").jsonObject))
        val appError = Json.parseToJsonElement("""{"type":"app/error","data":{"message":"engine died"}}""").jsonObject
        assertEquals(listOf(StreamEvent.Done("s", true, "engine died", null, emptyList(), 0L)), DshEventMapper.map("s", appError))
    }

    @Test fun subagentEventsDoNotEndRootTurn() {
        // A subagent is a session `root/child`: its whole turn (start..end, text, tools) is dropped.
        val child = fixture("turn-tool").map { (sid, ev) -> "$sid/child1" to ev }
        assertEquals(emptyList<StreamEvent>(), mapAll(child))
        // Interleaved with a root turn, the root still gets exactly one Init and one Done, at its own end.
        val root = fixture("turn-basic")
        val mixed = root.take(6) + child + root.drop(6)
        val out = mapAll(mixed)
        assertEquals(1, out.count { it is StreamEvent.Init })
        assertEquals(1, out.count { it is StreamEvent.Done })
        assertEquals(mapAll(root), out)
    }

    @Test fun toolResultWithImageBlockMapsImage() {
        val ev =
            Json
                .parseToJsonElement(
                    """{"type":"tool/result","data":{"message":{"toolCallId":"c1","content":[
                    {"type":"text","text":"Wrote /sdcard/Download/Orion/chart-x.png (10302 bytes, chart, 3 values)"},
                    {"type":"image","data":"QUJDRA==","mimeType":"image/png"}
                ]}}}""",
                ).jsonObject
        val result = DshEventMapper.map("s", ev).single() as StreamEvent.ToolResult
        assertEquals("c1", result.toolUseId)
        assertTrue(result.text.contains("chart-x.png"))
        assertEquals("image/png" to "QUJDRA==", result.image)
    }

    @Test fun toolResultWithAnthropicImageBlockMapsImage() {
        val ev =
            Json
                .parseToJsonElement(
                    """{"type":"tool/result","data":{"message":{"toolCallId":"c2","content":[
                    {"type":"image","source":{"type":"base64","media_type":"image/jpeg","data":"QUJD"}}
                ]}}}""",
                ).jsonObject
        val result = DshEventMapper.map("s", ev).single() as StreamEvent.ToolResult
        assertEquals("image/jpeg" to "QUJD", result.image)
    }

    @Test fun aCopyTheEngineWroteOverAnOlderResultIsNoNewResult() {
        fun result(op: String) =
            Json.parseToJsonElement(
                """{"type":"tool/result","surfaceOp":$op,"data":{"message":{"toolCallId":"c1","content":[{"type":"text","text":"short"}]}}}""",
            ).jsonObject
        assertEquals(1, DshEventMapper.map("s", result("\"append\"")).size)
        assertEquals(emptyList<StreamEvent>(), DshEventMapper.map("s", result("""{"op":"replace","startSeq":3,"endSeq":3}""")))
    }

    @Test fun toolResultWithoutImageHasNoImage() {
        val ev =
            Json
                .parseToJsonElement(
                    """{"type":"tool/result","data":{"message":{"toolCallId":"c3","content":[{"type":"text","text":"ok"}]}}}""",
                ).jsonObject
        val result = DshEventMapper.map("s", ev).single() as StreamEvent.ToolResult
        assertEquals(null, result.image)
    }

    private fun todos(body: String) = Json.parseToJsonElement("""{"type":"todo/write","data":{"todos":$body}}""").jsonObject

    @Test fun todoWriteBecomesSteps() {
        val ev =
            todos(
                """[{"content":"a","status":"completed"},{"content":"b","status":"in_progress"},{"content":"c","status":"pending"}]""",
            )
        val steps = DshEventMapper.map("s", ev).single() as StreamEvent.Steps
        assertEquals(1 to 3, steps.done to steps.total)
    }

    @Test fun emptyOrBrokenTodoListClearsSteps() {
        assertEquals(listOf(StreamEvent.Steps(0, 0)), DshEventMapper.map("s", todos("[]")))
        assertEquals(listOf(StreamEvent.Steps(0, 0)), DshEventMapper.map("s", todos("null")))
    }

    @Test fun subagentTodoListIsIgnored() {
        assertEquals(emptyList<StreamEvent>(), DshEventMapper.map("s/child", todos("""[{"content":"a","status":"pending"}]""")))
    }
}
