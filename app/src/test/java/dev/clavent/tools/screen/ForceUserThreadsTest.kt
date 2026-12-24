package dev.clavent.tools.screen

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * G1 verified ORTA O-5: one screen=user call must neither force the user's screen for a
 * concurrent call nor clear it when the first call ends (the old process-global flag did both).
 */
class ForceUserThreadsTest {
    private val threads = ForceUserThreads()

    @Test fun `inactive outside a forced block and active inside`() =
        runBlocking {
            assertFalse(threads.active)
            withContext(threads.element()) {
                assertTrue(threads.active)
            }
            assertFalse(threads.active)
        }

    @Test fun `concurrent calls do not see or clear each other`() =
        runBlocking {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val user =
                async(Dispatchers.Default) {
                    withContext(threads.element()) {
                        assertTrue(threads.active)
                        entered.complete(Unit)
                        release.await() // suspended: the element is restored off this thread
                        assertTrue(threads.active) // resumed: the element is installed again
                    }
                }
            entered.await()
            // A normal concurrent call does not inherit the forced user screen.
            assertFalse(threads.active)
            assertFalse(async(Dispatchers.Default) { threads.active }.await())
            // A second forced call enters and leaves; the first is still suspended inside its block.
            withContext(threads.element()) {
                assertTrue(threads.active)
            }
            assertFalse(async(Dispatchers.Default) { threads.active }.await())
            release.complete(Unit)
            user.await()
            assertFalse(threads.active)
        }

    @Test fun `nested forced blocks restore the outer one`() =
        runBlocking {
            withContext(threads.element()) {
                assertTrue(threads.active)
                withContext(threads.element()) {
                    assertTrue(threads.active)
                }
                assertTrue(threads.active)
            }
            assertFalse(threads.active)
        }

    @Test fun `AgentScreen target reads the per-coroutine gate`() {
        val agent = File("../tools/src/main/java/dev/clavent/tools/screen/AgentScreen.kt").readText()
        assertTrue(agent, agent.contains("forceUserThreads.active"))
        assertTrue(agent, agent.contains("forceUserThreads.element()"))
        assertFalse(agent, agent.contains("@Volatile private var forceUser = false"))
    }
}
