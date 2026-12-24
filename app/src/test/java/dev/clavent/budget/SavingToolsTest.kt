package dev.clavent.budget

import dev.clavent.budget.Money.lira
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.YearMonth

/** Spec 2026-12-06: the user says the saving, the agent sets and moves it; budget_status speaks the pool. */
class SavingToolsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dec = YearMonth.of(2026, 12)
    private val today = LocalDate.of(2026, 12, 6)
    private val dir by lazy { tmp.newFolder("Bütçe") }
    private val bf by lazy { BudgetFile({ dir }) }
    private val rules by lazy { MemoryRules(bf) }
    private val share = InMemorySavingShare()
    private var changes = 0
    private val exported = mutableListOf<YearMonth>()
    private var approve = true
    private var plan: PoolPlan? = null
    private var askedTitle: String? = null
    private var askedDetail: String? = null
    private val pool by lazy { PoolReader({ listOf(MainMoney.Total(Kind.INCOME, lira(10_000))) }, bf::read, rules::recurring, share) { plan ?: PoolPlan(Paydays.calendar(it)) } }
    private val tools by lazy {
        budgetTools(
            bf,
            { today },
            { changes++ },
            rules,
            share = share,
            pool = pool,
            savingMoveTitle = { "Birikim taşınsın mı?" },
            export = { ym -> exported += ym; java.io.File("/cache/budget/butce-$ym.pdf") },
        ) { "x" }.associateBy { it.name }
    }
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean {
                askedTitle = title
                askedDetail = detail
                return approve
            }
        }

    private fun call(
        name: String,
        json: String = "{}",
    ): ToolResult = runBlocking { (tools.getValue(name) as PhoneTool).execute(Json.parseToJsonElement(json).jsonObject, ctx) }

    private fun december() {
        bf.update(dec) {
            it.copy(
                entries =
                    listOf(
                        Entry(dec.atDay(1), lira(80_000), Kind.INCOME, "Maaş", "", ""),
                        Entry(dec.atDay(2), lira(41_053), Kind.VARIABLE, "Market", "", ""),
                    ),
            )
        }
        rules.saveRecurring(Recurring(category = "Konut", kind = Kind.FIXED, amount = lira(12_000), note = "kira", day = 10, start = dec))
        rules.saveRecurring(Recurring(category = "Konut", kind = Kind.FIXED, amount = lira(3_000), note = "fatura", day = 20, start = dec))
    }

    @Test fun `saving sets reads and clears the share`() {
        assertEquals(Risk.WRITE, (tools.getValue("budget_saving") as PhoneTool).risk)
        assertEquals(Effect.CHANGED, call("budget_saving", """{"amount":"5.000"}""").effect)
        assertEquals(lira(5_000), share.savingShare())
        assertEquals(1, changes)
        val read = call("budget_saving")
        assertEquals(Effect.NO_CHANGE, read.effect)
        assertTrue(read.text, read.text.contains("5.000 TL"))
        call("budget_saving", """{"clear":true}""")
        assertNull(share.savingShare())
    }

    @Test fun `saving move asks and records an invest entry`() {
        december()
        share.setSavingShare(lira(5_000))
        val r = call("budget_saving_move", """{"to":"Vadeli"}""")
        assertEquals(Effect.CHANGED, r.effect)
        assertEquals("Birikim taşınsın mı?", askedTitle)
        assertTrue(askedDetail!!, askedDetail!!.contains("5.000 TL") && askedDetail!!.contains("Vadeli"))
        val moved = bf.read(dec).entries.last()
        assertEquals(Kind.INVEST, moved.kind)
        assertEquals(BudgetPool.SAVING_CATEGORY, moved.category)
        assertEquals("Vadeli", moved.note)
        assertEquals(lira(5_000), moved.amount)
        assertEquals(today, moved.date)
        assertEquals(0L, pool.read(dec, today).reserved)
        assertTrue(r.text, r.text.contains("Vadeli"))
    }

    @Test fun `saving move to an investment names the asset`() {
        december()
        call("budget_saving_move", """{"to":"Yatırım","asset":"Altın","amount":"2.000"}""")
        assertEquals("Yatırım · Altın", bf.read(dec).entries.last().note)
        assertEquals(lira(2_000), bf.read(dec).entries.last().amount)
    }

    @Test fun `saving move declined writes nothing`() {
        december()
        share.setSavingShare(lira(5_000))
        approve = false
        val r = call("budget_saving_move", """{"to":"Vadeli"}""")
        assertEquals(Effect.NEEDS_USER, r.effect)
        assertEquals(2, bf.read(dec).entries.size)
        assertEquals(0, changes)
    }

    @Test fun `saving move with nothing reserved explains`() {
        december()
        val e = assertThrows(ToolArgumentException::class.java) { call("budget_saving_move", """{"to":"Vadeli"}""") }
        assertTrue(e.message!!, e.message!!.contains("taşınacak birikim kalmadı"))
    }

    @Test fun `saving move needs a known target`() {
        assertThrows(ToolArgumentException::class.java) { call("budget_saving_move", """{"to":"Kumbara","amount":"100"}""") }
    }

    @Test fun `with a payday known the free money is said to reach to it, not to the month's end`() {
        december()
        plan = PoolPlan(Cycle(dec.atDay(1), LocalDate.of(2027, 1, 15), payday = 15))
        val t = call("budget_status").text
        assertTrue(t, t.contains("Harcanabilir (maaş gününe, 2027-01-15): "))
        assertFalse(t, t.contains("ay sonuna"))
    }

    @Test fun `status shows the pool lines`() {
        december()
        share.setSavingShare(lira(5_000))
        val t = call("budget_status").text
        assertTrue(t, t.contains("Ana para: 48.947 TL"))
        assertTrue(t, t.contains("Devir: 10.000 TL"))
        assertTrue(t, t.contains("Kalan sabit (2): 15.000 TL"))
        assertTrue(t, t.contains("Birikim payı: 5.000 TL · taşınmadı"))
        assertTrue(t, t.contains("Harcanabilir (ay sonuna): 28.947 TL"))
        assertFalse(t, t.contains("Plan"))
        assertFalse(t, t.contains("gelir bilinmiyor"))
    }

    @Test fun `status says when the saving was moved`() {
        december()
        share.setSavingShare(lira(5_000))
        call("budget_saving_move", """{"to":"Vadeli"}""")
        assertTrue(call("budget_status").text.contains("Birikim payı: 5.000 TL · taşındı (5.000 TL)"))
    }

    @Test fun `budget_plan is no longer offered`() {
        assertFalse(tools.containsKey("budget_plan"))
        assertTrue(tools.containsKey("budget_saving"))
        assertTrue(tools.containsKey("budget_saving_move"))
    }

    @Test fun `export tool writes the month and returns the file path`() {
        assertEquals(Risk.READ, (tools.getValue("budget_export") as PhoneTool).risk)
        val r = call("budget_export")
        assertEquals(listOf(dec), exported)
        assertTrue(r.text, r.text.contains("butce-2026-12.pdf"))
        call("budget_export", """{"month":"2026-11"}""")
        assertEquals(YearMonth.of(2026, 11), exported.last())
        assertThrows(ToolArgumentException::class.java) { call("budget_export", """{"month":"2026-13"}""") }
    }

    @Test fun `without an exporter there is no export tool`() {
        assertFalse(budgetTools(bf, { today }) { "x" }.any { it.name == "budget_export" })
    }
}
