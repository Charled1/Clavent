package dev.clavent.budget.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigDecimal

/** v5 keeps amounts in kuruş (spec 2026-12-06): no table changes, every stored amount ×100 (instrumented test runs it). */
class BudgetSchemaV5Test {
    private val schema by lazy { File("../data/schemas/dev.clavent.budget.db.BudgetDatabase/5.json").readText() }
    private val db by lazy { File("../data/src/main/java/dev/clavent/budget/db/BudgetDatabase.kt").readText() }

    @Test
    fun `schema 5 is exported`() {
        assertTrue(schema.contains("\"version\": 5"))
    }

    @Test
    fun `both builders run the v5 migration and the version is bumped once`() {
        assertEquals(2, Regex("""addMigrations\(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5\)""").findAll(db).count())
        assertEquals(1, Regex("version = 5").findAll(db).count())
    }

    @Test
    fun `every stored amount is multiplied once`() {
        for (sql in listOf(
            "UPDATE entry SET amount = amount * 100",
            "UPDATE recurring SET amount = amount * 100",
            "UPDATE category_limit SET amount = amount * 100",
            "UPDATE plan_row SET amount = amount * 100",
            "UPDATE saving_goal SET target = target * 100, share = share * 100",
        )) {
            assertEquals(sql, 1, Regex(Regex.escape(sql)).findAll(db).count())
        }
    }

    @Test
    fun `investment value turns into kurus`() {
        assertEquals(123450L, investKurus(BigDecimal("1234.5")))
        assertEquals(0L, investKurus(BigDecimal("0.004")))
    }
}
