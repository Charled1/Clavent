package dev.clavent.memory.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** MemoryDatabase v1 → v2 adds nav_paths and keeps the memory tables (İş 4b, CLAUDE.md rule 10). */
@RunWith(AndroidJUnit4::class)
class MemoryMigrationTest {
    private val name = "memory-migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), MemoryDatabase::class.java)

    @Test fun v1ToV2KeepsNotesAndAddsNavPaths() {
        helper.createDatabase(name, 1).apply {
            execSQL(
                "INSERT INTO screen_note (id, day, time, at_millis, app, title, text, app_folded, folded) " +
                    "VALUES (3, '2026-11-27', '10:00', 1, 'Saat', 'Alarm', 'yedi', 'saat', 'saat alarm yedi')",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 2, true, MemoryDatabase.MIGRATION_1_2)
        db.query("SELECT text FROM screen_note WHERE id = 3").use {
            it.moveToFirst()
            assertEquals("yedi", it.getString(0))
        }
        db.query("SELECT COUNT(*) FROM nav_paths").use {
            it.moveToFirst()
            assertEquals(0, it.getInt(0))
        }
        db.close()
    }

    /** E9: v2 → v3 adds nav_paths.state; a route saved before it stays ACTIVE (rule 10). */
    @Test fun v2ToV3KeepsRoutesActive() {
        helper.createDatabase(name, 2).apply {
            execSQL(
                "INSERT INTO nav_paths (id, pkg, request, steps, created_at, last_used_at, uses) VALUES (5, 'com.whatsapp', 'open', '[]', 1, 2, 3)",
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 3, true, MemoryDatabase.MIGRATION_2_3)
        db.query("SELECT state, uses FROM nav_paths WHERE id = 5").use {
            it.moveToFirst()
            assertEquals("ACTIVE", it.getString(0))
            assertEquals(3, it.getInt(1))
        }
        db.close()
    }

    /** Update safety (docs/update-safety.md): a phone on v1 (no nav_paths yet) or v2 must land on v3 in one open. */
    @Test fun everyStartingVersionReachesV3() {
        helper.createDatabase(name, 1).apply {
            execSQL(
                "INSERT INTO screen_note (id, day, time, at_millis, app, title, text, app_folded, folded) " +
                    "VALUES (3, '2026-11-27', '10:00', 1, 'Saat', 'Alarm', 'yedi', 'saat', 'saat alarm yedi')",
            )
            close()
        }
        val fromV1 = helper.runMigrationsAndValidate(name, 3, true, MemoryDatabase.MIGRATION_1_2, MemoryDatabase.MIGRATION_2_3)
        fromV1.query("SELECT text FROM screen_note WHERE id = 3").use {
            it.moveToFirst()
            assertEquals("yedi", it.getString(0))
        }
        fromV1.query("SELECT COUNT(*) FROM nav_paths").use {
            it.moveToFirst()
            assertEquals(0, it.getInt(0))
        }
        fromV1.close()

        val v2Name = "memory-migration-chain-v2.db"
        helper.createDatabase(v2Name, 2).apply {
            execSQL(
                "INSERT INTO nav_paths (id, pkg, request, steps, created_at, last_used_at, uses) " +
                    "VALUES (5, 'com.whatsapp', 'open', '[]', 1, 2, 3)",
            )
            close()
        }
        val fromV2 =
            helper.runMigrationsAndValidate(v2Name, 3, true, MemoryDatabase.MIGRATION_1_2, MemoryDatabase.MIGRATION_2_3)
        fromV2.query("SELECT state, uses FROM nav_paths WHERE id = 5").use {
            it.moveToFirst()
            assertEquals("ACTIVE", it.getString(0))
            assertEquals(3, it.getInt(1))
        }
        fromV2.close()
    }
}
