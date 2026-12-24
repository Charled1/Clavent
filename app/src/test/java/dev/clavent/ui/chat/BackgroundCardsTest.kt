package dev.clavent.ui.chat

import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunRequest
import dev.clavent.automation.TaskRunState
import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundCardsTest {
    @Test fun archivedAndUnrelatedSessionsNeverShowBackgroundCards() {
        assertEquals(false, showsBackground("archived", "home", false))
        assertEquals(false, showsBackground("history", "home", true))
        assertEquals(true, showsBackground("home", "home", true))
        assertEquals(true, showsBackground(null, null, true))
        assertEquals(false, showsBackground(null, "home", true))
    }

    @Test fun splitOnceByOutcomeAndBriefBoundary() {
        val routine =
            QueuedTaskRun(
                "1",
                "job",
                TaskRunRequest("job", "check", "", ""),
                TaskRunState.SUCCEEDED,
                1,
                endedAt = 5,
                result = "notify_user",
            )
        val runs =
            listOf(
                routine,
                routine.copy(id = "2", state = TaskRunState.FAILED),
                routine.copy(id = "3", endedAt = 4),
                routine.copy(id = "4", state = TaskRunState.CANCELLED),
                routine.copy(id = "5", attention = true),
            )
        val cards = backgroundCards(runs, emptyList())
        assertEquals(setOf("2", "5"), cards.filter { it.attention }.map { it.id }.toSet())
        assertEquals("check · notify_user", briefLines(cards, 4, 5))
        assertEquals("", briefLines(cards, 5, 6))
    }
}
