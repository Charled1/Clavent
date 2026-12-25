package dev.clavent.budget

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class MainMoneyToolsTest {
    private class FakeData : MainMoneyData {
        val before = mutableListOf<MainMoney.Total>()
        val month = mutableListOf<MainMoney.Dated>()
        val goals = mutableListOf<SavingGoal>()
        var nets = mapOf<YearMonth, Long>()
        val assets = mapOf(7L to ("PPF fonu" to 540_000L))
        private var nextId = 1L

        override fun carried(monthStart: LocalDate) = before.toList()

        override fun month(monthStart: LocalDate) = month.filter { !it.date.isBefore(monthStart) }

        override fun monthlyNets(now: YearMonth) = nets

        override fun goals() = goals.sortedBy { it.priority }

        override fun insertGoal(g: SavingGoal): Long {
            val id = nextId++
            goals += g.copy(id = id)
            return id
        }

        override fun updateGoal(g: SavingGoal) {
            goals.replaceAll { if (it.id == g.id) g else it }
        }

        override fun deleteGoal(id: Long) = goals.removeIf { it.id == id }

        override fun investValue(assetId: Long) = assets[assetId]?.second

        override fun assetName(assetId: Long) = assets[assetId]?.first

        override fun findAsset(query: String) = assets.entries.firstOrNull { it.value.first.contains(query, ignoreCase = true) }?.key
    }

    private val data = FakeData()
    private val now = 1_000_000L
    private var changes = 0
    private val service = MainMoneyService(data, { now }, { LocalDate.of(2026, 12, 6) }, onChange = { changes++ })
    private val tools: List<PhoneTool> = mainMoneyTools(service)
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = true
        }

    private fun call(
        name: String,
        vararg args: Pair<String, Any>,
    ) = runBlocking {
        tools.first { it.name == name }.execute(
            buildJsonObject {
                args.forEach { (k, v) -> put(k, if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString())) }
            },
            ctx,
        )
    }

    @Test
    fun `balance read says when nothing is known and asks for the amount`() {
        val r = call("budget_balance")
        assertEquals(Effect.NO_CHANGE, r.effect)
        assertTrue(r.text, r.text.contains("not known"))
    }

    // User 2026-12-06: the main balance is never typed in; it is last month's carry plus this month's income minus spending.
    @Test
    fun `the balance is the carry plus this month's income minus spending, and cannot be set`() {
        data.before += MainMoney.Total(Kind.INCOME, Money.lira(40_000))
        data.before += MainMoney.Total(Kind.FIXED, Money.lira(15_000))
        data.month += MainMoney.Dated(Kind.INCOME, Money.lira(45_000), LocalDate.of(2026, 12, 1))
        data.month += MainMoney.Dated(Kind.VARIABLE, Money.lira(1_520), LocalDate.of(2026, 12, 3))
        org.junit.Assert.assertThrows(ToolArgumentException::class.java) { call("budget_balance", "set" to "99.000") }
        val r = call("budget_balance")
        assertEquals(Effect.NO_CHANGE, r.effect)
        assertTrue(r.text, r.text.contains("68.480"))
        assertTrue(r.text, r.text.contains("25.000"))
        assertEquals(Money.lira(68_480), service.balance())
        assertEquals(0, changes)
    }

    @Test
    fun `create puts a goal last in order and goals shows what each gets`() {
        data.before += MainMoney.Total(Kind.INCOME, Money.lira(10_000))
        call("budget_goal_create", "name" to "Bilgisayar", "target" to 9_000, "icon" to "computer")
        call("budget_goal_create", "name" to "Ev", "target" to "300.000", "due" to "2028-06", "asset" to "PPF")
        assertEquals(listOf(1, 2), data.goals.map { it.priority })
        assertEquals(LocalDate.of(2028, 6, 1), data.goals[1].due)
        assertEquals(7L, data.goals[1].assetId)
        val text = call("budget_goals").text
        assertTrue(text, text.contains("Bilgisayar: 9.000 / 9.000"))
        assertTrue(text, text.contains("Ev: 6.400 / 300.000"))
        assertTrue(text, text.contains("PPF fonu 5.400"))
        assertTrue(text, text.contains("Free: 0"))
    }

    @Test
    fun `set changes order, share and link, and none clears them`() {
        data.before += MainMoney.Total(Kind.INCOME, Money.lira(20_000))
        call("budget_goal_create", "name" to "Bilgisayar", "target" to 9_000)
        call("budget_goal_create", "name" to "Ev", "target" to 300_000)
        assertEquals(Effect.CHANGED, call("budget_goal_set", "goal" to "Ev", "priority" to 1, "share" to 3_000, "asset" to "PPF").effect)
        val ev = data.goals.first { it.name == "Ev" }
        assertEquals(1, ev.priority)
        assertEquals(2, data.goals.first { it.name == "Bilgisayar" }.priority)
        assertEquals(300_000L, ev.share)
        call("budget_goal_set", "goal" to "${ev.id}", "share" to "rest", "asset" to "none", "due" to "none")
        val again = data.goals.first { it.id == ev.id }
        assertNull(again.share)
        assertNull(again.assetId)
    }

    @Test
    fun `unknown goals, bad amounts and unknown investments are refused`() {
        assertEquals(Effect.FAILED, call("budget_goal_set", "goal" to "Yat", "priority" to 1).effect)
        assertEquals(Effect.FAILED, call("budget_goal_create", "name" to "Ev", "target" to "abc").effect)
        assertEquals(Effect.FAILED, call("budget_goal_create", "name" to "Ev", "target" to 1_000, "asset" to "Tesla").effect)
        assertEquals(Effect.FAILED, call("budget_goal_create", "name" to "Ev", "target" to 1_000, "due" to "dün").effect)
        assertEquals(0, data.goals.size)
    }

    @Test
    fun `delete removes a goal and closes the gap in the order`() {
        call("budget_goal_create", "name" to "A", "target" to 1_000)
        call("budget_goal_create", "name" to "B", "target" to 1_000)
        call("budget_goal_create", "name" to "C", "target" to 1_000)
        assertEquals(Effect.CHANGED, call("budget_goal_delete", "goal" to "B").effect)
        assertEquals(listOf("A" to 1, "C" to 2), data.goals.sortedBy { it.priority }.map { it.name to it.priority })
    }

    @Test
    fun `the status line carries the balance and the free part`() {
        data.before += MainMoney.Total(Kind.INCOME, Money.lira(23_480))
        call("budget_goal_create", "name" to "Bilgisayar", "target" to 9_000)
        val line = service.statusLine()!!
        assertTrue(line, line.contains("Ana para: 23.480 TL"))
        assertTrue(line, line.contains("serbest 14.480"))
    }

    @Test
    fun `writes tell the app and reads and refusals do not`() {
        call("budget_balance")
        call("budget_goals")
        call("budget_goal_create", "name" to "Ev", "target" to "abc")
        assertEquals(0, changes)
        call("budget_goal_create", "name" to "Ev", "target" to 5_000)
        assertEquals(1, changes)
    }

    @Test
    fun `the screen adds a goal last and previews a goal before saving it`() {
        data.before += MainMoney.Total(Kind.INCOME, Money.lira(10_000))
        service.addGoal("Bilgisayar", "computer", 900_000, null, null)
        val preview = service.preview(SavingGoal(0, "Ev", "home", 30_000_000, LocalDate.of(2028, 6, 1), 0, null, 7L, 0))
        val ev = preview.goals.last()
        assertEquals("Ev", ev.view.goal.name)
        assertEquals(2, ev.view.goal.priority)
        assertEquals(100_000L + 540_000L, ev.view.saved)
        assertEquals(1, data.goals.size)
        service.addGoal("Ev", "home", 30_000_000, LocalDate.of(2028, 6, 1), 7L)
        assertEquals(listOf(1, 2), data.goals.map { it.priority })
        assertEquals(0, changes)
    }

    @Test
    fun `the widget balance is null until something is known and then follows the records`() {
        assertNull(service.balance())
        data.before += MainMoney.Total(Kind.INCOME, Money.lira(25_000))
        assertEquals(Money.lira(25_000), service.balance())
        data.month += MainMoney.Dated(Kind.VARIABLE, Money.lira(1_520), LocalDate.of(2026, 12, 2))
        assertEquals(Money.lira(23_480), service.balance())
    }
}
