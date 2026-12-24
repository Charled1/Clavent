package dev.clavent.perf

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** ADR-0070: JSON round-trip, corrupt-file fallback and ring trimming of [PerfStore]. */
class PerfStoreTest {
    private lateinit var dir: File
    private lateinit var file: File

    @Before fun setUp() {
        dir = Files.createTempDirectory("perf-store-test").toFile()
        file = File(dir, "perf-baseline.json")
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    @Test fun missingFileReadsAsEmptyWithoutCreatingIt() {
        val store = PerfStore(file)
        assertEquals(PerfStore.Data(), store.snapshot())
        assertNull(store.coldStartMedianMs())
        assertNull(store.drainPercentPerHour(NOW))
        assertTrue(store.slowestTools().isEmpty())
        assertFalse(file.exists())
    }

    @Test fun jsonRoundTripKeepsEveryKindOfSample() {
        val store = PerfStore(file)
        store.addColdStart(durationMs = 300L, at = 1_000L)
        store.addColdStart(durationMs = 500L, at = 2_000L)
        store.addBattery(PerfStore.BatterySample(at = NOW - HOUR_MS, levelPercent = 90, charging = false))
        store.addToolLatency(tool = "screen_tap", durationMs = 120L, at = NOW - HOUR_MS)
        store.addToolLatency(tool = "screen_tap", durationMs = 200L, at = NOW)

        val reopened = PerfStore(file).snapshot()
        assertEquals(listOf(300L, 500L), reopened.coldStarts.map { it.durationMs })
        assertEquals(listOf(90), reopened.battery.map { it.levelPercent })
        assertEquals(listOf("screen_tap", "screen_tap"), reopened.toolCalls.map { it.tool })
        assertEquals(300L, PerfStore(file).coldStartMedianMs())
        assertEquals(500L, PerfStore(file).lastColdStartMs())
    }

    @Test fun legacyServiceStartsDoNotSkewFirstFrameTimes() {
        file.writeText(
            """{"coldStarts":[{"at":1,"durationMs":90000}],"battery":[{"at":2,"levelPercent":75,"charging":false}]}""",
        )
        val store = PerfStore(file)
        assertNull(store.coldStartMedianMs())
        store.addColdStart(420L, 3L)
        val reopened = PerfStore(file)
        assertEquals(420L, reopened.coldStartMedianMs())
        assertEquals(75, reopened.snapshot().battery.single().levelPercent)
    }

    @Test fun corruptFileIsKeptAsBakAndReadsAsEmpty() {
        file.writeText("not json at all")
        val store = PerfStore(file)
        assertEquals(PerfStore.Data(), store.snapshot())
        val bak = File(dir, file.name + ".bak")
        assertTrue(bak.exists())
        assertEquals("not json at all", bak.readText())

        store.addColdStart(durationMs = 42L, at = 1L)
        assertEquals(listOf(42L), PerfStore(file).snapshot().coldStarts.map { it.durationMs })
        assertTrue(bak.exists())
    }

    @Test fun coldStartRingKeepsOnlyTheLastTwenty() {
        val store = PerfStore(file)
        (1L..25L).forEach { store.addColdStart(durationMs = it, at = it) }
        val kept = PerfStore(file).snapshot().coldStarts.map { it.durationMs }
        assertEquals((6L..25L).toList(), kept)
    }

    @Test fun toolCallRingKeepsOnlyTheLastTwoHundredCalls() {
        val store = PerfStore(file)
        (1L..205L).forEach { store.addToolLatency(tool = "t", durationMs = it, at = it) }
        val kept = PerfStore(file).snapshot().toolCalls
        assertEquals(200, kept.size)
        assertEquals(6L, kept.first().durationMs)
        assertEquals(205L, kept.last().durationMs)
    }

    @Test fun batteryGateAnd48HourTrimApplyOnWrite() {
        val store = PerfStore(file)
        val first = PerfStore.BatterySample(at = NOW - 97 * HOUR_MS, levelPercent = 90, charging = false)
        val second = PerfStore.BatterySample(at = NOW - 48 * HOUR_MS, levelPercent = 80, charging = false)
        val tooSoon = PerfStore.BatterySample(at = NOW - 48 * HOUR_MS + 60_000L, levelPercent = 79, charging = false)
        assertTrue(store.addBattery(first))
        assertTrue(store.addBattery(second))
        assertFalse(store.addBattery(tooSoon))
        assertEquals(listOf(80), PerfStore(file).snapshot().battery.map { it.levelPercent })
    }

    @Test fun drainReadsBackThroughTheStore() {
        val store = PerfStore(file)
        store.addBattery(PerfStore.BatterySample(at = NOW - 10 * HOUR_MS, levelPercent = 100, charging = false))
        store.addBattery(PerfStore.BatterySample(at = NOW, levelPercent = 90, charging = false))
        assertEquals(1.0, store.drainPercentPerHour(NOW)!!, 0.0001)
    }

    private companion object {
        const val HOUR_MS = 3_600_000L
        const val NOW = 100L * HOUR_MS
    }
}
