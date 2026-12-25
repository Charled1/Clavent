package dev.clavent.tools.automation

import dev.clavent.automation.AgentTask
import dev.clavent.automation.EventKinds
import dev.clavent.automation.TaskOrigin
import dev.clavent.automation.Trigger
import dev.clavent.automation.TuneRules
import dev.clavent.mcp.Args
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** B6 tool surface: task_create/task_update parse the event trigger; changing it widens (B4 card). */
class TaskEventArgsTest {
    private val now = LocalDateTime.of(2026, 12, 13, 12, 0)
    private val keys =
        setOf(
            "name",
            "prompt",
            "trigger",
            "time",
            "minutes",
            "packageName",
            "contains",
            "at",
            "days",
            "event_kind",
        )

    private fun args(json: String) = Args(Json.parseToJsonElement(json) as JsonObject, keys)

    @Test fun event_trigger_parses_its_kind() {
        val json = """{"name":"a","prompt":"b","trigger":"event","event_kind":"charging"}"""
        val t = taskFromArgs(args(json), now).getOrThrow()
        assertEquals("event", t.trigger.type)
        assertEquals(EventKinds.CHARGING, t.trigger.eventKind)
    }

    @Test fun event_notification_needs_a_filter() {
        val withPkg =
            """{"name":"a","prompt":"b","trigger":"event","event_kind":"notification","packageName":"com.whatsapp"}"""
        val ok = taskFromArgs(args(withPkg), now).getOrThrow()
        assertEquals(EventKinds.NOTIFICATION, ok.trigger.eventKind)
        val bare = """{"name":"a","prompt":"b","trigger":"event","event_kind":"notification"}"""
        assertTrue(taskFromArgs(args(bare), now).isFailure)
    }

    @Test fun unknown_event_kind_is_rejected() {
        val bogus = """{"name":"a","prompt":"b","trigger":"event","event_kind":"bogus"}"""
        assertTrue(taskFromArgs(args(bogus), now).isFailure)
        val missing = """{"name":"a","prompt":"b","trigger":"event"}"""
        assertTrue(taskFromArgs(args(missing), now).isFailure)
    }

    @Test fun task_edit_changes_the_event_kind_and_widens() {
        val task =
            AgentTask(
                name = "a",
                prompt = "b",
                trigger = Trigger("daily", time = "08:00"),
                origin = TaskOrigin.AGENT,
            )
        val edited =
            taskEdit(task, args("""{"trigger":"event","event_kind":"screen_on"}"""), now).getOrThrow()
        assertEquals(EventKinds.SCREEN_ON, edited.trigger.eventKind)
        assertTrue(widensAuthority(task, edited))
        assertTrue(TuneRules.widens(task, edited))
        // Keeping the same kind changes nothing.
        val same = taskEdit(edited, args("""{"event_kind":"screen_on"}"""), now).getOrThrow()
        assertFalse(TuneRules.widens(edited, same))
    }
}
