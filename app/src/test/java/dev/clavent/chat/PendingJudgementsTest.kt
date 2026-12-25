package dev.clavent.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingJudgementsTest {
    @Test fun stopCancelsActiveAndQueuedWithoutCancellingNextTurn() =
        runBlocking {
            val queue = PendingJudgements(this)
            val started = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val sent = mutableListOf<Int>()
            queue.enqueue {
                started.complete(Unit)
                resume.await()
                sent += 1
            }
            started.await()
            queue.enqueue { sent += 2 }
            yield()
            assertTrue(queue.active())
            queue.cancel()
            assertFalse(queue.active())
            resume.complete(Unit)
            queue.enqueue { sent += 3 }
            yield()
            yield()
            assertEquals(listOf(3), sent)
        }
}
