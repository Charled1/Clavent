package dev.clavent.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0047 bulk undo: the ledger snapshot, the selection rules and the per-item aggregation. */
class BulkUndoTest {
    @Test fun `snapshot lists live entries oldest first with the origin tool`() {
        var now = 1_000L
        val ledger = UndoLedger({ now })
        val first = ledger.issue("file_restore", buildJsonObject { put("path", "a") })
        now += 5_000
        val second = ledger.issue("file_move", buildJsonObject { put("from", "b") })
        val snap = ledger.snapshot()
        assertEquals(listOf(first, second), snap.map { it.token })
        assertEquals("file_delete", snap[0].origin)
        assertEquals("file_move", snap[1].origin)
        // Taking after a snapshot still works: the snapshot never consumes.
        assertEquals("file_restore", ledger.take(first)!!.first)
    }

    @Test fun `snapshot purges expired tokens`() {
        var now = 0L
        val ledger = UndoLedger({ now })
        ledger.issue("file_restore", buildJsonObject { put("path", "a") })
        now += UndoLedger.TTL_MS + 1
        assertTrue(ledger.snapshot().isEmpty())
    }

    @Test fun `irreversible tools are never selectable`() {
        val entries =
            listOf(
                UndoEntry("u-1", "file_restore", "file_delete", 0L),
                UndoEntry("u-2", "sms_send", "sms_send", 0L),
                UndoEntry("u-3", "futures_order_place", "futures_order_place", 0L),
                UndoEntry("u-4", "notif_reply", "notif_reply", 0L),
                UndoEntry("u-5", "mcp__phone__spot_order_place", "spot_order_place", 0L),
            )
        assertEquals(listOf("u-1"), BulkUndo.selectable(entries).map { it.token })
        assertTrue(BulkUndo.isIrreversible("sms_send"))
        assertTrue(BulkUndo.isIrreversible("mcp__phone__futures_order_close"))
        assertFalse(BulkUndo.isIrreversible("file_delete"))
        assertFalse(BulkUndo.isIrreversible("calendar_add"))
    }

    @Test fun `undoAll reports each item and never calls an irreversible one`() =
        runBlocking {
            val called = mutableListOf<String>()
            val entries =
                listOf(
                    UndoEntry("u-ok", "file_restore", "file_delete", 0L),
                    UndoEntry("u-gone", "file_move", "file_move", 0L),
                    UndoEntry("u-sms", "sms_send", "sms_send", 0L),
                )
            val result =
                BulkUndo.undoAll(entries) { tool, args ->
                    assertEquals("undo", tool)
                    val token = (args["token"] as JsonPrimitive).content
                    called += token
                    if (token == "u-ok") {
                        ToolResult("restored a", Effect.CHANGED)
                    } else {
                        failed(ErrorCode.NOT_FOUND, "no undo token $token")
                    }
                }
            assertEquals(listOf("u-ok", "u-gone"), called)
            assertEquals(1, result.undoneCount)
            assertEquals(2, result.failedCount)
            assertTrue(result.items[0].undone)
            assertEquals("restored a", result.items[0].detail)
            assertFalse(result.items[1].undone)
            assertTrue(result.items[1].detail.startsWith("NOT_FOUND"))
            assertFalse(result.items[2].undone)
            assertTrue(result.items[2].detail.contains("irreversible"))
        }

    @Test fun `undoAll with nothing selected aggregates to zero`() =
        runBlocking {
            val result = BulkUndo.undoAll(emptyList<UndoEntry>()) { _, _ -> ToolResult("x", Effect.CHANGED) }
            assertEquals(0, result.undoneCount)
            assertEquals(0, result.failedCount)
            assertTrue(result.items.isEmpty())
        }

    @Test fun `originOf maps an inverse back to the tool that ran`() {
        assertEquals("file_delete", BulkUndo.originOf("file_restore"))
        assertEquals("file_move", BulkUndo.originOf("file_move"))
        assertEquals("file_write", BulkUndo.originOf("file_write"))
    }
}
