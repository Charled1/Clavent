package dev.clavent.automation

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundHoldTest {
    @Test
    fun `holding remembers since when and survives a restart`() {
        var saved: Long? = null
        val hold = BackgroundHold(load = { saved }, save = { saved = it }, clock = { 1_000L })
        hold.hold()
        assertEquals(1_000L, hold.since.value)
        assertEquals(1_000L, saved)
        val again = BackgroundHold(load = { saved }, save = { saved = it }, clock = { 9_000L })
        assertEquals(1_000L, again.since.value)
    }

    @Test
    fun `holding twice keeps the first time`() {
        var t = 1_000L
        val hold = BackgroundHold(load = { null }, save = {}, clock = { t })
        hold.hold()
        t = 5_000L
        hold.hold()
        assertEquals(1_000L, hold.since.value)
    }

    @Test
    fun `a queued run waits while held and goes on resume`() =
        runBlocking {
            var saved: Long? = null
            val hold = BackgroundHold(load = { saved }, save = { saved = it }, clock = { 1L })
            hold.hold()
            val waiting = launch { hold.awaitOpen() }
            repeat(5) { yield() }
            assertFalse(waiting.isCompleted)
            hold.release()
            withTimeout(2_000) { waiting.join() }
            assertTrue(waiting.isCompleted)
            assertNull(saved)
        }
}
