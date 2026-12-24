package dev.clavent.automation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scheduler tick runs only while scheduled work exists (perf/keepalive-idle A). */
class ScheduleTest {
    private fun task(
        type: String,
        enabled: Boolean = true,
    ) = AgentTask(
        id = "t-$type-$enabled",
        name = "task",
        prompt = "prompt",
        trigger = Trigger(type = type),
        enabled = enabled,
    )

    @Test fun `no tasks means no scheduled work`() {
        assertFalse(Schedule.hasScheduledWork(emptyList()))
    }

    @Test fun `manual and notification tasks do not need the tick`() {
        assertFalse(Schedule.hasScheduledWork(listOf(task("manual"), task("notification"))))
    }

    @Test fun `a disabled scheduled task does not need the tick`() {
        assertFalse(Schedule.hasScheduledWork(listOf(task("daily", enabled = false))))
    }

    @Test fun `each timed trigger keeps the tick alive`() {
        listOf("once", "daily", "weekly", "interval").forEach { type ->
            assertTrue("$type should be scheduled", Schedule.hasScheduledWork(listOf(task(type))))
        }
    }
}
