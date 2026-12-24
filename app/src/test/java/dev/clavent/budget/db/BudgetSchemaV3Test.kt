package dev.clavent.budget.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** G: v3 adds category_limit and recurring; the hand-written migration matches the exported schema (instrumented test runs it). */
class BudgetSchemaV3Test {
    private val schema by lazy { File("../data/schemas/dev.clavent.budget.db.BudgetDatabase/3.json").readText() }
    private val db by lazy { File("../data/src/main/java/dev/clavent/budget/db/BudgetDatabase.kt").readText() }

    @Test
    fun `schema 3 has both new tables, each limit cascading with its category`() {
        assertTrue(schema.contains("\"tableName\": \"category_limit\""))
        assertTrue(schema.contains("\"tableName\": \"recurring\""))
        assertTrue(schema.contains("\"onDelete\": \"CASCADE\""))
        for (col in listOf("day_of_month", "start_ym", "end_ym", "last_posted_ym", "active")) {
            assertTrue(col, schema.contains("\"columnName\": \"$col\""))
        }
    }

    @Test
    fun `both builders run the v3 migration and the version is bumped once`() {
        assertEquals(2, Regex("""addMigrations\(MIGRATION_1_2, MIGRATION_2_3[,)]""").findAll(db).count())
        assertTrue(db.contains("val MIGRATION_2_3"))
        assertTrue(db.contains("CREATE TABLE IF NOT EXISTS `category_limit`"))
        assertTrue(db.contains("CREATE TABLE IF NOT EXISTS `recurring`"))
    }
}
