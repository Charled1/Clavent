package dev.clavent.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0070: pure percentile, ring-trimming and unplugged-drain math for the performance baseline. */
class PerfMathTest {
    @Test fun percentileOfEmptyIsNull() {
        assertNull(PerfMath.percentile(emptyList(), 50))
        assertNull(PerfMath.median(emptyList()))
    }

    @Test fun percentileUsesNearestRank() {
        val values = (1L..20L).toList()
        assertEquals(1L, PerfMath.percentile(values, 0))
        assertEquals(10L, PerfMath.percentile(values, 50))
        assertEquals(19L, PerfMath.percentile(values, 95))
        assertEquals(20L, PerfMath.percentile(values, 100))
    }

    @Test fun percentileSortsUnsortedInput() {
        assertEquals(20L, PerfMath.percentile(listOf(40L, 10L, 30L, 20L), 50))
        assertEquals(7L, PerfMath.percentile(listOf(7L), 95))
    }

    @Test fun percentileClampsOutOfRangePercents() {
        assertEquals(10L, PerfMath.percentile(listOf(10L, 20L), -5))
        assertEquals(20L, PerfMath.percentile(listOf(10L, 20L), 150))
    }

    @Test fun coldStartDurationIsFirstFrameMinusStart() {
        assertEquals(450L, PerfMath.coldStartDurationMs(1_000L, 1_450L))
        assertEquals(0L, PerfMath.coldStartDurationMs(1_000L, 1_000L))
        assertNull(PerfMath.coldStartDurationMs(0L, 1_000L))
        assertNull(PerfMath.coldStartDurationMs(2_000L, 1_000L))
    }

    @Test fun drainAveragesOnlyUnpluggedIntervals() {
        val now = 100L * HOUR_MS
        val samples =
            listOf(
                battery(now - 10 * HOUR_MS, 100, charging = false),
                battery(now - 5 * HOUR_MS, 95, charging = false),
                battery(now - 4 * HOUR_MS, 100, charging = true),
                battery(now - 3 * HOUR_MS, 90, charging = false),
                battery(now, 84, charging = false),
            )
        // Unplugged intervals: 100->95 over 5 h and 90->84 over 3 h = 11 % over 8 h.
        assertEquals(1.375, PerfMath.drainPercentPerHour(samples, now)!!, 0.0001)
    }

    @Test fun drainIsNullWithoutUnpluggedIntervals() {
        val now = 10L * HOUR_MS
        val charging =
            listOf(
                battery(0L, 50, charging = true),
                battery(now, 80, charging = true),
            )
        assertNull(PerfMath.drainPercentPerHour(charging, now))
        assertNull(PerfMath.drainPercentPerHour(emptyList(), now))
        assertNull(PerfMath.drainPercentPerHour(listOf(battery(now, 50, charging = false)), now))
    }

    @Test fun drainIgnoresSamplesOutsideTheWindow() {
        val now = 100L * HOUR_MS
        val samples =
            listOf(
                battery(now - 48 * HOUR_MS, 100, charging = false),
                battery(now - 24 * HOUR_MS - HOUR_MS, 50, charging = false),
                battery(now - 2 * HOUR_MS, 52, charging = false),
                battery(now, 50, charging = false),
            )
        // Only the last interval is inside 24 h: 52->50 over 2 h = 1 %/h.
        assertEquals(1.0, PerfMath.drainPercentPerHour(samples, now)!!, 0.0001)
    }

    @Test fun drainSkipsIntervalsWhereLevelRoseUnplugged() {
        val now = 10L * HOUR_MS
        val samples =
            listOf(
                battery(0L, 50, charging = false),
                battery(5 * HOUR_MS, 60, charging = false),
                battery(now, 55, charging = false),
            )
        // The rising interval is anomalous and skipped entirely: 60->55 over 5 h = 1 %/h.
        assertEquals(1.0, PerfMath.drainPercentPerHour(samples, now)!!, 0.0001)
    }

    @Test fun batteryRecordingIsGatedToTheInterval() {
        assertTrue(PerfMath.shouldRecordBattery(null, 1_000L))
        assertTrue(!PerfMath.shouldRecordBattery(1_000L, 1_000L + PerfMath.BATTERY_INTERVAL_MS - 1))
        assertTrue(PerfMath.shouldRecordBattery(1_000L, 1_000L + PerfMath.BATTERY_INTERVAL_MS))
    }

    @Test fun ringTrimmingKeepsTheNewestEntries() {
        val cold = (1L..25L).map { PerfStore.ColdStart(at = it, durationMs = it) }
        assertEquals((6L..25L).toList(), PerfMath.trimColdStarts(cold).map { it.durationMs })

        val calls = (1L..205L).map { PerfStore.ToolCall(at = it, tool = "t", durationMs = it) }
        val trimmed = PerfMath.trimToolCalls(calls)
        assertEquals(PerfMath.MAX_TOOL_CALLS, trimmed.size)
        assertEquals(6L, trimmed.first().durationMs)
        assertEquals(205L, trimmed.last().durationMs)
    }

    @Test fun batteryTrimmingKeeps48Hours() {
        val now = 100L * HOUR_MS
        val samples =
            listOf(
                battery(now - 49 * HOUR_MS, 90, charging = false),
                battery(now - 48 * HOUR_MS, 80, charging = false),
                battery(now, 70, charging = false),
            )
        assertEquals(listOf(80, 70), PerfMath.trimBattery(samples, now).map { it.levelPercent })
    }

    @Test fun slowestToolsGroupByToolAndSortByP95() {
        val calls =
            listOf(
                PerfStore.ToolCall(1L, "fast", 10L),
                PerfStore.ToolCall(2L, "fast", 20L),
                PerfStore.ToolCall(3L, "slow", 900L),
                PerfStore.ToolCall(4L, "mid", 100L),
                PerfStore.ToolCall(5L, "mid", 300L),
            )
        val slowest = PerfMath.slowestTools(calls, limit = 2)
        assertEquals(listOf("slow", "mid"), slowest.map { it.tool })
        assertEquals(2, slowest[1].count)
        assertEquals(100L, slowest[1].p50Ms)
        assertEquals(300L, slowest[1].p95Ms)
    }

    private fun battery(
        at: Long,
        level: Int,
        charging: Boolean,
    ) = PerfStore.BatterySample(at = at, levelPercent = level, charging = charging)

    private companion object {
        const val HOUR_MS = 3_600_000L
    }
}
