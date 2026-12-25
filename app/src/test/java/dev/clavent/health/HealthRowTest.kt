package dev.clavent.health

import dev.clavent.health.db.MeasurementRow
import dev.clavent.health.db.toMeasurement
import dev.clavent.health.db.toRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** ADR-0045: what a stored row keeps in the clear (metric, time, source) and what only as cipher text. */
class HealthRowTest {
    /** Reversible and visibly not the plain text. */
    private val cipher =
        object : FieldCipher {
            override fun encrypt(plain: String) = "enc:" + plain.reversed()

            override fun decrypt(cipher: String) = cipher.removePrefix("enc:").reversed()
        }

    private val m = Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = 1_764_918_120_000, reading = Reading(128.0, 82.0), source = "FitCloud", note = "after coffee")

    @Test
    fun valuesAndNotesAreStoredOnlyEncrypted() {
        val row = m.toRow(cipher)
        assertEquals("blood_pressure", row.metric)
        assertEquals(m.takenAt, row.takenAt)
        assertEquals(m.takenAt / MINUTE_MS, row.minute)
        assertEquals("fitcloud", row.sourceKey)
        assertFalse(row.payload, row.payload.contains("128"))
        assertFalse(row.payload, row.payload.contains("coffee"))
    }

    @Test
    fun aRowReadsBackToTheSameMeasurement() {
        assertEquals(m.copy(id = 7), m.toRow(cipher).copy(id = 7).toMeasurement(cipher))
    }

    @Test
    fun aRowThatCannotBeDecryptedOrHasAnUnknownMetricIsSkipped() {
        val broken =
            object : FieldCipher {
                override fun encrypt(plain: String) = plain

                override fun decrypt(cipher: String): String = throw IllegalStateException("key gone")
            }
        assertNull(m.toRow(cipher).toMeasurement(broken))
        assertNull(MeasurementRow(1, "mood", 0, 0, "x", "x", "{}").toMeasurement(cipher))
    }
}
