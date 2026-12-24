package dev.clavent.budget.db

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class BudgetDaoTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: BudgetDatabase

    @Before fun open() {
        db = BudgetDatabase.inMemory(context)
    }

    @After fun close() = db.close()

    private fun entry(
        date: String,
        category: Long,
        amount: Long = 100,
    ) = EntryRow(
        date = LocalDate.parse(date),
        amount = amount,
        kind = Kind.VARIABLE,
        categoryId = category,
        note = "",
        method = "",
        source = EntrySource.CHAT,
        createdAt = 1,
        updatedAt = 1,
    )

    @Test fun seedCreatesFourteenCategoriesOnce() {
        val name = "seed-test.db"
        context.deleteDatabase(name)
        BudgetDatabase.open(context, name).apply { assertEquals(14, dao().categories().size) }.close()
        BudgetDatabase.open(context, name).apply { assertEquals(14, dao().categories().size) }.close()
        context.deleteDatabase(name)
    }

    @Test fun entriesBetweenIsHalfOpen() {
        val dao = db.dao()
        val cat = dao.categories().first().id
        dao.insertEntry(entry("2026-11-30", cat))
        dao.insertEntry(entry("2026-12-01", cat))
        val nov = dao.entriesBetween(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-01"))
        assertEquals(listOf(LocalDate.parse("2026-11-30")), nov.map { it.date })
    }

    @Test fun replacePlanSwapsOnlyThatMonth() {
        val dao = db.dao()
        dao.replacePlan("2026-10", listOf(PlanRowEntity(ym = "2026-10", name = "Kira", kind = Kind.FIXED, amount = 15000)))
        dao.replacePlan("2026-11", listOf(PlanRowEntity(ym = "2026-11", name = "Kira", kind = Kind.FIXED, amount = 15000)))
        dao.replacePlan("2026-11", listOf(PlanRowEntity(ym = "2026-11", name = "Kira", kind = Kind.FIXED, amount = 17000)))
        assertEquals(listOf(15000L), dao.planFor("2026-10").map { it.amount })
        assertEquals(listOf(17000L), dao.planFor("2026-11").map { it.amount })
    }

    @Test fun observeEntriesEmitsAfterInsert() =
        runBlocking {
            val dao = db.dao()
            val from = LocalDate.parse("2026-11-01")
            val to = LocalDate.parse("2026-12-01")
            assertTrue(dao.observeEntriesBetween(from, to).first().isEmpty())
            val cat = dao.categories().first()
            dao.insertEntry(entry("2026-11-10", cat.id))
            val rows = dao.observeEntriesBetween(from, to).first()
            assertEquals(1, rows.size)
            assertEquals(cat.name, rows[0].category.name)
        }
}
