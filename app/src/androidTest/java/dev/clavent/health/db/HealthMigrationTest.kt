package dev.clavent.health.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** ADR-0045 rule 10: v1 readings survive the move to v2, and the new tables exist and are empty. */
@RunWith(AndroidJUnit4::class)
class HealthMigrationTest {
    private val name = "health-migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), HealthDatabase::class.java)

    @Test fun v1ToV2KeepsReadingsAndAddsTheBookTables() {
        helper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO measurement (id, metric, taken_at, minute, source, source_key, payload) VALUES (3, 'pulse', 60000, 1, 'FitCloud', 'fitcloud', 'enc')")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 2, true, MIGRATION_1_2)
        db.query("SELECT metric, payload FROM measurement WHERE id = 3").use {
            it.moveToFirst()
            assertEquals("pulse", it.getString(0))
            assertEquals("enc", it.getString(1))
        }
        for (table in listOf("med", "dose_log", "entry", "lab_result", "lab_draft")) {
            db.query("SELECT COUNT(*) FROM $table").use {
                it.moveToFirst()
                assertEquals(table, 0, it.getInt(0))
            }
        }
        db.close()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.databaseBuilder(context, HealthDatabase::class.java, name).addMigrations(MIGRATION_1_2).build()
        assertEquals(0, runBlocking { room.bookDao().meds() }.size)
        room.close()
    }
}
