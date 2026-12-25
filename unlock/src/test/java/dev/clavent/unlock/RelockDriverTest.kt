package dev.clavent.unlock

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RelockDriverTest {
    private var now = 100_000L
    private val watcher = RelockWatcher { now }
    private val busy = MutableStateFlow(false)
    private val audit = mutableListOf<String>()
    private var locks = 0
    private val driver =
        RelockDriver(watcher, {
            locks++
            "a11y"
        }, { audit += it }, idleMs = 50)

    private fun scenario(block: suspend () -> Unit) =
        runBlocking {
            val job = launch { driver.run(busy) }
            delay(20)
            block()
            job.cancel()
        }

    @Test fun `locks once the agent has been idle after our unlock`() =
        scenario {
            busy.value = true
            delay(10)
            watcher.unlockedByUs()
            now += 60_000
            busy.value = false
            delay(200)
            assertEquals(1, locks)
            assertEquals(listOf("screen_relock ok method=a11y"), audit)
        }

    @Test fun `new work within the idle gap keeps it unlocked`() =
        scenario {
            busy.value = true
            delay(10)
            watcher.unlockedByUs()
            now += 60_000
            busy.value = false
            delay(10)
            busy.value = true
            delay(10)
            delay(200)
            assertEquals(0, locks)
        }

    @Test fun `user activity skips the lock`() =
        scenario {
            busy.value = true
            delay(10)
            watcher.unlockedByUs()
            now += 10_000
            watcher.userInput()
            busy.value = false
            delay(200)
            assertEquals(0, locks)
            assertEquals(listOf("screen_relock skipped user_active"), audit)
        }

    @Test fun `idle without our unlock does nothing`() =
        scenario {
            busy.value = true
            delay(10)
            busy.value = false
            delay(200)
            assertEquals(0, locks)
            assertEquals(emptyList<String>(), audit)
        }

    @Test fun `failed lock is audited`() =
        runBlocking {
            val failing = RelockDriver(watcher, { null }, { audit += it }, idleMs = 10)
            val job = launch { failing.run(busy) }
            delay(20)
            busy.value = true
            delay(10)
            watcher.unlockedByUs()
            now += 60_000
            busy.value = false
            delay(150)
            job.cancel()
            assertEquals(listOf("screen_relock failed"), audit)
        }
}
