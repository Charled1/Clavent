package dev.clavent.engine

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BridgeSampleTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun offlineRetryAndRestartKeepOneReceipt() =
        runBlocking {
            val queue = BridgeSample(tmp.root)
            assertEquals(BridgeSample.Status.PENDING, queue.request("pc", "a", true) { _, _ -> null })
            val reopened = BridgeSample(tmp.root)
            assertEquals(BridgeSample.Status.PENDING, reopened.request("pc", "a", false) { _, _ -> error("offline") })
            assertEquals(
                BridgeSample.Status.COMPLETED,
                reopened.request("pc", "a", true) { name, args ->
                    assertEquals("mcp__pc__bridge_submit", name)
                    assertEquals("sample-a", args["id"].toString().trim('"'))
                    ToolResult(untrusted("mcp_pc", """{"id":"sample-a","status":"completed","words":3}"""), Effect.CHANGED)
                },
            )
            assertEquals(BridgeSample.Status.COMPLETED, BridgeSample(tmp.root).request("pc", "a", true) { _, _ -> error("duplicate") })
            assertEquals(BridgeSample.Status.INVALID, reopened.request("other", "a", false) { _, _ -> error("wrong server") })
        }

    @Test fun refusalAndWrongReceiptCannotCompleteWork() =
        runBlocking {
            val queue = BridgeSample(tmp.root)
            assertEquals(BridgeSample.Status.REFUSED, queue.request("pc", "b", true) { _, _ -> ToolResult("no", Effect.NEEDS_USER) })
            assertEquals(BridgeSample.Status.INVALID, queue.request("pc", "b", false) { _, _ -> error("refused") })
            assertEquals(
                BridgeSample.Status.PENDING,
                queue.request("pc", "b", true) { _, _ ->
                    ToolResult("""{"id":"other","status":"completed","words":3}""", Effect.CHANGED)
                },
            )
        }
}
