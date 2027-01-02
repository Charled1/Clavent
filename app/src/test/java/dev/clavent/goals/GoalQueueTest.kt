package dev.clavent.goals

import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunRequest
import dev.clavent.automation.TaskRunState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoalQueueTest {
    private val run =
        QueuedTaskRun("r", "goal:a", TaskRunRequest("goal:a", "Tatil", "", ""), TaskRunState.SUCCEEDED, 1, startedAt = 10_000, endedAt = 52_000, result = "Baktım")

    @Test
    fun `a run the queue no longer knows is lost, never a success`() {
        assertEquals(RunState.Lost, GoalQueue.of(null, 0))
    }

    @Test
    fun `only a succeeded run is told as one`() {
        assertEquals(RunState.Ended(true, "Baktım", 42, 900), GoalQueue.of(run, 900))
        for (s in listOf(TaskRunState.QUEUED, TaskRunState.RUNNING)) assertEquals(RunState.Going, GoalQueue.of(run.copy(state = s), 0))
        for (s in listOf(TaskRunState.FAILED, TaskRunState.CANCELLED)) assertTrue(GoalQueue.of(run.copy(state = s), 0) == RunState.Ended(false, "Baktım", 42, 0))
    }

    @Test
    fun `questions under full approval follow the setting`() {
        assertTrue(GoalTalk.mayAsk(fullApproval = true, askUnderFull = true))
        assertTrue(!GoalTalk.mayAsk(fullApproval = true, askUnderFull = false))
        assertTrue(GoalTalk.mayAsk(fullApproval = false, askUnderFull = false))
    }
}
