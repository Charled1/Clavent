package dev.clavent.health.db

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.health.HealthMetric
import dev.clavent.health.KeystoreFieldCipher
import dev.clavent.health.Measurement
import dev.clavent.health.Reading
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** ADR-0045 on a device: the real Keystore cipher, the same-slot rule and the stored row. */
@RunWith(AndroidJUnit4::class)
class RoomHealthRepoTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: HealthDatabase
    private lateinit var repo: RoomHealthRepo
    private val t = 1_764_918_120_000L

    @Before fun open() {
        db = HealthDatabase.inMemory(context)
        repo = RoomHealthRepo(db.dao(), KeystoreFieldCipher())
    }

    @After fun close() = db.close()

    private fun bp(
        sys: Double,
        at: Long = t,
        source: String = "FitCloud",
    ) = Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = at, reading = Reading(sys, 80.0), source = source, note = "after coffee")

    @Test fun aReadingReadsBackAndIsEncryptedAtRest() =
        runBlocking {
            assertFalse(repo.upsert(bp(128.0)))
            val read = repo.latest(HealthMetric.BLOOD_PRESSURE)!!
            assertEquals(128.0, read.reading.v1, 0.0)
            assertEquals("after coffee", read.note)
            val row = db.dao().latest("blood_pressure")!!
            assertFalse(row.payload.contains("128"))
            assertFalse(row.payload.contains("coffee"))
        }

    @Test fun theSameMinuteAndSourceUpdatesOtherSourcesAdd() =
        runBlocking {
            repo.upsert(bp(128.0))
            assertTrue(repo.upsert(bp(131.0, at = t + 20_000, source = "fitcloud")))
            repo.upsert(bp(125.0, source = "manual"))
            val rows = repo.between(HealthMetric.BLOOD_PRESSURE, t - 1, t + 60_000)
            assertEquals(listOf(131.0, 125.0).sorted(), rows.map { it.reading.v1 }.sorted())
        }
}
