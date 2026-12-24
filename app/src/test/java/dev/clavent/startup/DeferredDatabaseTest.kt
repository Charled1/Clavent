package dev.clavent.startup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cold start (perf report #3): a Room database is built on first access, never at Application wiring time. */
class DeferredDatabaseTest {
    @Test fun factoryIsNotTouchedUntilFirstAccess() {
        var opens = 0
        val deferred =
            DeferredDatabase(
                "memory.db",
                onFailure = { _, _ -> },
                open = {
                    opens++
                    "db"
                },
            )
        assertEquals(0, opens)
        assertFalse(deferred.isInitialized)

        val first = deferred.get()
        assertEquals(1, opens)
        assertEquals("db", first)
        assertTrue(deferred.isInitialized)

        assertSame(first, deferred.get())
        assertEquals(1, opens)
    }

    @Test fun getDoesNotForceTheFileOpenPreOpenDoes() {
        var opens = 0
        var forces = 0
        val deferred =
            DeferredDatabase(
                "budget.db",
                onFailure = { _, _ -> },
                open = {
                    opens++
                    "db"
                },
                forceOpen = { forces++ },
            )
        deferred.get()
        assertEquals(1, opens)
        assertEquals(0, forces)

        assertTrue(deferred.preOpen())
        assertEquals(1, forces)
        assertEquals(1, opens)
    }

    @Test fun failedOpenIsReportedOnceAndCached() {
        var opens = 0
        val reported = mutableListOf<StartupFailure>()
        val deferred =
            DeferredDatabase<String>(
                "health.db",
                onFailure = { failure, _ -> reported += failure },
                open = {
                    opens++
                    error("no migration path")
                },
            )
        val first = runCatching { deferred.get() }.exceptionOrNull()
        val second = runCatching { deferred.get() }.exceptionOrNull()
        assertTrue(first is IllegalStateException)
        assertSame(first, second)
        assertEquals(1, opens)
        assertEquals(1, reported.size)
        assertEquals("health.db", reported.single().database)
        assertEquals("IllegalStateException", reported.single().errorClass)
        assertFalse(deferred.isInitialized)
    }

    @Test fun failedForceOpenReportsAndPreOpenReturnsFalse() {
        val reported = mutableListOf<StartupFailure>()
        val deferred =
            DeferredDatabase(
                "memory.db",
                onFailure = { failure, _ -> reported += failure },
                open = { "db" },
                forceOpen = { error("corrupt file") },
            )
        assertFalse(deferred.preOpen())
        assertEquals(1, reported.size)
        assertEquals("memory.db", reported.single().database)
        // The built instance is still handed out; recovery is driven by the reported failure.
        assertEquals("db", deferred.get())
    }

    @Test fun unexpectedErrorsStillPropagateAndAreNotReported() {
        var reported = 0
        val deferred =
            DeferredDatabase<String>(
                "budget.db",
                onFailure = { _, _ -> reported++ },
                open = { throw OutOfMemoryError("boom") },
            )
        val thrown = runCatching { deferred.get() }.exceptionOrNull()
        assertTrue(thrown is OutOfMemoryError)
        assertEquals(0, reported)
    }
}
