package dev.clavent.mcp

import dev.clavent.proactive.NotificationDraft
import dev.clavent.proactive.NotificationDraftKind
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0047: error codes, dry_run, undo tokens. */
class ToolContractTest {
    private class Previewable(
        override val name: String,
        override val risk: Risk,
    ) : PhoneTool, DryRunnable {
        var runs = 0
        override val description = "test\nPolicy: test."
        override val inputSchema =
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") { putJsonObject("path") { put("type", "string") } }
            }
        override val needsUnlock = false
        override val group = "files"

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult {
            runs++
            return ToolResult("did ${args["path"]}", Effect.CHANGED, verification = Verification.VERIFIED)
        }

        override suspend fun preview(args: JsonObject) = "would delete ${(args["path"] as JsonPrimitive).content}"
    }

    @Test fun `failed starts with the code`() {
        val r = failed(ErrorCode.NOT_FOUND, "no such file")
        assertEquals("NOT_FOUND: no such file", r.text)
        assertEquals(Effect.FAILED, r.effect)
    }

    @Test fun `dry_run is offered only by tools that can preview`() {
        val previewable = Previewable("p_delete", Risk.SENSITIVE)
        assertTrue("dry_run" in DryRun.schema(previewable)["properties"]!!.jsonObject)
        val plain = object : PhoneTool by previewable {}
        assertFalse("dry_run" in DryRun.schema(plain)["properties"]!!.jsonObject)
    }

    @Test fun `a dry run previews without asking or running`() =
        runBlocking {
            val tool = Previewable("p_delete", Risk.SENSITIVE)
            val approvals = FakeApprovals()
            val handler = McpHandler(listOf(tool), testPolicy(approvals = approvals))
            val r =
                handler.call(
                    "p_delete",
                    buildJsonObject {
                        put("path", "a.txt")
                        put("dry_run", true)
                    },
                )
            assertEquals(Effect.NO_CHANGE, r.effect)
            assertTrue(r.text, r.text.contains("would delete a.txt") && r.text.contains("nothing changed"))
            assertEquals(0, tool.runs)
            assertTrue(approvals.asked.isEmpty())
            // The real call still asks and runs, without the dry_run field.
            val real = handler.call("p_delete", buildJsonObject { put("path", "a.txt") })
            assertEquals(Effect.CHANGED, real.effect)
            assertEquals(1, approvals.asked.size)
        }

    @Test fun `a hardline tool has no dry run either`() =
        runBlocking {
            val handler = McpHandler(listOf(Previewable("p_danger", Risk.DANGEROUS)), testPolicy())
            val r =
                handler.call(
                    "p_danger",
                    buildJsonObject {
                        put("path", "x")
                        put("dry_run", true)
                    },
                )
            assertEquals(Effect.FAILED, r.effect)
        }

    @Test fun `an undo token is used once and expires`() {
        var now = 0L
        val ledger = UndoLedger({ now })
        val token = ledger.issue("file_restore", buildJsonObject { put("path", "/sdcard/.clavent-trash/a") })
        assertTrue(token.matches(Regex("u-[0-9a-f]{8}")))
        assertEquals("file_restore", ledger.take(token)!!.first)
        assertNull(ledger.take(token))
        val late = ledger.issue("x", JsonObject(emptyMap()))
        now += UndoLedger.TTL_MS + 1
        assertNull(ledger.take(late))
    }

    @Test fun `undo runs the inverse call through the policy`() =
        runBlocking {
            val ledger = UndoLedger({ 0L })
            val inverse = Previewable("p_restore", Risk.SENSITIVE)
            val approvals = FakeApprovals()
            lateinit var handler: McpHandler
            handler = McpHandler(listOf(inverse, UndoTool(ledger) { n, a -> handler.call(n, a) }), testPolicy(approvals = approvals))
            val token = ledger.issue("p_restore", buildJsonObject { put("path", "a") })
            val r = handler.call("undo", buildJsonObject { put("token", token) })
            assertEquals(Effect.CHANGED, r.effect)
            assertEquals(1, inverse.runs)
            // Both the undo call (WRITE) and the inverse (SENSITIVE) card under F5 (ADR-0065).
            assertEquals(2, approvals.asked.size)
            val again = handler.call("undo", buildJsonObject { put("token", token) })
            assertTrue(again.text, again.text.startsWith("NOT_FOUND"))
        }

    @Test fun `undo line for a result`() {
        assertEquals("\nUndo: undo token=u-12345678 (within 30 min)", UndoLedger.line("u-12345678"))
    }

    @Test fun `a notification draft executes only through the policy path`() =
        runBlocking {
            val reply = Previewable("notif_reply", Risk.WRITE)
            val approvals = FakeApprovals(answer = false)
            val handler = McpHandler(listOf(reply), testPolicy(approvals = approvals))
            val draft =
                NotificationDraft(
                    kind = NotificationDraftKind.REPLY,
                    sourceTitle = "Mehmet",
                    sourceText = "selam",
                    replyKey = "k1",
                    reminderStart = null,
                    createdAt = 0L,
                )
            val denied = draft.execute("tamam") { n, a -> handler.call(n, a) }
            assertTrue("denied reply must not change anything: $denied", denied.effect != Effect.CHANGED)
            assertEquals(0, reply.runs)
            approvals.answer = true
            val sent = draft.execute("tamam") { n, a -> handler.call(n, a) }
            assertEquals(Effect.CHANGED, sent.effect)
            assertEquals(1, reply.runs)
        }

    @Test fun `bulk undo meets the policy for every inverse and aggregates`() =
        runBlocking {
            val ledger = UndoLedger({ 0L })
            val inverse = Previewable("p_restore", Risk.SENSITIVE)
            val approvals = FakeApprovals(answer = false)
            lateinit var handler: McpHandler
            handler = McpHandler(listOf(inverse, UndoTool(ledger) { n, a -> handler.call(n, a) }), testPolicy(approvals = approvals))
            val gone = ledger.issue("p_restore", buildJsonObject { put("path", "a") })
            val denied =
                BulkUndo.undoAll(listOf(UndoEntry(gone, "p_restore", "p_restore", 0L))) { n, a -> handler.call(n, a) }
            assertEquals(1, denied.failedCount)
            assertEquals(0, inverse.runs)
            approvals.answer = true
            val fresh = ledger.issue("p_restore", buildJsonObject { put("path", "b") })
            val allowed =
                BulkUndo.undoAll(listOf(UndoEntry(fresh, "p_restore", "p_restore", 0L))) { n, a -> handler.call(n, a) }
            assertEquals(1, allowed.undoneCount)
            assertEquals(1, inverse.runs)
        }
}
