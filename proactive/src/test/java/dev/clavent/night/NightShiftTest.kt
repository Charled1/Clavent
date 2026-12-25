package dev.clavent.night

import dev.clavent.proactive.R
import dev.clavent.proactive.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class NightShiftTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun at(hour: Int) = ZonedDateTime.of(2026, 12, 7, hour, 10, 0, 0, zone)

    private val text: (Int, List<Any>) -> String = { id, args -> "$id${args.joinToString(prefix = "(", postfix = ")")}" }

    @Test
    fun `runs once between 01 and 06 while charging and idle`() {
        assertTrue(NightShift.shouldRun(at(3), enabled = true, charging = true, idle = true, lastRun = null))
        assertFalse(NightShift.shouldRun(at(3), enabled = true, charging = true, idle = true, lastRun = LocalDate.of(2026, 12, 7)))
        assertTrue(NightShift.shouldRun(at(3), enabled = true, charging = true, idle = true, lastRun = LocalDate.of(2026, 12, 6)))
    }

    @Test
    fun `does not run outside the window, off the charger, in use or switched off`() {
        assertFalse(NightShift.shouldRun(at(0), enabled = true, charging = true, idle = true, lastRun = null))
        assertFalse(NightShift.shouldRun(at(6), enabled = true, charging = true, idle = true, lastRun = null))
        assertTrue(NightShift.shouldRun(at(1), enabled = true, charging = true, idle = true, lastRun = null))
        assertFalse(NightShift.shouldRun(at(3), enabled = true, charging = false, idle = true, lastRun = null))
        assertFalse(NightShift.shouldRun(at(3), enabled = true, charging = true, idle = false, lastRun = null))
        assertFalse(NightShift.shouldRun(at(3), enabled = false, charging = true, idle = true, lastRun = null))
    }

    @Test
    fun `all services up reads as all good`() {
        val lines = NightShift.lines(NightChecks(engine = true, mcp = true, shizuku = true, eventTimes = null), text)
        assertEquals(listOf("${R.string.night_all_good}()"), lines)
    }

    @Test
    fun `each problem gets its own line and goes first`() {
        val lines = NightShift.lines(NightChecks(engine = false, mcp = true, shizuku = false, eventTimes = listOf("14:00")), text)
        assertEquals("${R.string.night_engine_down}()", lines[0])
        assertEquals("${R.string.night_shizuku_down}()", lines[1])
        assertEquals("${R.string.night_events}(1, 14:00)", lines[2])
        assertEquals(3, lines.size)
    }

    @Test
    fun `calendar shows how many events and the first time, never titles`() {
        val lines = NightShift.lines(NightChecks(true, true, true, eventTimes = listOf("09:30", "14:00")), text)
        assertEquals("${R.string.night_events}(2, 09:30)", lines[1])
    }

    @Test
    fun `an empty day says so, no permission says nothing`() {
        assertEquals("${R.string.night_no_events}()", NightShift.lines(NightChecks(true, true, true, eventTimes = emptyList()), text)[1])
        assertEquals(1, NightShift.lines(NightChecks(true, true, true, eventTimes = null), text).size)
    }

    @Test
    fun `the card is one per day and stays in the feed without waking the phone`() {
        val card = NightShift.card(at(3), listOf("a", "b"), text)
        assertEquals("night:2026-12-07", card.id)
        assertEquals(NightShift.KIND, card.kind)
        assertEquals(Route.FEED, card.route)
        assertEquals("a\nb", card.body)
        assertEquals("${R.string.night_card_title}(03:10)", card.title)
    }
}
