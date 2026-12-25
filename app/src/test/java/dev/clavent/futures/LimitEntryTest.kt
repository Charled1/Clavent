package dev.clavent.futures

import dev.clavent.sourceText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Entries are limit orders that wait four hours; the app watches for the fill (ADR-0024 addendum 2026-11-30). */
class LimitEntryTest {
    @Test fun `the entry is moved to the nearest tick`() {
        assertEquals(0.6457, LimitEntry.toTick(0.64567, 0.0001), 1e-12)
        assertEquals(10.36, LimitEntry.toTick(10.36, 0.01), 1e-12)
        assertEquals(1.23, LimitEntry.toTick(1.23, 0.0), 1e-12)
    }

    /** G1/D6: protective prices round away from the entry — never looser/closer than confirmed. */
    @Test fun `stop and target prices round away from the entry`() {
        // LONG stop rounds down, SHORT stop rounds up: never looser than the confirmed stop.
        assertEquals(100.0, LimitEntry.stopToTick(100.04, 0.1, Side.LONG), 1e-12)
        assertEquals(100.1, LimitEntry.stopToTick(100.04, 0.1, Side.SHORT), 1e-12)
        // Take-profit rounds away from entry: LONG up, SHORT down.
        assertEquals(110.1, LimitEntry.tpToTick(110.04, 0.1, Side.LONG), 1e-12)
        assertEquals(110.0, LimitEntry.tpToTick(110.04, 0.1, Side.SHORT), 1e-12)
        // Already aligned stays; an unknown tick leaves the price untouched.
        assertEquals(100.0, LimitEntry.stopToTick(100.0, 0.1, Side.LONG), 1e-12)
        assertEquals(100.04, LimitEntry.stopToTick(100.04, 0.0, Side.LONG), 1e-12)
    }

    @Test fun `distance to the limit is signed by where the price must go`() {
        assertEquals(0.62, LimitEntry.distancePct(0.650, 0.646), 0.005)
        assertEquals(-1.0, LimitEntry.distancePct(99.0, 100.0), 1e-9)
    }

    @Test fun `the watcher holds the phone awake only while checking, never across the wait`() =
        runBlocking {
            var left = 3
            var held = false
            val log = mutableListOf<String>()
            val heldWhilePaused = mutableListOf<Boolean>()
            val watch =
                PendingEntryWatch(
                    waiting = { left > 0 },
                    check = {
                        log += "check"
                        left -= 1
                    },
                    hold = {
                        held = true
                        log += "hold"
                    },
                    release = {
                        held = false
                        log += "release"
                    },
                    pauseMs = 1L,
                    sleep = { heldWhilePaused += held },
                )
            watch.run()
            assertEquals(
                listOf("hold", "check", "release", "hold", "check", "release", "hold", "check", "release"),
                log,
            )
            assertEquals(listOf(false, false, false), heldWhilePaused)
            assertFalse(held)
            log.clear()
            watch.run()
            assertTrue(log.isEmpty())
        }

    @Test fun backupSurvivesSleepAndCancelsOnlyWhenEmpty() =
        runBlocking {
            var pending = true
            var armed = false
            val watch =
                PendingEntryWatch(
                    waiting = { pending },
                    check = {},
                    hold = {},
                    release = {},
                    armBackup = { armed = true },
                    cancelBackup = { armed = false },
                    sleep = {
                        assertTrue(armed)
                        pending = false
                    },
                )
            watch.run()
            assertFalse(armed)
        }

    @Test fun deniedBackupCannotSkipAnOrderCheck() =
        runBlocking {
            var checks = 0
            PendingEntryWatch(
                waiting = { checks == 0 },
                check = { checks++ },
                hold = {},
                release = {},
                armBackup = { throw SecurityException() },
                sleep = {},
            ).run()
            assertEquals(1, checks)
        }

    @Test fun interruptedWatchKeepsBackup() =
        runBlocking {
            var armed = false
            val watch =
                PendingEntryWatch(
                    waiting = { true },
                    check = {},
                    hold = {},
                    release = {},
                    armBackup = { armed = true },
                    cancelBackup = { armed = false },
                    sleep = { throw CancellationException() },
                )
            assertTrue(runCatching { watch.run() }.exceptionOrNull() is CancellationException)
            assertTrue(armed)
        }

    @Test fun `a failed check does not end the watch and still releases the lock`() =
        runBlocking {
            var calls = 0
            var releases = 0
            val watch =
                PendingEntryWatch(
                    waiting = { calls < 2 },
                    check = {
                        calls += 1
                        if (calls == 1) error("offline")
                    },
                    hold = {},
                    release = { releases += 1 },
                    pauseMs = 1L,
                )
            watch.run()
            assertEquals(2, calls)
            assertEquals(2, releases)
        }

    @Test fun `cancelling the watch releases the lock`() =
        runBlocking {
            var held = false
            val watch =
                PendingEntryWatch(
                    waiting = { true },
                    check = { delay(Long.MAX_VALUE) },
                    hold = { held = true },
                    release = { held = false },
                    pauseMs = 1L,
                )
            val running = async(Dispatchers.Default) { watch.run() }
            var waited = 0L
            while (!held && waited < 5_000L) {
                delay(10)
                waited += 10
            }
            assertTrue(held)
            running.cancel()
            runCatching { running.await() }
            assertFalse(held)
        }

    /** In deep sleep a pause does not count on, so only the alarm brings the next look. */
    @Test fun `an alarm that finds the watch asleep makes it look at once`() =
        runBlocking {
            val looks = Channel<Unit>(Channel.UNLIMITED)
            var open = true
            val watch =
                PendingEntryWatch(waiting = { open }, check = { looks.send(Unit) }, hold = {}, release = {}, pauseMs = 3_600_000L)
            val running = async(Dispatchers.Default) { watch.run() }
            withTimeout(5_000L) { looks.receive() }
            watch.run()
            withTimeout(5_000L) { looks.receive() }
            open = false
            watch.run()
            withTimeout(5_000L) { running.await() }
        }

    @Test fun `an entry that is sent just as the watch ends is still watched`() =
        runBlocking {
            var asked = 0
            var checks = 0
            lateinit var watch: PendingEntryWatch
            watch =
                PendingEntryWatch(
                    waiting = {
                        asked += 1
                        // Nothing waits yet; the entry comes before the watch has ended.
                        if (asked == 1) watch.run()
                        asked > 1 && checks == 0
                    },
                    check = { checks += 1 },
                    hold = {},
                    release = {},
                    pauseMs = 1L,
                )
            watch.run()
            assertEquals(1, checks)
        }

    @Test fun `every approval and process start wakes the watcher`() {
        val app = sourceText("src/main/java/dev/clavent/ClaventApp.kt")
        assertTrue(app.contains("watchPendingEntries()"))
        assertTrue(File("src/main/java/dev/clavent/ui/futures/FuturesScreen.kt").readText().contains("app.futuresDesk.watchPendingEntries()"))
        assertTrue(File("src/main/AndroidManifest.xml").readText().contains(".futures.PendingEntryReceiver"))
    }

    /** ADR-0088: the same calls look at the positions that follow a plan. */
    @Test fun `every fill wakes the watch of the positions and the automatic switch covers their steps`() {
        val app = sourceText("src/main/java/dev/clavent/ClaventApp.kt")
        val watch = app.substringAfter("fun watchPendingEntries()").substringBefore("\n    }\n")
        assertTrue(watch, watch.contains("listOf(pendingEntryWatch, positionWatch)"))
        assertTrue(Regex("""\{ core\.executor\.hasManaged\(\) },\s*\{ core\.executor\.managePositions\(\) }""").containsMatchIn(app))
        val filled = Regex("""OrderEvent\.OrderPlaced\s*\)\s*\{\s*watchPendingEntries\(\)""")
        assertTrue("a filled entry must start the watches", filled.containsMatchIn(app))
        assertTrue(app.contains("autonomous = { settings.autoEntryContext.value == it }"))
        val service = File("src/main/java/dev/clavent/keepalive/KeepAliveService.kt").readText()
        assertTrue(service.contains("app.futures.executor.actsAlone("))
    }

    @Test fun `the price band is gone and the card says limit`() {
        assertFalse(File("src/main/java/dev/clavent/futures/PriceBand.kt").exists())
        listOf("values", "values-tr").forEach { d ->
            val xml = File("src/main/res/$d/strings.xml").readText()
            assertTrue(xml.contains("gate_price_passed"))
            assertFalse(xml.contains("gate_price_moved"))
            listOf("futures_limit_waiting", "futures_limit_cancelled").forEach {
                assertTrue("$d $it", xml.contains("\"$it\""))
            }
        }
    }
}
