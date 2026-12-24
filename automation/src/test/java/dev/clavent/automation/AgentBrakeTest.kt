package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** B7: the failure brake (3 consecutive failures pause an agent task) and the content-free audit lines. */
class AgentBrakeTest {
    private fun task(
        origin: String = TaskOrigin.AGENT,
        failures: Int = 0,
        enabled: Boolean = true,
        skip: String? = null,
    ) = AgentTask(
        id = "ab12",
        name = "İzleme",
        prompt = "gizli prompt metni",
        trigger = Trigger("daily", time = "08:00"),
        enabled = enabled,
        origin = origin,
        consecutiveFailures = failures,
        lastSkipReason = skip,
    )

    @Test fun `success resets the failure counter`() {
        val after = FailureBrake.afterFinish(task(failures = 2), ok = true)
        assertEquals(0, after.consecutiveFailures)
        assertTrue(after.enabled)
        assertNull(after.lastSkipReason)
    }

    @Test fun `third consecutive failure pauses an agent task with a visible reason`() {
        val once = FailureBrake.afterFinish(task(), ok = false)
        assertEquals(1, once.consecutiveFailures)
        assertTrue(once.enabled)
        val twice = FailureBrake.afterFinish(once, ok = false)
        assertEquals(2, twice.consecutiveFailures)
        assertTrue(twice.enabled)
        val thrice = FailureBrake.afterFinish(twice, ok = false)
        assertEquals(3, thrice.consecutiveFailures)
        assertFalse(thrice.enabled)
        assertEquals(WakeSkipReason.AUTO_PAUSED.code, thrice.lastSkipReason)
        assertEquals("auto_paused", WakeSkipReason.AUTO_PAUSED.code)
    }

    @Test fun `user tasks are never auto paused`() {
        var t = task(origin = TaskOrigin.USER)
        repeat(4) { t = FailureBrake.afterFinish(t, ok = false) }
        assertTrue(t.enabled)
        assertNull(t.lastSkipReason)
        assertEquals(0, t.consecutiveFailures)
    }

    @Test fun `resuming clears the counter and the auto pause reason`() {
        val paused = task(failures = 3, enabled = false, skip = WakeSkipReason.AUTO_PAUSED.code)
        val resumed = FailureBrake.resumed(paused.copy(enabled = true))
        assertEquals(0, resumed.consecutiveFailures)
        assertNull(resumed.lastSkipReason)
        // A different skip reason (e.g. the master switch) is not cleared by a manual resume.
        val switched = task(failures = 3, enabled = false, skip = WakeSkipReason.AGENT_JOBS_OFF.code)
        val still = FailureBrake.resumed(switched.copy(enabled = true))
        assertEquals(WakeSkipReason.AGENT_JOBS_OFF.code, still.lastSkipReason)
        assertEquals("agent_jobs_off", WakeSkipReason.AGENT_JOBS_OFF.code)
    }

    @Test fun `audit lines carry counts only`() {
        assertEquals(
            "task_run id=ab12 origin=agent trigger=event kind=charging result=ok battery=64 runs=3 failures=0",
            TaskAudit.runLine(
                RunAuditInput(
                    taskId = "ab12",
                    triggerType = "event",
                    eventKind = EventKinds.CHARGING,
                    ok = true,
                    conditionUnmet = false,
                    battery = 64,
                    runs = 3,
                    failures = 0,
                ),
            ),
        )
        assertEquals(
            "task_run id=ab12 origin=agent trigger=daily result=failed battery=unknown runs=4 failures=2",
            TaskAudit.runLine(
                RunAuditInput(
                    taskId = "ab12",
                    triggerType = "daily",
                    eventKind = null,
                    ok = false,
                    conditionUnmet = false,
                    battery = null,
                    runs = 4,
                    failures = 2,
                ),
            ),
        )
        assertEquals(
            "task_run id=ab12 origin=agent trigger=interval result=condition_unmet battery=80 runs=5 failures=2",
            TaskAudit.runLine(
                RunAuditInput(
                    taskId = "ab12",
                    triggerType = "interval",
                    eventKind = null,
                    ok = true,
                    conditionUnmet = true,
                    battery = 80,
                    runs = 5,
                    failures = 2,
                ),
            ),
        )
    }

    @Test fun `skip pause and switch audit lines carry counts only`() {
        assertEquals(
            "task_skip id=ab12 origin=agent reason=budget_runs runs=12/12",
            TaskAudit.skipLine("ab12", WakeSkipReason.RUNS.code, runsToday = 12, maxRunsPerDay = 12),
        )
        assertEquals(
            "task_skip id=ab12 origin=agent reason=agent_jobs_off runs=2/12",
            TaskAudit.skipLine("ab12", WakeSkipReason.AGENT_JOBS_OFF.code, runsToday = 2, maxRunsPerDay = 12),
        )
        assertEquals(
            "task_pause id=ab12 origin=agent reason=consecutive_failures count=3",
            TaskAudit.pauseLine("ab12", consecutiveFailures = 3),
        )
        assertEquals("agent_jobs enabled=false count=4", TaskAudit.agentJobsLine(enabled = false, agentTaskCount = 4))
        assertEquals("agent_jobs enabled=true count=4", TaskAudit.agentJobsLine(enabled = true, agentTaskCount = 4))
    }
}
