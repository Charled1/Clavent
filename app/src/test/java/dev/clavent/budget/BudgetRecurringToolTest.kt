package dev.clavent.budget

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.YearMonth

/** G: budget_recurring lists/sets/removes; due records wait for approval; post asks the user first; status shows them. */
class BudgetRecurringToolTest {
    @get:Rule val tmp = TemporaryFolder()
    private val nov = YearMonth.of(2026, 11)
    private val today = LocalDate.of(2026, 11, 14)
    private val dir by lazy { tmp.newFolder("Bütçe") }
    private val bf by lazy { BudgetFile({ dir }) }
    private val rules by lazy { MemoryRules(bf) }
    private var changes = 0
    private val tools by lazy { budgetTools(bf, { today }, { changes++ }, rules) { "x" }.associateBy { it.name } }
    private var approve = true
    private var asked = 0
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean {
                asked++
                return approve
            }
        }

    private fun call(
        name: String,
        json: String,
    ): ToolResult = runBlocking { (tools.getValue(name) as PhoneTool).execute(Json.parseToJsonElement(json).jsonObject, ctx) }

    @Test
    fun `set saves a recurring record but adds nothing until approved`() {
        assertEquals(Risk.WRITE, tools.getValue("budget_recurring").risk)
        val r = call("budget_recurring", """{"action":"set","category":"Konut","kind":"sabit","amount":15000,"day":1,"note":"kira"}""")
        assertEquals(Effect.CHANGED, r.effect)
        assertEquals(nov, rules.recurring().single().start)
        assertEquals(emptyList<Long>(), bf.read(nov).entries.map { it.amount })
        val text = call("budget_status", "{}").text
        assertTrue(text, text.contains("Onay bekleyen tekrarlayanlar: #1 Konut 15.000 (2026-11-01)"))
    }

    @Test
    fun `post adds the due records only after the user approves`() {
        rules.saveRecurring(Recurring(category = "Konut", kind = Kind.FIXED, amount = 1500000, note = "kira", day = 3, start = nov))
        approve = false
        assertEquals(Effect.NEEDS_USER, call("budget_recurring", """{"action":"post","id":1}""").effect)
        assertEquals(0, bf.read(nov).entries.size)
        approve = true
        assertEquals(Effect.CHANGED, call("budget_recurring", """{"action":"post","id":1}""").effect)
        assertEquals(listOf(1500000L), bf.read(nov).entries.map { it.amount })
        assertEquals(2, asked)
        val text = call("budget_status", "{}").text
        assertTrue(text, text.contains("Tekrarlayanlar: aylık gider 15.000 · gelir 0 — #1 Konut 15.000 (sabit) her ayın 3'ü — kira"))
    }

    @Test
    fun `list and remove`() {
        rules.saveRecurring(Recurring(category = "Gelir", kind = Kind.INCOME, amount = 4500000, note = "maaş", day = 28, start = nov))
        val list = call("budget_recurring", """{"action":"list"}""")
        assertTrue(list.text, list.text.contains("#1 Gelir 45.000 (gelir) her ayın 28'i — maaş · sonraki 2026-11-28 · aktif"))
        assertEquals(Effect.CHANGED, call("budget_recurring", """{"action":"remove","id":1}""").effect)
        assertTrue(rules.recurring().isEmpty())
        assertEquals(Effect.NO_CHANGE, call("budget_recurring", """{"action":"remove","id":9}""").effect)
    }
}
