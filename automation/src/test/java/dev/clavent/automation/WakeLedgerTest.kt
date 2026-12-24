package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** B1 measurement: per-task daily wake/alarm/run counters, battery proxies and the 7-day summary. */
class WakeLedgerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone: ZoneId = ZoneId.of("UTC")
    private val day1: LocalDate = LocalDate.of(2026, 12, 13)
    private val day2: LocalDate = LocalDate.of(2026, 12, 14)

    private fun at(
        day: LocalDate,
        hour: Int,
    ): Long = day.atTime(hour, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()

    private fun ledger(dir: File) = WakeLedger(dir) { Instant.parse("2026-12-13T12:00:00Z") }

    @Test fun `wakes alarms runs and finishes land in the day bucket`() {
        val dir = tmp.newFolder("wake-basic")
        val ledger = ledger(dir)
        ledger.recordWake("t1", at(day1, 8), zone, batteryPercent = 80)
        ledger.recordAlarmDelivery("t1", at(day1, 9), zone, delayMs = 180_000, batteryPercent = 78)
        ledger.recordRunStarted("t1", at(day1, 9), zone, batteryPercent = 78)
        ledger.recordRunFinished(
            "t1",
            at(day1, 9),
            zone,
            WakeRunOutcome(ok = false, conditionUnmet = true, durationMs = 5_000),
            75,
        )
        ledger.recordSkip("t1", at(day1, 10), zone)
        ledger.recordQueueFull("t1", at(day1, 11), zone)
        ledger.recordQueueFull(null, at(day1, 11), zone)

        val today = ledger.snapshot("t1", day1)
        assertEquals(2, today.wakes)
        assertEquals(1, today.alarms)
        assertEquals(180_000L, today.lastAlarmDelayMs)
        assertEquals(1, today.runs)
        assertEquals(1, today.failures)
        assertEquals(1, today.conditionUnmet)
        assertEquals(1, today.skips)
        assertEquals(1, today.queueFull)
        assertEquals(75, today.batteryMin)
        assertEquals(80, today.batteryMax)
        // The run started at 78 and ended at 75: a 3-point battery cost proxy for that run.
        assertEquals(3, today.batteryDropTotal)
        assertEquals(1, today.batteryDropSamples)
        assertEquals(2, ledger.data().queueFullTotal)
        assertEquals(WakeDayCounters(), ledger.snapshot("t1", day2))
        assertEquals(WakeDayCounters(), ledger.snapshot("unknown", day1))
    }

    @Test fun `day rollover starts a fresh bucket`() {
        val dir = tmp.newFolder("wake-rollover")
        val ledger = ledger(dir)
        ledger.recordRunStarted("t1", day1.atTime(23, 59).toInstant(java.time.ZoneOffset.UTC).toEpochMilli(), zone, 50)
        ledger.recordRunStarted("t1", day2.atTime(0, 1).toInstant(java.time.ZoneOffset.UTC).toEpochMilli(), zone, 49)
        assertEquals(1, ledger.snapshot("t1", day1).runs)
        assertEquals(1, ledger.snapshot("t1", day2).runs)
    }

    @Test fun `counters persist across instances and prune beyond retention`() {
        val dir = tmp.newFolder("wake-persist")
        val oldDay = day1.minusDays(20)
        ledger(dir).recordRunStarted("t1", at(oldDay, 8), zone, 60)
        val reopened = ledger(dir)
        assertEquals(1, reopened.snapshot("t1", oldDay).runs)
        // A later record prunes days older than the retention window (14 days back from that day).
        reopened.recordRunStarted("t1", at(day1, 8), zone, 60)
        assertEquals(WakeDayCounters(), reopened.snapshot("t1", oldDay))
        assertEquals(1, reopened.snapshot("t1", day1).runs)
        assertTrue(File(dir, "wake-ledger.json").isFile)
    }

    @Test fun `summary aggregates the last seven days and tolerates empty data`() {
        val empty = WakeSummaries.summarize(WakeLedgerData(), day2)
        assertEquals(0, empty.todayRuns)
        assertEquals(0, empty.windowRuns)
        assertEquals(0, empty.failurePercent)
        assertNull(empty.batteryMin)
        assertNull(empty.alarmDelayAvgMs)

        val dir = tmp.newFolder("wake-summary")
        val ledger = ledger(dir)
        // Today (day2): one ok run, one failed run.
        ledger.recordWake("t1", at(day2, 8), zone, 90)
        ledger.recordRunStarted("t1", at(day2, 8), zone, 90)
        ledger.recordRunFinished(
            "t1",
            at(day2, 8),
            zone,
            WakeRunOutcome(ok = true, conditionUnmet = false, durationMs = 10_000),
            88,
        )
        ledger.recordAlarmDelivery("t1", at(day2, 9), zone, delayMs = 60_000, batteryPercent = 88)
        ledger.recordRunStarted("t1", at(day2, 9), zone, 88)
        ledger.recordRunFinished(
            "t1",
            at(day2, 9),
            zone,
            WakeRunOutcome(ok = false, conditionUnmet = false, durationMs = 30_000),
            80,
        )
        // Six days ago (inside the window): another run for a second task.
        ledger.recordRunStarted("t2", at(day2.minusDays(6), 8), zone, 40)
        // Eight days ago (outside the window): must not count.
        ledger.recordRunStarted("t3", at(day2.minusDays(8), 8), zone, 30)
        ledger.recordQueueFull(null, at(day2, 10), zone)

        val summary = WakeSummaries.summarize(ledger.data(), day2)
        assertEquals(2, summary.todayWakes)
        assertEquals(1, summary.todayAlarms)
        assertEquals(2, summary.todayRuns)
        assertEquals(1, summary.todayFailures)
        assertEquals(3, summary.windowRuns)
        assertEquals(33, summary.failurePercent)
        assertEquals(20_000L, summary.durationAvgMs)
        assertEquals(40, summary.batteryMin)
        assertEquals(90, summary.batteryMax)
        assertEquals(60_000L, summary.alarmDelayAvgMs)
        assertEquals(1, summary.queueFullTotal)
        assertEquals(2, summary.trackedTasks)
    }

    @Test fun `corrupt ledger is preserved and restored from the backup`() {
        val dir = tmp.newFolder("wake-corrupt")
        val ledger = ledger(dir)
        ledger.recordWake("t1", at(day1, 8), zone, 70)
        assertTrue(File(dir, "wake-ledger.json.bak").isFile)

        File(dir, "wake-ledger.json").writeText("{bozuk")
        val reopened = ledger(dir)
        assertEquals(1, reopened.snapshot("t1", day1).wakes)
        assertEquals("{bozuk", File(dir, "wake-ledger.json.corrupt-20261213-120000").readText())
    }

    @Test fun `corrupt ledger without a backup reads empty but keeps the damaged copy`() {
        val dir = tmp.newFolder("wake-corrupt-lost")
        File(dir, "wake-ledger.json").writeText("{bozuk")
        val ledger = ledger(dir)
        assertEquals(WakeDayCounters(), ledger.snapshot("t1", day1))
        assertEquals("{bozuk", File(dir, "wake-ledger.json.corrupt-20261213-120000").readText())
    }
}
