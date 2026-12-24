package dev.clavent.budget.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v4 adds saving_goal (user decisions 2026-12-06); the hand-written migration matches the exported schema (instrumented test runs it). */
class BudgetSchemaV4Test {
    private val schema by lazy { File("../data/schemas/dev.clavent.budget.db.BudgetDatabase/4.json").readText() }
    private val db by lazy { File("../data/src/main/java/dev/clavent/budget/db/BudgetDatabase.kt").readText() }

    @Test
    fun `schema 4 has the goal table with its columns`() {
        assertTrue(schema.contains("\"tableName\": \"saving_goal\""))
        for (col in listOf("target", "due", "priority", "share", "asset_id", "created_at")) {
            assertTrue(col, schema.contains("\"columnName\": \"$col\""))
        }
    }

    @Test
    fun `both builders run the v4 migration and the version is bumped once`() {
        assertEquals(2, Regex("""addMigrations\(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4[,)]""").findAll(db).count())
        assertEquals(1, Regex("version = 4").findAll(db).count() + Regex("version = 5").findAll(db).count())
        assertTrue(db.contains("CREATE TABLE IF NOT EXISTS `saving_goal`"))
    }
}
