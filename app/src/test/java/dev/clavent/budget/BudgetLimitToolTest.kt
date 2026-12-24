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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.YearMonth

/** G: budget_limit sets/removes a category's monthly limit; budget_status shows limits with what is spent. */
class BudgetLimitToolTest {
    @get:Rule val tmp = TemporaryFolder()
    private val nov = YearMonth.of(2026, 11)
    private val today = LocalDate.of(2026, 11, 14)
    private val dir by lazy { tmp.newFolder("Bütçe") }
    private val bf by lazy { BudgetFile({ dir }) }
    private val rules by lazy { MemoryRules(bf) }
    private var changes = 0
    private val tools by lazy { budgetTools(bf, { today }, { changes++ }, rules) { "x" }.associateBy { it.name } }
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = true
        }

    private fun call(
        name: String,
        json: String,
    ): ToolResult = runBlocking { (tools.getValue(name) as PhoneTool).execute(Json.parseToJsonElement(json).jsonObject, ctx) }

    @Test
    fun `limit is set, replaced and removed, and is a write`() {
        assertEquals(Risk.WRITE, tools.getValue("budget_limit").risk)
        assertEquals(Effect.CHANGED, call("budget_limit", """{"category":"market","amount":4000}""").effect)
        assertEquals(mapOf("Market" to 400000L), rules.limits())
        call("budget_limit", """{"category":"Market","remove":true}""")
        assertEquals(emptyMap<String, Long>(), rules.limits())
        assertEquals(2, changes)
    }

    @Test
    fun `an unknown category changes nothing`() {
        val r = call("budget_limit", """{"category":"Kahve","amount":500}""")
        assertEquals(Effect.NO_CHANGE, r.effect)
        assertTrue(r.text.contains("Kahve"))
        assertEquals(0, changes)
    }

    @Test
    fun `status lists each limit with spent and left`() {
        bf.update(nov) { it.copy(entries = listOf(Entry(today, 450000, Kind.VARIABLE, "Market", "", ""))) }
        rules.setLimit("Market", 400000)
        rules.setLimit("Ulaşım", 100000)
        val text = call("budget_status", "{}").text
        assertTrue(text, text.contains("Limitler: Market 4.500/4.000 (aşıldı 500), Ulaşım 0/1.000 (kalan 1.000)"))
    }

    @Test
    fun `without the Room rules there is no limit tool`() {
        assertFalse(budgetTools(bf, { today }, {}) { "x" }.any { it.name == "budget_limit" })
    }
}
