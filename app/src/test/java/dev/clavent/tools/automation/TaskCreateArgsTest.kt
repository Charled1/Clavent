package dev.clavent.tools.automation

import dev.clavent.mcp.Args
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class TaskCreateArgsTest {
    private val now = LocalDateTime.of(2026, 11, 14, 12, 0)
    private val keys =
        setOf(
            "name",
            "prompt",
            "trigger",
            "time",
            "minutes",
            "packageName",
            "contains",
            "model",
            "at",
            "remind_only",
            "condition",
            "allowed_tools",
            "deliver",
            "days",
        )

    private fun args(json: String) = Args(Json.parseToJsonElement(json) as JsonObject, keys)

    @Test fun once_with_remind_only_parses() {
        val t =
            taskFromArgs(
                args(
                    """{"name":"Enerjisa","prompt":"Enerjisa faturası yarın son gün",""" +
                        """"trigger":"once","at":"2026-11-19 09:00","remind_only":true}""",
                ),
                now,
            ).getOrThrow()
        assertTrue(t.remindOnly)
        assertEquals("once", t.trigger.type)
        assertEquals("2026-11-19 09:00", t.trigger.at)
    }

    @Test fun once_in_past_rejected() =
        assertTrue(taskFromArgs(args("""{"name":"a","prompt":"b","trigger":"once","at":"2026-11-13 09:00"}"""), now).isFailure)

    @Test fun remind_only_defaults_false() =
        assertFalse(taskFromArgs(args("""{"name":"a","prompt":"b","trigger":"daily","time":"08:00"}"""), now).getOrThrow().remindOnly)

    @Test fun remind_only_needs_once() =
        assertTrue(
            taskFromArgs(
                args("""{"name":"İlaç","prompt":"İlacını al","trigger":"daily","time":"09:00","remind_only":true}"""),
                now,
            ).isFailure,
        )

    @Test fun allowed_tools_parses_bare_mapped_and_task_names() {
        val t =
            taskFromArgs(
                args(
                    """{"name":"Brief","prompt":"Summarize","trigger":"daily","time":"08:00",""" +
                        """"allowed_tools":"bash, mcp__phone__notif_read, task_create"}""",
                ),
                now,
            ).getOrThrow()
        assertEquals(listOf("bash", "mcp__phone__notif_read", "task_create"), t.allowedTools)
    }

    @Test fun condition_parses_and_blank_becomes_null() {
        val t =
            taskFromArgs(
                args(
                    """{"name":"Fiyat","prompt":"Fiyatı kontrol et","trigger":"daily","time":"09:00",""" +
                        """"condition":"sadece 50 düşerse haber ver"}""",
                ),
                now,
            ).getOrThrow()
        assertEquals("sadece 50 düşerse haber ver", t.condition)
        val none = taskFromArgs(args("""{"name":"a","prompt":"b","trigger":"daily","time":"09:00","condition":"   "}"""), now).getOrThrow()
        assertNull(none.condition)
        assertNull(taskFromArgs(args("""{"name":"a","prompt":"b","trigger":"daily","time":"09:00"}"""), now).getOrThrow().condition)
    }

    @Test fun deliver_feed_is_kept_and_unknown_means_notify() {
        val feed = taskFromArgs(args("""{"name":"a","prompt":"b","trigger":"daily","time":"08:00","deliver":"feed"}"""), now).getOrThrow()
        assertTrue(feed.deliver == dev.clavent.automation.AgentTask.DELIVER_FEED)
        val odd = taskFromArgs(args("""{"name":"a","prompt":"b","trigger":"daily","time":"08:00","deliver":"sms"}"""), now).getOrThrow()
        assertTrue(odd.deliver == dev.clavent.automation.AgentTask.DELIVER_NOTIFY)
    }

    @Test fun created_task_carries_the_origin_chat() {
        val a = args("""{"name":"a","prompt":"b","trigger":"daily","time":"08:00"}""")
        assertEquals("s1", taskFromArgs(a, now, origin = "s1").getOrThrow().originSession)
        assertNull(taskFromArgs(a, now).getOrThrow().originSession)
    }

    @Test fun created_task_is_agent_owned_with_the_default_expiry() {
        val t =
            taskFromArgs(
                args("""{"name":"a","prompt":"b","trigger":"daily","time":"08:00"}"""),
                now,
            ).getOrThrow()
        assertEquals("agent", t.origin)
        val expected =
            now.plusDays(7).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(expected, t.expiresAt)
    }

    @Test fun weekly_with_days_parses() {
        val t = taskFromArgs(args("""{"name":"a","prompt":"b","trigger":"weekly","time":"08:00","days":"1,3"}"""), now).getOrThrow()
        assertEquals(listOf(1, 3), t.trigger.days)
        assertTrue(taskFromArgs(args("""{"name":"a","prompt":"b","trigger":"weekly","time":"08:00"}"""), now).isFailure)
    }
}
