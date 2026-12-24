package dev.clavent.keepalive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** P0-07: the background-health card's decisions, from device facts alone. */
class BackgroundHealthTest {
    private val healthy =
        BackgroundHealthInputs(
            batteryUnrestricted = true,
            autostartOn = true,
            keepAliveRunning = true,
            phantomKillerOff = true,
            lastRunAtMs = 1_700_000_000_000L,
        )

    private fun row(
        rows: List<BackgroundHealthRow>,
        check: BackgroundHealthCheck,
    ) = rows.first { it.check == check }

    @Test fun `all five checks are reported in a fixed order`() {
        assertEquals(BackgroundHealthCheck.entries, BackgroundHealth.decide(healthy).map { it.check })
    }

    @Test fun `unrestricted battery is ok and restricted battery needs the exemption screen`() {
        val rows = BackgroundHealth.decide(healthy)
        assertEquals(BackgroundHealthStatus.OK, row(rows, BackgroundHealthCheck.BATTERY).status)
        assertEquals(BackgroundHealthFix.NONE, row(rows, BackgroundHealthCheck.BATTERY).fix)

        val restricted = BackgroundHealth.decide(healthy.copy(batteryUnrestricted = false))
        assertEquals(BackgroundHealthStatus.ACTION_NEEDED, row(restricted, BackgroundHealthCheck.BATTERY).status)
        assertEquals(BackgroundHealthFix.BATTERY_SETTINGS, row(restricted, BackgroundHealthCheck.BATTERY).fix)
    }

    @Test fun `autostart that cannot be read is unknown, never a false ok`() {
        val unknown = BackgroundHealth.decide(healthy.copy(autostartOn = null))
        assertEquals(BackgroundHealthStatus.UNKNOWN, row(unknown, BackgroundHealthCheck.AUTOSTART).status)
        assertEquals(BackgroundHealthFix.AUTOSTART, row(unknown, BackgroundHealthCheck.AUTOSTART).fix)

        val off = BackgroundHealth.decide(healthy.copy(autostartOn = false))
        assertEquals(BackgroundHealthStatus.ACTION_NEEDED, row(off, BackgroundHealthCheck.AUTOSTART).status)
        assertEquals(BackgroundHealthFix.AUTOSTART, row(off, BackgroundHealthCheck.AUTOSTART).fix)

        assertEquals(
            BackgroundHealthStatus.OK,
            row(BackgroundHealth.decide(healthy), BackgroundHealthCheck.AUTOSTART).status,
        )
    }

    @Test fun `a stopped keep-alive service can be started from the card`() {
        val rows = BackgroundHealth.decide(healthy.copy(keepAliveRunning = false))
        assertEquals(BackgroundHealthStatus.ACTION_NEEDED, row(rows, BackgroundHealthCheck.KEEPALIVE_SERVICE).status)
        assertEquals(BackgroundHealthFix.START_KEEPALIVE, row(rows, BackgroundHealthCheck.KEEPALIVE_SERVICE).fix)
    }

    @Test fun `a failed keep-alive start is failed even while an instance exists, with a retry`() {
        val running = BackgroundHealth.decide(healthy.copy(keepAliveStartFailed = true))
        assertEquals(BackgroundHealthStatus.FAILED, row(running, BackgroundHealthCheck.KEEPALIVE_SERVICE).status)
        assertEquals(BackgroundHealthFix.START_KEEPALIVE, row(running, BackgroundHealthCheck.KEEPALIVE_SERVICE).fix)

        val stopped = BackgroundHealth.decide(healthy.copy(keepAliveRunning = false, keepAliveStartFailed = true))
        assertEquals(BackgroundHealthStatus.FAILED, row(stopped, BackgroundHealthCheck.KEEPALIVE_SERVICE).status)
        assertEquals(BackgroundHealthFix.START_KEEPALIVE, row(stopped, BackgroundHealthCheck.KEEPALIVE_SERVICE).fix)
    }

    @Test fun `phantom killer is ok only when read off, and unknown when unreadable`() {
        assertEquals(
            BackgroundHealthStatus.ACTION_NEEDED,
            row(
                BackgroundHealth.decide(healthy.copy(phantomKillerOff = false)),
                BackgroundHealthCheck.PHANTOM_KILLER,
            ).status,
        )
        val unreadable = BackgroundHealth.decide(healthy.copy(phantomKillerOff = null))
        assertEquals(BackgroundHealthStatus.UNKNOWN, row(unreadable, BackgroundHealthCheck.PHANTOM_KILLER).status)
        assertEquals(BackgroundHealthFix.APP_DETAILS, row(unreadable, BackgroundHealthCheck.PHANTOM_KILLER).fix)
    }

    @Test fun `phantom setting parsing accepts only an explicit off`() {
        assertEquals(true, BackgroundHealth.phantomKillerOff("false"))
        assertEquals(true, BackgroundHealth.phantomKillerOff("0"))
        assertEquals(false, BackgroundHealth.phantomKillerOff("true"))
        assertEquals(false, BackgroundHealth.phantomKillerOff("1"))
        assertEquals(null, BackgroundHealth.phantomKillerOff(null))
        assertEquals(null, BackgroundHealth.phantomKillerOff("null"))
        assertEquals(null, BackgroundHealth.phantomKillerOff(""))
        assertEquals(null, BackgroundHealth.phantomKillerOff("garbage"))
    }

    @Test fun `last run is the newest of task runs and connector runs, zero when neither ran`() {
        assertEquals(0L, BackgroundHealth.lastRunOf(emptyList(), 0L))
        assertEquals(300L, BackgroundHealth.lastRunOf(listOf(100L, 300L, 200L), 250L))
        assertEquals(250L, BackgroundHealth.lastRunOf(listOf(100L), 250L))
        assertEquals(0L, BackgroundHealth.lastRunOf(listOf(0L, -5L), 0L))
    }

    @Test fun `a never-run schedule is unknown and offers starting the service`() {
        val rows = BackgroundHealth.decide(healthy.copy(lastRunAtMs = 0L))
        assertEquals(BackgroundHealthStatus.UNKNOWN, row(rows, BackgroundHealthCheck.LAST_RUN).status)
        assertEquals(BackgroundHealthFix.START_KEEPALIVE, row(rows, BackgroundHealthCheck.LAST_RUN).fix)
        assertEquals(
            BackgroundHealthStatus.OK,
            row(BackgroundHealth.decide(healthy), BackgroundHealthCheck.LAST_RUN).status,
        )
    }

    @Test fun `every row but a healthy one carries exactly one fix`() {
        val rows =
            BackgroundHealth.decide(
                BackgroundHealthInputs(
                    batteryUnrestricted = false,
                    autostartOn = null,
                    keepAliveRunning = false,
                    phantomKillerOff = null,
                    lastRunAtMs = 0L,
                ),
            )
        assertTrue(rows.all { it.fix != BackgroundHealthFix.NONE })
        assertTrue(BackgroundHealth.decide(healthy).all { it.fix == BackgroundHealthFix.NONE })
    }
}
