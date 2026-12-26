package dev.clavent.support

import dev.clavent.chat.ChatItem
import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StarTest {
    private val now = 1_800_000_000_000L
    private val settings = AppSettings(FuturesSettingsTest.FakePrefs())
    private val user = ChatItem.User("u", "aç")
    private val answer = ChatItem.Assistant("a", "Tamam")

    private fun tool(key: String) = ChatItem.Tool(key, "app_open", "")

    private fun jobs(
        count: Int,
        at: Long,
    ) = (1..count).map { takeTurn(settings, at) }

    @Test fun `it waits for the first days and for enough jobs`() {
        assertTrue(jobs(20, now).none { it })
        val later = now + Star.FIRST_MS
        assertTrue("jobs were counted meanwhile", takeTurn(settings, later))
    }

    @Test fun `days alone are not enough`() {
        takeTurn(settings, now)
        assertEquals(listOf(false, false, false, true), jobs(4, now + Star.FIRST_MS))
    }

    @Test fun `being shown counts, and twice is all`() {
        jobs(Star.JOBS, now)
        val first = now + Star.FIRST_MS
        assertEquals(listOf(true, false, false), jobs(3, first))
        assertFalse(takeTurn(settings, first + Star.AGAIN_MS - 1))
        assertTrue(takeTurn(settings, first + Star.AGAIN_MS))
        assertTrue(jobs(3, first + 20 * Star.AGAIN_MS).none { it })
    }

    @Test fun `it never stands next to the coffee`() {
        jobs(Star.JOBS, now)
        val day = now + Star.FIRST_MS
        settings.setCoffeeNextAt(Coffee.nextFrom(day))
        assertFalse("the coffee was put off today", takeTurn(settings, day))
        val after = day + Star.FIRST_MS
        assertTrue(takeTurn(settings, after))
        assertEquals("the coffee moves on", Coffee.nextFrom(after), settings.coffeeNextAt.value)
    }

    @Test fun `a clock that was set back starts the first days again`() {
        assertTrue(Star.needsStart(now + 2 * Star.AGAIN_MS, now))
        assertFalse(Star.needsStart(now + Star.AGAIN_MS, now))
    }

    @Test fun `only a job that ended with an answer went well`() {
        assertTrue(Star.wentWell(listOf(user, tool("1"), tool("2"), answer)))
        assertFalse("a plain answer", Star.wentWell(listOf(user, answer)))
        assertFalse("the steps of an older turn", Star.wentWell(listOf(user, tool("1"), tool("2"), answer, user, answer)))
        assertFalse("an error on the way", Star.wentWell(listOf(user, tool("1"), tool("2"), ChatItem.Notice("n", "olmadı", isError = true), answer)))
        val half = ChatItem.TaskSummary("s", emptyList(), done = 1, total = 3, stopped = false, elapsedMs = 1)
        assertFalse("half done", Star.wentWell(listOf(user, tool("1"), tool("2"), answer, half)))
        assertTrue(Star.wentWell(listOf(user, tool("1"), tool("2"), answer, half.copy(done = 3))))
        assertFalse("no answer", Star.wentWell(listOf(user, tool("1"), tool("2"))))
        assertFalse(Star.wentWell(emptyList()))
    }
}
