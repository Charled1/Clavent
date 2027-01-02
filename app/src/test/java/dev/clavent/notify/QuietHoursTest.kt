package dev.clavent.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** E3: quiet hours have an on/off switch; an older setup with both times keeps working (spec "Davranış"). */
class QuietHoursTest {
    private fun at(
        h: Int,
        m: Int = 0,
    ) = LocalDateTime.of(2026, 11, 28, h, m)

    @Test
    fun `a stored switch wins, without one the night is quiet`() {
        assertTrue(QuietHours.enabled(true, null, null))
        assertFalse(QuietHours.enabled(false, "22:00", "08:00"))
        assertTrue(QuietHours.enabled(null, "22:00", "08:00"))
        assertTrue(QuietHours.enabled(null, null, null))
        assertTrue(QuietHours.active(at(23), true, QuietHours.NIGHT_FROM, QuietHours.NIGHT_TO))
        assertFalse(QuietHours.active(at(7), true, QuietHours.NIGHT_FROM, QuietHours.NIGHT_TO))
        assertFalse(QuietHours.enabled(null, "bad", "08:00"))
    }

    @Test
    fun `off never silences`() {
        assertFalse(QuietHours.active(at(23), false, "22:00", "08:00"))
    }

    @Test
    fun `a window across midnight`() {
        assertTrue(QuietHours.active(at(23), true, "22:00", "08:00"))
        assertTrue(QuietHours.active(at(7, 59), true, "22:00", "08:00"))
        assertFalse(QuietHours.active(at(8), true, "22:00", "08:00"))
        assertFalse(QuietHours.active(at(12), true, "22:00", "08:00"))
    }

    @Test
    fun `equal or missing ends never silence`() {
        assertFalse(QuietHours.active(at(22), true, "22:00", "22:00"))
        assertFalse(QuietHours.active(at(22), true, null, "08:00"))
    }

    @Test
    fun `times are written and read as HH-mm`() {
        assertEquals("07:05", QuietHours.format(7, 5))
        assertEquals(22 to 30, QuietHours.parse(" 22:30 "))
        assertNull(QuietHours.parse("24:00"))
        assertNull(QuietHours.parse(null))
    }
}
