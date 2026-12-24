package dev.clavent.backup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class IoGuardedTest {
    @Test fun runtimeFailureBecomesIoException() {
        val thrown =
            runCatching {
                runBlocking { ioGuarded { throw UnsupportedOperationException("parser") } }
            }.exceptionOrNull()
        assertTrue(thrown is IOException)
        assertEquals("UnsupportedOperationException", thrown?.message)
    }

    @Test fun backupFailurePassesThroughUnchanged() {
        val original = BackupException(BackupFailure.IO, "x")
        val thrown = runCatching { runBlocking { ioGuarded { throw original } } }.exceptionOrNull()
        assertTrue(thrown === original)
    }

    @Test fun cancellationIsNotWrapped() {
        val thrown = runCatching { runBlocking { ioGuarded { throw CancellationException("stop") } } }.exceptionOrNull()
        assertTrue(thrown is CancellationException)
    }

    @Test fun valueIsReturned() {
        assertEquals(7, runBlocking { ioGuarded { 7 } })
    }
}
