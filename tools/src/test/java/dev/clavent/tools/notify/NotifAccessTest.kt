package dev.clavent.tools.notify

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.0 report item 24: with notification access off, notif_read must say so, never pose as "no notifications". */
class NotifAccessTest {
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    private fun storeWithEntry() =
        NotificationStore().apply {
            add(NotificationEntry("k1", "com.whatsapp", "Ahmet", "selam", 1_000))
        }

    private fun read(
        store: NotificationStore,
        accessOk: Boolean,
    ) = runBlocking {
        NotifReadTool(store, accessOk = { accessOk }).execute(buildJsonObject { }, ctx)
    }

    @Test fun `access off with stored notifications returns needs-user and leaks no stale content`() {
        val result = read(storeWithEntry(), accessOk = false)
        assertEquals(Effect.NEEDS_USER, result.effect)
        assertTrue(result.text, result.text.contains("Notification access is off"))
        assertTrue(result.text, result.text.contains("Settings > Notification access"))
        assertFalse(result.text, result.text.contains("selam"))
        assertFalse(result.text, result.text.contains("Ahmet"))
        assertFalse(result.text, result.text.contains("<untrusted"))
    }

    @Test fun `access off with an empty store does not claim there are no notifications`() {
        val result = read(NotificationStore(), accessOk = false)
        assertEquals(Effect.NEEDS_USER, result.effect)
        assertTrue(result.text, result.text.contains("Notification access is off"))
        assertFalse(result.text, result.text.contains("No notifications stored yet"))
    }

    @Test fun `access on with an empty store still reports nothing stored`() {
        val result = read(NotificationStore(), accessOk = true)
        assertEquals(Effect.NO_CHANGE, result.effect)
        assertEquals("No notifications stored yet.", result.text)
    }

    @Test fun `access on returns the stored notifications wrapped as untrusted`() {
        val result = read(storeWithEntry(), accessOk = true)
        assertEquals(Effect.NO_CHANGE, result.effect)
        assertTrue(result.text, result.text.contains("<untrusted source=\"notifications\">"))
        assertTrue(result.text, result.text.contains("selam"))
    }
}
