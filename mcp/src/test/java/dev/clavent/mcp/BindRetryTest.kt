package dev.clavent.mcp

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.BindException

class BindRetryTest {
    @Test
    fun `bind succeeds at once without sleeping`() {
        val sleeps = mutableListOf<Long>()
        val result = BindRetry.run(bind = { "up" }, sleep = { sleeps += it })
        assertEquals("up", result.getOrThrow())
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun `bind retries after BindException with growing backoff then succeeds`() {
        var attempts = 0
        val sleeps = mutableListOf<Long>()
        val result =
            BindRetry.run(
                bind = {
                    attempts++
                    if (attempts < 3) throw BindException("Address already in use")
                    "up"
                },
                sleep = { sleeps += it },
            )
        assertEquals("up", result.getOrThrow())
        assertEquals(3, attempts)
        assertEquals(listOf(100L, 200L), sleeps)
    }

    @Test
    fun `bind gives up after the attempts and returns the BindException as a failure`() {
        var attempts = 0
        val sleeps = mutableListOf<Long>()
        val result =
            BindRetry.run(
                bind = {
                    attempts++
                    throw BindException("Address already in use")
                },
                maxAttempts = 3,
                initialBackoffMs = 50,
                sleep = { sleeps += it },
            )
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is BindException)
        assertEquals(3, attempts)
        assertEquals(listOf(50L, 100L), sleeps)
    }

    @Test
    fun `a bind failure wrapped by the engine is retried too`() {
        // Ktor CIO surfaces a busy port as a cancellation of its server job caused by the BindException.
        var attempts = 0
        val result =
            BindRetry.run(
                bind = {
                    attempts++
                    if (attempts == 1) {
                        throw CancellationException("server job cancelled", BindException("Address already in use"))
                    }
                    "up"
                },
                sleep = {},
            )
        assertEquals("up", result.getOrThrow())
        assertEquals(2, attempts)
    }

    @Test
    fun `a non-bind failure is not retried`() {
        var attempts = 0
        val thrown =
            runCatching {
                BindRetry.run(
                    bind = {
                        attempts++
                        error("boom")
                    },
                    sleep = {},
                )
            }
        assertTrue(thrown.isFailure)
        assertTrue(thrown.exceptionOrNull() is IllegalStateException)
        assertEquals(1, attempts)
    }
}
