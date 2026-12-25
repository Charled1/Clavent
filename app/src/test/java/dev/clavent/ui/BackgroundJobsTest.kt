package dev.clavent.ui

import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunRequest
import dev.clavent.automation.TaskRunState
import dev.clavent.chat.Receipt
import dev.clavent.chat.StreamEvent
import dev.clavent.chat.receipt
import dev.clavent.ui.chat.StepText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundJobsTest {
    @Test fun historyGroupsByIdNewestFirstAndKeepsFailures() {
        val run = QueuedTaskRun("1", "a", TaskRunRequest("a", "job", "", ""), TaskRunState.SUCCEEDED, 1, endedAt = 2)
        val skipped = run.copy(id = "2", endedAt = 4, result = "Koşul sağlanmadı")
        val failed = run.copy(id = "3", taskId = "b", state = TaskRunState.FAILED, endedAt = 3)
        val groups = jobHistory(listOf(run, failed, skipped, run.copy(state = TaskRunState.RUNNING)))
        assertEquals(listOf("a", "b"), groups.keys.toList())
        assertEquals(listOf(skipped, run), groups["a"])
        assertEquals(JobStatus.SKIPPED, jobStatus(skipped))
        assertEquals(JobStatus.FAILED, jobStatus(failed.copy(result = skipped.result)))
    }

    @Test fun stepsMatchByIdAndResetBetweenRuns() {
        val live = JobSteps()
        live.accept("a", StreamEvent.ToolUse("1", "screen_tap", ""))
        live.accept("a", StreamEvent.ToolUse("2", "screen_read", ""))
        live.accept("a", StreamEvent.ToolResult("1", "private", false))
        val rows = live.state.value.steps
        assertTrue(rows.first().done)
        assertFalse(rows.last().done)
        assertFalse(rows.first().result.orEmpty().contains("private"))
        live.accept("b", StreamEvent.ToolUse("3", "screen_read", ""))
        assertEquals(listOf("3"), live.state.value.steps.map { it.key })
    }

    @Test fun aFinishedStepLooksFinishedWithoutItsResult() {
        val live = JobSteps()

        fun step(
            id: String,
            text: String,
            error: Boolean = false,
        ) {
            live.accept("a", StreamEvent.ToolUse(id, "web_fetch", "url: https://www.example.org/a/private?q=1"))
            live.accept("a", StreamEvent.ToolResult(id, text, error))
        }
        step("1", "a page full of text")
        step("2", "HTTP 500", error = true)
        step("3", "")
        val rows = live.state.value.steps
        assertEquals(listOf(Receipt.RETURNED, Receipt.FAILED, Receipt.UNKNOWN), rows.map { it.receipt() })
        assertTrue(rows.none { "page" in it.result.orEmpty() || "private" in it.summary })
        assertEquals("only the site is kept", "example.org", StepText.page(rows.first().summary))
    }

    @Test fun malformedAndNestedJsonStayOutOfTheStepHeadline() {
        assertEquals(null, StepText.arg("args: payload: {bad"))
        assertEquals(null, StepText.arg("[{broken"))
    }
}
