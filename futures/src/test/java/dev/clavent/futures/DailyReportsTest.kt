package dev.clavent.futures

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** When the daily report is written, and that it is written once. */
class DailyReportsTest {
    private val today = LocalDate.parse("2026-12-20")
    private val midnight = DailyReportBuilder.startOf(today)
    private val minute = 60_000L
    private val hour = 60 * minute
    private var now = midnight + 10 * minute
    private var account = ReportAccount("A", demo = false)
    private val store = InMemoryFuturesStore()
    private val reports = DailyReports(store, { now }, { 0L }) { account }

    private fun trade(
        id: String,
        closed: Long = midnight - hour,
        pnl: Double? = 10.0,
        context: String = "A",
    ) = Position(
        id, Kind.REAL, null, "BTCUSDT", Side.LONG, 100.0, 1.0, 95.0, 110.0, closed - hour, closed,
        closedAt = closed, pnl = pnl, r = pnl?.div(5), reconciliationUnknown = pnl == null, contextId = context,
    )

    private fun rows() = store.journal(Int.MAX_VALUE).filter { it.id.startsWith(DailyReports.PREFIX) }

    @Test fun `a finished day is reported once however often the heartbeat asks`() =
        runBlocking {
            store.savePosition(trade("a"))
            now = midnight + 9 * minute
            assertFalse("the last virtual trades of the day are still being settled", reports.due())
            now = midnight + 10 * minute
            assertTrue(reports.due())
            assertEquals(1, reports.write())
            assertFalse(reports.due())
            assertEquals(0, reports.write())
            val restarted = DailyReports(store, { now }, { 0L }) { account }
            assertEquals("a restarted app writes no second row", 0, restarted.write())
            val row = rows().single()
            assertEquals("daily-report-A-2026-12-19", row.id)
            assertEquals("2026-12-19", reports.all().single().day)
            now += 24 * hour
            assertTrue(reports.due())
        }

    @Test fun `parallel runs save one row`() {
        store.savePosition(trade("a"))
        val saved = runBlocking { List(3) { async(Dispatchers.Default) { reports.write() } }.sumOf { it.await() } }
        assertEquals(1, saved)
        assertEquals(1, rows().size)
    }

    @Test fun `a late result corrects the numbers but not the claim`() =
        runBlocking {
            store.savePosition(trade("a", pnl = null))
            reports.write()
            val first = reports.all().single()
            assertEquals(1, first.sections.single().unknown)

            store.savePosition(trade("a", pnl = -5.0))
            assertFalse("not again within the hour", reports.due())
            now += hour
            assertTrue(reports.due())
            assertEquals(1, reports.write())
            val fixed = reports.all().single()
            assertEquals(-5.0, fixed.sections.single().net!!, 0.0)
            assertEquals(first.writtenAt, fixed.writtenAt)
            assertEquals(now, fixed.updatedAt)
            assertEquals(first.hypothesis, fixed.hypothesis)

            now += 48 * hour
            store.savePosition(trade("a", pnl = 99.0))
            reports.write()
            assertEquals(
                "after two days the report is closed",
                -5.0,
                reports.all().first { it.day == "2026-12-19" }.sections.single().net!!,
                0.0,
            )
        }

    @Test fun `days missed while the phone was off are caught up in order for a week`() =
        runBlocking {
            for (back in 1..9) store.savePosition(trade("d$back", closed = midnight - (back - 1) * 24 * hour - hour))
            store.savePosition(trade("today", closed = midnight + minute))
            assertEquals(7, reports.write())
            val days = reports.all()
            assertEquals("2026-12-19", days.first().day)
            assertEquals("2026-12-13", days.last().day)
            assertNull(days.last().check)
            val carried = days[5].check!!.hypothesis
            assertEquals("each day continues the claim of the day before", days.last().hypothesis, carried)
            assertEquals(HypothesisState.SUPPORTED, days[1].check!!.state)
            assertEquals(0, reports.write())
        }

    @Test fun `each account has its own reports`() =
        runBlocking {
            store.savePosition(trade("a", pnl = 1.0))
            store.savePosition(trade("b", pnl = 2.0, context = "B"))
            reports.write()
            account = ReportAccount("B", demo = true)
            assertTrue("a switched account is due at once", reports.due())
            reports.write()
            assertEquals(2.0, reports.all().single().sections.single().net!!, 0.0)
            assertTrue(reports.all().single().demo)
            account = ReportAccount("A", demo = false)
            assertEquals(1.0, reports.all().single().sections.single().net!!, 0.0)
        }

    @Test fun `nothing else in the store changes`() =
        runBlocking {
            store.savePosition(trade("a", pnl = -50.0))
            val before = everythingButJournal()
            reports.write()
            assertEquals(before, everythingButJournal())
            assertEquals(1, store.journal(99).size)
        }

    private fun everythingButJournal() =
        listOf(
            store.positions(),
            store.proposals(99),
            store.rules(),
            store.ruleChanges(),
            store.openCards(),
            store.lessons(),
        )

    private val rules = RuleSet()
    private val exchange = FakeExchange { now }
    private val client = BinanceFutures(exchange, { "https://demo-fapi.binance.com" }, { "key" to "secret" }, { now })
    private val sync = AccountSync(client, store, { rules }) { now }
    private val executor =
        OrderExecutor(client, store, { rules }, { sync.sync(it) }, { error("no order here") }, {}, {}) { now }
    private val futures = Futures(store, client, sync, executor, { rules }, { 24 }, {}, { now })

    private fun call(day: String? = null): ToolResult =
        runBlocking {
            futuresTools(futures).first { it.name == "futures_daily_report" }.execute(
                JsonObject(listOfNotNull(day?.let { "day" to JsonPrimitive(it) }).toMap()),
                object : ToolContext {
                    override suspend fun requestApproval(
                        title: String,
                        detail: String,
                    ) = error("no approval is asked")
                },
            )
        }

    @Test fun `the agent reads the stored report the running day and an empty one`() {
        val context = runBlocking { client.contextId() }
        assertTrue(call().text, "\"final\":false" in call().text && "No report for any finished day" in call().text)
        store.savePosition(trade("a", pnl = -5.0, context = context))
        store.savePosition(trade("b", pnl = 7.0, context = context, closed = now - minute))
        runBlocking { futures.dailyReports.write() }

        val last = call()
        assertEquals(Effect.NO_CHANGE, last.effect)
        listOf("untrusted", "\"final\":true", "\"day\":\"2026-12-19\"", "\"demo\":true", "\"net\":-5.0")
            .plus("\"commissionMissing\":1")
            .forEach { assertTrue(last.text, it in last.text) }
        assertEquals(last.text, call("2026-12-19").text)
        assertFalse("the account id stays inside", context in last.text)

        val running = call("today").text
        assertTrue(running, "\"final\":false" in running && "\"net\":7.0" in running)
        assertEquals("looking at today stores nothing", 1, rows().size)
        assertTrue("No report for 2026-01-01" in call("2026-01-01").text)
        assertThrows(ToolArgumentException::class.java) { call("yesterday") }
        assertTrue("mcp__phone__futures_daily_report" in FUTURES_TOOLS)
    }
}
