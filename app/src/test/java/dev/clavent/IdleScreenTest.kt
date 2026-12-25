package dev.clavent

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IdleScreenTest {
    private val active = MutableStateFlow(true)
    private val display = MutableStateFlow<Int?>(7)
    private val closed = mutableListOf<Int>()

    @Test fun continuationAndDisplayReplacementCancelStaleCleanup() =
        runTest {
            backgroundScope.launch { releaseIdleScreen(active, display) { closed.add(it) } }
            advanceTimeBy(10_000)
            active.value = false
            advanceTimeBy(800)
            active.value = true
            advanceTimeBy(2_000)
            active.value = false
            advanceTimeBy(700)
            display.value = 9
            advanceTimeBy(899)
            assertEquals(emptyList<Int>(), closed)
            advanceTimeBy(2)
            assertEquals(listOf(9), closed)
        }

    @Test fun neverReleasesThePhoneAndRetriesTransientFailure() =
        runTest {
            active.value = false
            display.value = 0
            backgroundScope.launch {
                releaseIdleScreen(active, display) {
                    closed.add(it)
                    closed.size > 1
                }
            }
            advanceTimeBy(10_000)
            display.value = 6
            advanceTimeBy(10_000)
            assertEquals(listOf(6, 6), closed)
        }

    @Test fun newWorkStopsRetries() =
        runTest {
            active.value = false
            backgroundScope.launch {
                releaseIdleScreen(active, display) {
                    closed.add(it)
                    false
                }
            }
            advanceTimeBy(1_000)
            active.value = true
            runCurrent()
            advanceTimeBy(10_000)
            assertEquals(listOf(7), closed)
        }
}
