package dev.clavent.startup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Report §4.7: a database that cannot open degrades to the recovery screen, never a crash loop. */
class DatabaseOpenerTest {
    @Test fun successfulOpenReturnsTheDatabaseAndReportsNothing() {
        var failures = 0
        val opened =
            DatabaseOpener.open("memory.db", { "db" }) { _, _ -> failures++ }
        assertEquals("db", opened)
        assertEquals(0, failures)
    }

    @Test fun failedOpenReturnsNullAndReportsTheFailure() {
        val reported = mutableListOf<Pair<StartupFailure, Throwable>>()
        val opened =
            DatabaseOpener.open("budget.db", { throw IllegalStateException("no migration path") }) { failure, e ->
                reported += failure to e
            }
        assertNull(opened)
        assertEquals(1, reported.size)
        assertEquals("budget.db", reported.single().first.database)
        assertEquals("IllegalStateException", reported.single().first.errorClass)
        assertTrue(reported.single().second is IllegalStateException)
    }

    @Test fun unexpectedErrorsStillPropagate() {
        val thrown =
            runCatching {
                DatabaseOpener.open("health.db", { throw OutOfMemoryError("boom") }) { _, _ -> }
            }.exceptionOrNull()
        assertTrue(thrown is OutOfMemoryError)
        assertEquals("boom", thrown?.message)
    }
}
