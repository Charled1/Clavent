package dev.clavent.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * A turn's heavy resources are released once, for that turn only — and a resource several turns
 * retain survives until the last one ends.
 */
class TurnResourcesTest {
    @Test fun releaseRunsTheActionOnceAndIsIdempotent() {
        val resources = TurnResources()
        val runs = AtomicInteger(0)
        resources.register("turn-a", "browser") { runs.incrementAndGet() }

        resources.releaseTurn("turn-a")
        resources.releaseTurn("turn-a")

        assertEquals(1, runs.get())
        assertTrue(resources.retainedBy("browser").isEmpty())
    }

    @Test fun releasingOneTurnLeavesAnotherTurnsResourcesAlone() {
        val resources = TurnResources()
        val a = AtomicInteger(0)
        val b = AtomicInteger(0)
        resources.register("turn-a", "only-a") { a.incrementAndGet() }
        resources.register("turn-b", "only-b") { b.incrementAndGet() }

        resources.releaseTurn("turn-a")

        assertEquals(1, a.get())
        assertEquals(0, b.get())
        assertEquals(setOf("turn-b"), resources.retainedBy("only-b"))
    }

    @Test fun aSharedResourceSurvivesUntilItsLastTurnReleases() {
        val resources = TurnResources()
        val aRuns = AtomicInteger(0)
        val bRuns = AtomicInteger(0)
        resources.register("turn-a", "browser") { aRuns.incrementAndGet() }
        resources.register("turn-b", "browser") { bRuns.incrementAndGet() }

        // The first chat's turn ends while the second chat still drives the same browser: nothing closes yet.
        resources.releaseTurn("turn-a")
        assertEquals(0, aRuns.get())
        assertEquals(0, bRuns.get())
        assertEquals(setOf("turn-b"), resources.retainedBy("browser"))

        resources.releaseTurn("turn-b")
        assertEquals(0, aRuns.get())
        assertEquals(1, bRuns.get())
        assertTrue(resources.retainedBy("browser").isEmpty())
    }

    @Test fun registeringTheSameTurnAndResourceTwiceReplacesTheAction() {
        val resources = TurnResources()
        val first = AtomicInteger(0)
        val second = AtomicInteger(0)
        resources.register("turn-a", "browser") { first.incrementAndGet() }
        resources.register("turn-a", "browser") { second.incrementAndGet() }

        resources.releaseTurn("turn-a")

        assertEquals(0, first.get())
        assertEquals(1, second.get())
    }

    @Test fun aThrowingReleaseDoesNotStopTheOtherReleases() {
        val resources = TurnResources()
        val runs = AtomicInteger(0)
        resources.register("turn-a", "broken") { throw IllegalStateException("boom") }
        resources.register("turn-a", "fine") { runs.incrementAndGet() }

        resources.releaseTurn("turn-a")

        assertEquals(1, runs.get())
    }

    @Test fun releasingAnUnknownTurnIsANoOp() {
        val resources = TurnResources()
        val runs = AtomicInteger(0)
        resources.register("turn-a", "browser") { runs.incrementAndGet() }

        resources.releaseTurn("turn-never-registered")

        assertEquals(0, runs.get())
        assertEquals(setOf("turn-a"), resources.retainedBy("browser"))
    }
}
