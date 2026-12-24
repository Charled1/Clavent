package dev.clavent.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ADR-0045: the Health composer handles the short ones on the phone; everything else goes to Clavent. */
class QuickEntryTest {
    @Test
    fun `a metric word and a value become a reading`() {
        assertEquals(QuickEntry.Record(HealthMetric.GLUCOSE, "104"), QuickEntry.parse("şeker 104"))
        assertEquals(QuickEntry.Record(HealthMetric.BLOOD_PRESSURE, "128/82"), QuickEntry.parse("Tansiyon 128/82"))
        assertEquals(QuickEntry.Record(HealthMetric.WEIGHT, "81.4"), QuickEntry.parse("kilo 81,4"))
        assertEquals(QuickEntry.Record(HealthMetric.PULSE, "66"), QuickEntry.parse("nabız 66"))
        assertEquals(QuickEntry.Record(HealthMetric.SLEEP, "7:15"), QuickEntry.parse("uyku 7:15"))
    }

    @Test
    fun `glasses of water and a taken dose`() {
        assertEquals(QuickEntry.Water(2), QuickEntry.parse("2 bardak su"))
        assertEquals(QuickEntry.Water(1), QuickEntry.parse("bir bardak su"))
        assertEquals(QuickEntry.Dose("D3"), QuickEntry.parse("D3'ü aldım"))
        assertEquals(QuickEntry.Dose("ramipril"), QuickEntry.parse("ramipril aldım"))
    }

    @Test
    fun `anything else is for Orion`() {
        assertNull(QuickEntry.parse("dün gece kötü uyudum, neden olabilir?"))
        assertNull(QuickEntry.parse("şeker"))
        assertNull(QuickEntry.parse(""))
    }
}
