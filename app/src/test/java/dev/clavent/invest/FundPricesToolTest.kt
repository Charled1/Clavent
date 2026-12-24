package dev.clavent.invest

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.AutoPolicy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/** The fund's price history: the agent asked for it and had to write a script, because no tool gave it (2026-12-23). */
class FundPricesToolTest {
    private val asked = mutableListOf<Pair<String, Int>>()
    private var now = LocalDateTime.parse("2026-12-23T09:00")

    /** Work days of the last [months], each a hundredth of a percent dearer than the one before. */
    private fun series(months: Int): List<Pair<LocalDate, BigDecimal>> {
        val end = LocalDate.parse("2026-12-22")
        return generateSequence(end.minusMonths(months.toLong())) { it.plusDays(1) }
            .takeWhile { it <= end }
            .filter { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }
            .mapIndexed { i, day -> day to BigDecimal("0.400000").add(BigDecimal("0.000100").multiply(BigDecimal(i))) }
            .toList()
    }

    private fun tool(
        read: suspend (String, Int) -> List<Pair<LocalDate, BigDecimal>> = { code, months ->
            asked += code to months
            series(months)
        },
    ): PhoneTool = fundPricesTool(read) { now }

    private fun PhoneTool.run(vararg args: Pair<String, Any>): ToolResult =
        runBlocking {
            execute(
                buildJsonObject { args.forEach { (k, v) -> put(k, if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString())) } },
                object : ToolContext {
                    override suspend fun requestApproval(
                        title: String,
                        detail: String,
                    ) = error("no card for a public price")
                },
            )
        }

    private fun rows(text: String) = text.lines().filter { Regex("\\d{4}-\\d{2}-\\d{2},.*").matches(it) }

    @Test fun `a month comes day by day with its change and yearly pace`() {
        val result = tool().run("code" to "zqx")
        assertEquals(Effect.NO_CHANGE, result.effect)
        assertEquals(listOf("ZQX" to 1), asked)
        val want = series(1)
        assertEquals(want.size, rows(result.text).size)
        assertEquals("2026-12-22,${want.last().second}", rows(result.text).last())
        assertTrue(result.text, result.text.contains("<untrusted") && result.text.contains("change") && result.text.contains("a year"))
    }

    @Test fun `a long period is thinned and always keeps its first and newest price`() {
        val result = tool().run("code" to "ZQX", "months" to 60)
        val want = series(60)
        val shown = rows(result.text)
        assertTrue("${shown.size}", shown.size in 58..63)
        assertTrue(shown.first().startsWith(want.first().first.toString()))
        assertTrue(shown.last().startsWith(want.last().first.toString()))
        assertTrue(rows(tool().run("code" to "ZQX", "months" to 60, "every" to "week").text).size in 255..265)
    }

    @Test fun `too many days at once are refused with the way out`() {
        val result = tool().run("code" to "ZQX", "months" to 36, "every" to "day")
        assertEquals(Effect.FAILED, result.effect)
        assertTrue(result.text, result.text.contains("week"))
    }

    @Test fun `the same question within half an hour is not asked again`() {
        val tool = tool()
        repeat(3) { tool.run("code" to "ZQX", "months" to 12) }
        assertEquals(1, asked.size)
        now = now.plusMinutes(31)
        tool.run("code" to "ZQX", "months" to 12)
        assertEquals(2, asked.size)
    }

    @Test fun `an unknown code and a dead site are told apart from prices`() {
        assertEquals(Effect.FAILED, tool { _, _ -> emptyList() }.run("code" to "YOK").effect)
        val dead = tool { _, _ -> throw IOException("down") }.run("code" to "ZQX")
        assertEquals(Effect.FAILED, dead.effect)
        assertFalse(dead.text.contains("down"))
        listOf(arrayOf<Pair<String, Any>>("code" to "a b"), arrayOf("code" to "ZQX", "months" to 7)).forEach { args ->
            assertTrue(runCatching { tool().run(*args) }.fold({ it.effect == Effect.FAILED }, { true }))
        }
    }

    @Test fun `it runs without a card`() {
        assertTrue("fund_prices" in AutoPolicy.AUTO_OK)
    }
}
