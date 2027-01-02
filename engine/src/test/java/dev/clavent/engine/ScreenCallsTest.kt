package dev.clavent.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenCallsTest {
    @Test fun cancelledOwnerReleasesTheScreenWhileOtherToolsRemainFree() =
        runBlocking {
            val next = CompletableDeferred<Unit>()
            val owner =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    ScreenCalls.run("screen_read") { awaitCancellation() }
                }
            val waiter =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    ScreenCalls.run("app_open") { next.complete(Unit) }
                }
            assertFalse(next.isCompleted)
            withTimeout(3000) {
                assertTrue(ScreenCalls.run("task_list") { true })
                owner.cancelAndJoin()
                waiter.join()
            }
            assertTrue(next.isCompleted)
        }
}
