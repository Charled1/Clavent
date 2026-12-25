package dev.clavent.budget.db

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.budget.Entry
import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import dev.clavent.budget.PlanRow
import dev.clavent.budget.Recurring
import dev.clavent.budget.budgetTools
import dev.clavent.budget.ui.BudgetEdits
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.YearMonth
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class RoomBudgetStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: BudgetDatabase
    private lateinit var store: RoomBudgetStore
    private val nov = YearMonth.of(2026, 11)

    @Before fun open() {
        db = BudgetDatabase.inMemory(context)
        store = RoomBudgetStore(db)
    }

    @After fun close() = db.close()

    private fun e(
        day: Int,
        amount: Long,
        cat: String = "Market",
    ) = Entry(LocalDate.of(2026, 11, day), amount, Kind.VARIABLE, cat, "", "")

    @Test fun addThenReadReturnsEntryWithId() {
        store.update(nov) { it.copy(entries = it.entries + e(10, 270)) }
        val read = store.read(nov).entries.single()
        assertTrue(read.id > 0)
        assertEquals(EntrySource.CHAT, read.source)
        assertEquals(270L, read.amount)
        assertEquals("Market", read.category)
    }

    @Test fun editKeepsIdAndCreatedAt() {
        store.update(nov) { it.copy(entries = it.entries + e(10, 270)) }
        val before = store.read(nov).entries.single()
        val createdAt = db.dao().entriesBetween(nov.atDay(1), nov.plusMonths(1).atDay(1)).single().createdAt
        store.update(nov) { m -> m.copy(entries = m.entries.map { it.copy(amount = 300) }) }
        val after = store.read(nov).entries.single()
        assertEquals(before.id, after.id)
        assertEquals(300L, after.amount)
        assertEquals(createdAt, db.dao().entriesBetween(nov.atDay(1), nov.plusMonths(1).atDay(1)).single().createdAt)
    }

    @Test fun editMovingDateToNextMonthMovesTheRowOnce() {
        store.update(nov) { it.copy(entries = it.entries + e(30, 270)) }
        val saved = store.read(nov).entries.single()
        BudgetEdits.save(store, saved, saved.copy(date = LocalDate.of(2026, 12, 1)))
        assertTrue(store.read(nov).entries.isEmpty())
        val moved = store.read(nov.plusMonths(1)).entries.single()
        assertEquals(saved.id, moved.id)
        assertEquals(LocalDate.of(2026, 12, 1), moved.date)
    }

    @Test fun newMonthStartsWithLastMonthsPlan() {
        val plan = listOf(PlanRow("Kira", Kind.FIXED, 15000), PlanRow("Maaş", Kind.INCOME, 45000))
        store.update(nov.minusMonths(1)) { it.copy(plan = plan) }
        assertEquals(plan, store.read(nov).plan)
        store.update(nov) { it.copy(entries = it.entries + e(2, 50)) }
        assertEquals(plan, store.read(nov).plan)
        assertEquals(plan, db.dao().planFor("2026-11").map { PlanRow(it.name, it.kind, it.amount) })
    }

    @Test fun unknownCategoryIsCreatedOnceThenReused() {
        val seeded = db.dao().categories().size
        store.update(nov) { it.copy(entries = it.entries + e(3, 10, "Kırtasiye")) }
        store.update(nov) { it.copy(entries = it.entries + e(4, 20, "kırtasiye ")) }
        assertEquals(seeded + 1, db.dao().categories().size)
        assertEquals(listOf("Kırtasiye", "Kırtasiye"), store.read(nov).entries.map { it.category })
    }

    @Test fun concurrentUpdatesKeepBothEntries() {
        val a = thread { store.update(nov) { it.copy(entries = it.entries + e(5, 1)) } }
        val b = thread { store.update(nov) { it.copy(entries = it.entries + e(6, 2)) } }
        a.join()
        b.join()
        assertEquals(2, store.read(nov).entries.size)
    }

    @Test fun observeMonthEmitsAfterToolWrite() =
        runBlocking {
            val today = LocalDate.of(2026, 11, 14)
            val add = budgetTools(store, { today }) { "fail" }.first { it.name == "budget_add" } as PhoneTool
            val ctx =
                object : ToolContext {
                    override suspend fun requestApproval(
                        title: String,
                        detail: String,
                    ) = true
                }
            add.execute(Json.parseToJsonElement("""{"amount":270,"kind":"değişken","category":"Market"}""").jsonObject, ctx)
            assertEquals(listOf(270L), store.observeMonth(nov).first().entries.map { it.amount })
        }

    @Test fun limitIsSetByNameReplacedAndRemoved() {
        assertTrue(store.setLimit("market", 4000))
        assertTrue(store.setLimit("Market", 3500))
        assertEquals(mapOf("Market" to 3500L), store.limits())
        assertFalse(store.setLimit("Yok böyle", 100))
        assertTrue(store.setLimit("Market", null))
        assertEquals(emptyMap<String, Long>(), store.limits())
    }

    @Test fun recurringIsSavedPostedOnceAndRemoved() {
        val id = store.saveRecurring(Recurring(category = "Konut", kind = Kind.FIXED, amount = 15000, note = "kira", day = 31, start = nov))
        val entry = Entry(LocalDate.of(2026, 11, 30), 15000, Kind.FIXED, "Konut", "kira", "", source = EntrySource.RECURRING)
        store.postRecurring(id, listOf(entry), nov)
        store.postRecurring(id, listOf(entry), nov)
        assertEquals(listOf(EntrySource.RECURRING), store.read(nov).entries.map { it.source })
        assertEquals(nov, store.recurring().single().lastPosted)
        assertEquals(31, store.recurring().single().day)
        assertTrue(store.removeRecurring(id))
        assertEquals(emptyList<Recurring>(), store.recurring())
    }

    /** Final review: approving into a month with no records yet keeps last month's plan, as a first write does. */
    @Test fun postingIntoAnEmptyMonthKeepsLastMonthsPlan() {
        val oct = nov.minusMonths(1)
        store.update(oct) { it.copy(plan = listOf(PlanRow("Maaş", Kind.INCOME, 45000))) }
        val id = store.saveRecurring(Recurring(category = "Konut", kind = Kind.FIXED, amount = 15000, note = "kira", day = 1, start = nov))
        store.postRecurring(id, listOf(Entry(nov.atDay(1), 15000, Kind.FIXED, "Konut", "kira", "", source = EntrySource.RECURRING)), nov)
        assertEquals(listOf(PlanRow("Maaş", Kind.INCOME, 45000)), store.read(nov).plan)
        assertEquals(1, store.read(nov).entries.size)
    }
}
