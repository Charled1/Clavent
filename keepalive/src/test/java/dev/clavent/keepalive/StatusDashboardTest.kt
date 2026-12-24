package dev.clavent.keepalive

import org.junit.Assert.assertEquals
import org.junit.Test

/** Gece tasarımı B: one Clavent notification whose lines the user picks; amounts can be masked on the lock screen. */
class StatusDashboardTest {
    private val facts =
        DashFacts(
            match = "GS 2–1 TS · 67' · Süper Lig",
            pressure = "118/76",
            spendLeft = "350 ₺",
            mainMoney = "42.000 ₺",
            futures = "2 · +12,40 $",
        )
    private val all = DashPrefs(match = true, health = true, spend = true, money = true, futures = true, hideLocked = false)

    @Test fun `every known fact is a line, in a fixed order`() {
        assertEquals(
            listOf(DashKind.MATCH, DashKind.HEALTH, DashKind.SPEND, DashKind.MONEY, DashKind.FUTURES),
            StatusDashboard.lines(facts, all, masked = false).map { it.kind },
        )
    }

    @Test fun `a switched off or unknown fact is left out`() {
        val p = all.copy(health = false, futures = false)
        val f = facts.copy(spendLeft = null)
        assertEquals(listOf(DashKind.MATCH, DashKind.MONEY), StatusDashboard.lines(f, p, masked = false).map { it.kind })
    }

    @Test fun `masked lines hide every number but the match`() {
        val lines = StatusDashboard.lines(facts, all, masked = true)
        assertEquals("GS 2–1 TS · 67' · Süper Lig", lines.first().value)
        assertEquals(listOf(StatusDashboard.MASK), lines.drop(1).map { it.value }.distinct())
    }

    @Test fun `the public version is needed only when hiding while locked`() {
        assertEquals(false, StatusDashboard.needsPublic(all))
        assertEquals(true, StatusDashboard.needsPublic(all.copy(hideLocked = true)))
    }

    @Test fun `futures line is the open count and the summed open result`() {
        val fmt = { n: Int, pnl: Double? -> "$n|${pnl?.let { Math.round(it * 10) / 10.0 }}" }
        assertEquals(null, StatusDashboard.futures(emptyList(), fmt))
        assertEquals("3|12.4", StatusDashboard.futures(listOf(10.0, null, 2.4), fmt))
        assertEquals("1|null", StatusDashboard.futures(listOf(null), fmt))
    }
}
