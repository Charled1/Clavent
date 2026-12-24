package dev.clavent.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0045: what a reading may look like, from the model's or the user's text. */
class HealthCoreTest {
    private fun ok(
        metric: HealthMetric,
        value: String,
        quality: Int? = null,
    ) = HealthParse.reading(metric, value, quality).getOrThrow()

    private fun bad(
        metric: HealthMetric,
        value: String,
        quality: Int? = null,
    ) = HealthParse.reading(metric, value, quality).exceptionOrNull()?.message

    @Test
    fun bloodPressureTakesSlashAndTheShortTurkishForm() {
        assertEquals(Reading(128.0, 82.0), ok(HealthMetric.BLOOD_PRESSURE, "128/82"))
        assertEquals(Reading(130.0, 80.0), ok(HealthMetric.BLOOD_PRESSURE, "13/8"))
        assertEquals(Reading(125.0, 85.0), ok(HealthMetric.BLOOD_PRESSURE, "12.5/8.5"))
        assertTrue(bad(HealthMetric.BLOOD_PRESSURE, "82/128")!!.contains("systolic"))
        assertTrue(bad(HealthMetric.BLOOD_PRESSURE, "128")!!.contains("systolic/diastolic"))
        assertTrue(bad(HealthMetric.BLOOD_PRESSURE, "400/90")!!.contains("range"))
    }

    @Test
    fun singleNumbersAreCheckedAgainstTheirRange() {
        assertEquals(Reading(97.0), ok(HealthMetric.SPO2, "97"))
        assertEquals(Reading(97.0), ok(HealthMetric.SPO2, "%97"))
        assertEquals(Reading(81.4), ok(HealthMetric.WEIGHT, "81,4"))
        assertEquals(Reading(66.0), ok(HealthMetric.PULSE, "66 bpm"))
        assertTrue(bad(HealthMetric.SPO2, "101")!!.contains("range"))
        assertTrue(bad(HealthMetric.PULSE, "abc")!!.contains("number"))
        assertTrue(bad(HealthMetric.GLUCOSE, "5")!!.contains("range"))
    }

    @Test
    fun sleepTakesHoursMinutesOrMinutesAndAQuality() {
        assertEquals(Reading(335.0, quality = 62), ok(HealthMetric.SLEEP, "5:35", 62))
        assertEquals(Reading(420.0), ok(HealthMetric.SLEEP, "420"))
        assertTrue(bad(HealthMetric.SLEEP, "5:35", 120)!!.contains("quality"))
        assertTrue(bad(HealthMetric.SLEEP, "25:00")!!.contains("range"))
    }

    @Test
    fun theMetricIsFoundByItsKeyOrNothing() {
        assertEquals(HealthMetric.SPO2, HealthMetric.byKey("spo2"))
        assertEquals(HealthMetric.BLOOD_PRESSURE, HealthMetric.byKey("Blood_Pressure"))
        assertNull(HealthMetric.byKey("mood"))
    }

    @Test
    fun formattingShowsTheReadingTheWayItWasGiven() {
        assertEquals("128/82 mmHg", HealthFormat.reading(HealthMetric.BLOOD_PRESSURE, Reading(128.0, 82.0)))
        assertEquals("81.4 kg", HealthFormat.reading(HealthMetric.WEIGHT, Reading(81.4)))
        assertEquals("5:35 (quality 62)", HealthFormat.reading(HealthMetric.SLEEP, Reading(335.0, quality = 62)))
        assertEquals("97 %", HealthFormat.reading(HealthMetric.SPO2, Reading(97.0)))
    }
}
