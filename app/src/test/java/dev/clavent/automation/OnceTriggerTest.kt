package dev.clavent.automation

import dev.clavent.automation.R
import java.util.Locale
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class OnceTriggerTest {
    private val zone = ZoneOffset.UTC

    private fun ms(t: LocalDateTime) = t.toInstant(zone).toEpochMilli()

    private val at = LocalDateTime.of(2026, 11, 20, 9, 0)
    private val t = Trigger("once", at = "2026-11-20 09:00")

    @Test fun once_due_when_time_passed_and_never_run() = assertTrue(t.isDue(at.plusSeconds(30), 0, zone))

    @Test fun once_due_late_after_phone_off() = assertTrue(t.isDue(at.plusHours(23), 0, zone))

    @Test fun once_not_due_after_run() = assertFalse(t.isDue(at.plusMinutes(1), ms(at), zone))

    @Test fun once_not_due_before_time() = assertFalse(t.isDue(at.minusMinutes(1), 0, zone))

    @Test fun validate_rejects_past_and_bad_format() {
        val now = LocalDateTime.of(2026, 11, 14, 12, 0)
        assertNotNull(Trigger("once", at = "2026-11-13 09:00").validate(now))
        assertNotNull(Trigger("once", at = "20-11 9").validate(now))
        assertNotNull(Trigger("once").validate(now))
        assertNull(Trigger("once", at = "2026-11-20 09:00").validate(now))
    }

    @Test fun old_json_without_remindOnly_decodes_false() {
        val task =
            Json {
                ignoreUnknownKeys = true
            }.decodeFromString<AgentTask>("""{"name":"a","prompt":"b","trigger":{"type":"daily","time":"08:00"}}""")
        assertFalse(task.remindOnly)
    }

    @Test fun describe_once() {
        var seen: Pair<Int, List<Any>>? = null
        t.describe(Locale.forLanguageTag("tr")) { id, args ->
            seen = id to args
            "x"
        }
        assertEquals(R.string.trigger_once to listOf<Any>("20 Kas 2026 09:00"), seen)
    }

    @Test fun describe_once_keeps_text_that_is_no_date() {
        assertEquals("tomorrow", Trigger("once", at = "tomorrow").describe(Locale.ENGLISH) { _, args -> args.single().toString() })
    }

    @Test fun finished_only_once_that_ran() {
        assertTrue(TaskRunner.isFinished(AgentTask(name = "a", prompt = "b", trigger = t, lastRunAt = 1)))
        assertFalse(TaskRunner.isFinished(AgentTask(name = "a", prompt = "b", trigger = t)))
        assertFalse(TaskRunner.isFinished(AgentTask(name = "a", prompt = "b", trigger = Trigger("daily", time = "08:00"), lastRunAt = 1)))
    }

    // A run queued behind a busy runner must not fire again once an earlier queued run has done it.
    @Test fun queued_loop_run_skips_task_that_already_fired() {
        val fired = AgentTask(name = "a", prompt = "b", trigger = t, enabled = false, lastRunAt = ms(at))
        assertFalse(TaskRunner.stillDue(fired, at.plusMinutes(1), zone))
        assertTrue(TaskRunner.stillDue(AgentTask(name = "a", prompt = "b", trigger = t), at.plusMinutes(1), zone))
    }
}
