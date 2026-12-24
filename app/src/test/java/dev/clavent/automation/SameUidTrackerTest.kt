package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SameUidTrackerTest {
    @Test fun reparentedOrphansAndLateChildrenRemainCandidates() {
        var current = Result.success(mapOf(1L to 0L, 10L to 1L))
        val tracker = SameUidTracker { current }
        tracker.note(10L)
        assertEquals(setOf(10L), tracker.candidates().getOrThrow())

        // The task root exits; its child is reparented to init and a grandchild appears afterwards.
        current = Result.success(mapOf(1L to 0L, 11L to 1L))
        assertEquals(setOf(11L), tracker.candidates().getOrThrow())
        current = Result.success(mapOf(1L to 0L, 11L to 1L, 12L to 11L))
        assertEquals(setOf(11L, 12L), tracker.candidates().getOrThrow())

        current = Result.success(mapOf(1L to 0L))
        assertTrue(tracker.candidates().getOrThrow().isEmpty())
    }

    @Test fun inspectionFailureNeverBecomesAnEmptyCandidateSet() {
        var current = Result.success(mapOf(1L to 0L))
        val tracker = SameUidTracker { current }
        current = Result.failure(IllegalStateException("no /proc"))
        assertTrue(tracker.candidates().isFailure)
    }
}
