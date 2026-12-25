package dev.clavent.keepalive

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardReadsTest {
    @Test fun disabledLinesNeverReadTheirSources() =
        runBlocking {
            var reads = 0
            val read = {
                reads++
                "value"
            }
            val off = DashPrefs(match = false, health = false, spend = false, money = false, futures = false)
            assertEquals(DashFacts(), readDashboard(off, "match", read, read, read) { read() })
            assertEquals(0, reads)
            val enabled = off.copy(futures = true, spend = true)
            assertEquals(DashFacts(spendLeft = "value", futures = "value"), readDashboard(enabled, null, read, read, read) { read() })
            assertEquals(2, reads)
        }

    @Test fun unavailableFuturesLeaveOtherLinesIntact() =
        runBlocking {
            val facts = readDashboard(DashPrefs(), "match", { null }, { null }, { "money" }) { error("offline") }
            assertEquals(DashFacts(match = "match", mainMoney = "money"), facts)
        }
}
