package dev.clavent.memory.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** E9: v3 adds nav_paths.state; the hand-written migration matches the exported schema (instrumented test runs it). */
class NavPathSchemaTest {
    @Test
    fun `schema 3 has the state column the migration adds, defaulting to ACTIVE`() {
        // Schema + database live in :memory since the extraction (G2/A1).
        val schema = File("../memory/schemas/dev.clavent.memory.db.MemoryDatabase/3.json").readText()
        assertTrue(schema.contains("\"fieldPath\": \"state\""))
        assertTrue(schema.contains("\"defaultValue\": \"'ACTIVE'\""))
        val db = File("../memory/src/main/java/dev/clavent/memory/db/MemoryDatabase.kt").readText()
        assertTrue(db.contains("ALTER TABLE `nav_paths` ADD COLUMN `state` TEXT NOT NULL DEFAULT 'ACTIVE'"))
        assertTrue(db.contains("addMigrations(MIGRATION_1_2, MIGRATION_2_3)"))
        assertEquals(1, Regex("version = 3").findAll(db).count())
    }
}
