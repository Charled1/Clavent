package dev.clavent.budget

import dev.clavent.budget.Money.lira
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.YearMonth

/** #50 section 5: a plan stands on the records, waits for the user's tap, leaves their corrections alone and can go back. */
class BudgetDraftTest {
    @get:Rule val dir = TemporaryFolder()
    private val jan = YearMonth.of(2027, 1)
    private var day = LocalDate.of(2027, 1, 12)
    private val store = MemoryMonths()
    private val rules by lazy { MemoryRules(store, setOf("Market", "Eğlence")) }
    private val share = InMemorySavingShare(lira(1_000))
    private var waiting = 2
    private val drafts by lazy { open() }

    private fun open() = BudgetDrafts(dir.root.resolve("drafts.json"), rules, share, store::read, { day }, { waiting })

    private fun month(
        ym: YearMonth,
        income: Long,
        market: Long,
    ) = store.update(ym) {
        it.copy(
            plan = listOf(PlanRow("Market", Kind.VARIABLE, 0), PlanRow("Eğlence", Kind.VARIABLE, 0)),
            entries =
                listOf(
                    Entry(ym.atDay(1), lira(income), Kind.INCOME, "Maaş", "", ""),
                    Entry(ym.atDay(5), lira(market), Kind.VARIABLE, "Market", "", ""),
                ),
        )
    }

    private fun records() {
        month(jan.minusMonths(2), 40_000, 6_000)
        month(jan.minusMonths(1), 55_000, 8_000)
        month(jan, 50_000, 3_000)
        rules.setLimit("Market", lira(9_000))
    }

    private fun ask(json: String) =
        runBlocking {
            BudgetDraftTool(store, drafts, { day }) { "x" }.execute(
                Json.parseToJsonElement(json).jsonObject,
                object : ToolContext {
                    override suspend fun requestApproval(
                        title: String,
                        detail: String,
                    ) = error("a draft asks nothing")
                },
            )
        }

    private val plan = """{"limits":[{"category":"market","amount":5000},{"category":"Eğlence","amount":1000}],"saving":4000,"why":"Market en büyük kalem"}"""

    @Test fun `a draft changes nothing and counts only full months`() {
        records()
        val said = ask(plan)
        assertEquals(1, BudgetDraftTool.read(said.text))
        assertEquals(lira(9_000), rules.limits()["Market"])
        assertEquals(lira(1_000), share.savingShare())
        val b = drafts.state.value.single().basis
        assertEquals(DraftBasis(2, 4, lira(7_000), lira(40_000), lira(55_000), 2), b)
        assertEquals(lira(7_000), drafts.state.value.single().limits.first().usual)
    }

    @Test fun `apply and undo move only limits and saving`() {
        records()
        val before = (0..2L).map { store.read(jan.minusMonths(it)).entries }
        ask(plan)
        assertEquals(DraftDone.YES, drafts.apply(1))
        assertEquals(mapOf("Market" to lira(5_000), "Eğlence" to lira(1_000)), rules.limits())
        assertEquals(lira(4_000), share.savingShare())
        assertEquals("a second tap does nothing", DraftDone.NOT_OPEN, drafts.apply(1))
        assertEquals("it outlives the process", DraftState.APPLIED, open().state.value.single().state)
        assertEquals(DraftDone.YES, drafts.undo(1))
        assertEquals(mapOf("Market" to lira(9_000)), rules.limits())
        assertEquals(lira(1_000), share.savingShare())
        assertEquals(before, (0..2L).map { store.read(jan.minusMonths(it)).entries })
    }

    @Test fun `what the user set after the draft stays theirs, also on undo`() {
        records()
        ask(plan)
        rules.setLimit("Market", lira(7_500))
        share.setSavingShare(lira(2_500))
        assertEquals(DraftDone.YES, drafts.apply(1))
        assertEquals(mapOf("Market" to lira(7_500), "Eğlence" to lira(1_000)), rules.limits())
        assertEquals(lira(2_500), share.savingShare())
        assertEquals(listOf("Market", BudgetDraft.SAVING), drafts.state.value.single().kept)
        rules.setLimit("Eğlence", lira(1_200))
        drafts.undo(1)
        assertEquals(mapOf("Market" to lira(7_500), "Eğlence" to lira(1_200)), rules.limits())
        assertEquals(lira(2_500), share.savingShare())
    }

    @Test fun `next month the plan is old`() {
        records()
        ask(plan)
        day = LocalDate.of(2027, 2, 1)
        assertEquals(DraftDone.OLD, drafts.apply(1))
        assertEquals(lira(9_000), rules.limits()["Market"])
    }

    @Test fun `one value that does not land takes all back`() {
        records()
        val broken =
            object : BudgetRules by rules {
                override fun setLimit(
                    category: String,
                    amount: Long?,
                ) = if (category == "Eğlence") false else rules.setLimit(category, amount)
            }
        val d = BudgetDrafts(dir.root.resolve("b.json"), broken, share, store::read, { day })
        d.make(mapOf("Market" to lira(5_000), "Eğlence" to lira(1_000)), lira(4_000), "")
        assertEquals(DraftDone.FAILED, d.apply(1))
        assertEquals(mapOf("Market" to lira(9_000)), rules.limits())
        assertEquals(lira(1_000), share.savingShare())
        assertEquals(DraftState.OPEN, d.state.value.single().state)
    }

    @Test fun `an unknown category writes no plan and an empty past is said`() {
        records()
        val no = ask("""{"limits":[{"category":"Uzay","amount":5}]}""")
        assertEquals(Effect.NO_CHANGE, no.effect)
        assertNull(BudgetDraftTool.read(no.text))
        assertTrue(drafts.state.value.isEmpty())
        day = LocalDate.of(2026, 1, 3)
        assertTrue(ask("""{"saving":500}""").text.contains("Önceki aylardan kayıt yok"))
    }
}
