package dev.clavent.ui

import dev.clavent.automation.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class JobDayTest {
    private val now = LocalDateTime.parse("2026-12-23T09:14")
    private val task = AgentTask("a", "Özet", "Bak", Trigger("daily", "10:00"))

    @Test fun onlyEnabledRealJobsHaveAWake() {
        val day = jobDay(listOf(task, task.copy(id = "fill-a"), task.copy(id = "p", enabled = false)), emptyList(), now)
        assertEquals(listOf(task), day.rows.map { it.task })
        assertEquals(10, day.next!!.second.hour)
        assertEquals(1, day.paused.size)
    }

    @Test fun midnightAndFailedRuns() {
        val at = now.toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val run = QueuedTaskRun("r", "a", TaskRunRequest("a","Özet","Bak",""), TaskRunState.FAILED, at)
        val day = jobDay(listOf(task), listOf(run, run.copy(createdAt = at - 1), run.copy(state = TaskRunState.QUEUED)), now)
        assertEquals(1, day.today.size)
        assertEquals(TaskRunState.FAILED, day.rows.single().marks.first().state)
        assertNull(day.rows.single().marks.last().state)
    }

    @Test fun intervalStopsAtMidnight() {
        val stamp = now.minusMinutes(14).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val day = jobDay(listOf(task.copy(trigger = Trigger("interval", minutes = 60), lastRunAt = stamp)), emptyList(), now)
        assertEquals(14, day.rows.single().marks.size)
    }

    @Test fun agentSwitchDoesNotDisableUserJobs() {
        val mine = task.copy(id = "b", origin = TaskOrigin.AGENT)
        val day = jobDay(listOf(task, mine), emptyList(), now, agentEnabled = false)
        assertEquals(listOf(task), day.rows.map { it.task })
        assertEquals(listOf(mine), day.mine)
    }

    @Test fun weeklyWakeKeepsItsDateAndEventHasNoClockMark() {
        val sunday = task.copy(trigger = Trigger("weekly", "20:00", days = listOf(7)))
        val event = task.copy(id = "b", trigger = Trigger("event"))
        val day = jobDay(listOf(sunday, event), emptyList(), now)
        assertEquals(DayOfWeek.SUNDAY, day.next!!.second.dayOfWeek)
        assertTrue(day.rows.all { it.marks.isEmpty() })
    }
}
