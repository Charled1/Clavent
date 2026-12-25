package dev.clavent.ui.chat

import dev.clavent.automation.AgentTask
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunRequest
import dev.clavent.automation.TaskRunState
import dev.clavent.automation.Trigger
import dev.clavent.chat.ChatItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class ThreadHomeTest {
    private val now = LocalDateTime.of(2026, 12, 16, 10, 0)
    private val time = now.toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test fun timelineIsLocalToTodayAndFiltersDisabledJobs() {
        val job = AgentTask(id = "a", name = "daily", prompt = "p", trigger = Trigger("daily", time = "11:00"))
        val run =
            QueuedTaskRun(
                "one",
                "a",
                TaskRunRequest("a", "daily", "p", ""),
                TaskRunState.FAILED,
                time,
                endedAt = time,
            )
        val old = run.copy(createdAt = 0, endedAt = 0)
        val timeline = threadTimeline(listOf(job, job.copy(enabled = false)), listOf(old, run), now, ZoneOffset.UTC)
        assertEquals(listOf(ThreadPhase.ATTENTION, ThreadPhase.PLANNED), timeline.map { it.phase })
        assertTrue(threadTimeline(emptyList(), emptyList(), now, ZoneOffset.UTC).isEmpty())
    }

    @Test fun noCalmMessageWithoutARealPreviouslySeenLine() {
        val card = BackgroundCard("1", time, "title", "line", true)
        assertFalse(calmEligible(null, time))
        assertFalse(calmEligible(card, time - 1))
        assertTrue(calmEligible(card, time))
        assertFalse(calmEligible(card.copy(body = ""), time))
    }

    @Test fun briefAndResultsStayAheadOfLaterReplies() {
        val users =
            listOf("old", "a", "b").map {
                ChatItem.User(it, "question", messageId = it)
            }
        val card = BackgroundCard("one", time + 1, "title", "line", true)
        val tail = card.copy(id = "two", time = time + 3)
        val times = mapOf("old" to 0L, "a" to time, "b" to time + 2)
        val placement = threadPlacement(users, listOf(card, tail), time, times::getValue)
        assertEquals("a", placement.briefBefore)
        assertEquals(listOf(card), placement.before["b"])
        assertEquals(listOf(tail), placement.before[null])
    }

    @Test fun emptySourcesHideTheBrief() {
        val day = ThreadDay()
        assertFalse(day.hasBrief)
        assertFalse(day.hasHealth)
        assertFalse(day.hasMoney)
        assertTrue(day.copy(steps = 0L).hasHealth)
        assertTrue("a suggestion alone opens the brief", day.copy(hint = "one").hasBrief)
        assertFalse(day.copy(hint = "one", quiet = true).hasBrief)
        assertFalse(day.copy(quiet = true, digest = "morning", steps = 20L).hasBrief)
    }

    @Test fun todayIsFoundInALongThread() {
        val rows = listOf("old", "old-reply", "a", "a-reply")
        assertEquals(2, todayRow(ThreadTimeline("a", emptyMap()), rows))
        // Nothing was written today: the summary closes the list.
        assertEquals(4, todayRow(ThreadTimeline(null, emptyMap()), rows))
        assertEquals(null, todayRow(ThreadTimeline("not loaded", emptyMap()), rows))
    }
}
