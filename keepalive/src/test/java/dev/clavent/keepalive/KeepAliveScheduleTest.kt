package dev.clavent.keepalive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The consolidated heartbeat (perf/keepalive-idle): runs only what its owner enabled, silent when idle. */
class KeepAliveScheduleTest {
    private var now = 1_000_000L
    private val schedule = KeepAliveSchedule { now }

    @Test fun `nothing enabled means nothing due and no wake scheduled`() {
        val flags = KeepAliveFlags()
        assertTrue(schedule.dueJobs(flags).isEmpty())
        assertEquals(Long.MAX_VALUE, schedule.nextWakeMs(flags))
    }

    @Test fun `an enabled job is due at once, then again after its interval`() {
        val flags = KeepAliveFlags(futures = true)
        assertEquals(listOf(KeepAliveJob.FUTURES), schedule.dueJobs(flags))
        schedule.markRan(KeepAliveJob.FUTURES)
        assertEquals(60_000L, schedule.nextWakeMs(flags))
        now += 59_999L
        assertTrue(schedule.dueJobs(flags).isEmpty())
        now += 1L
        assertEquals(listOf(KeepAliveJob.FUTURES), schedule.dueJobs(flags))
    }

    @Test fun `a disabled job never runs even long past its interval`() {
        val flags = KeepAliveFlags(priceAlerts = true)
        schedule.markRan(KeepAliveJob.FUTURES, at = now - 3_600_000L)
        assertEquals(listOf(KeepAliveJob.PRICE_ALERTS), schedule.dueJobs(flags))
        assertEquals(0L, schedule.nextWakeMs(flags))
        schedule.markRan(KeepAliveJob.PRICE_ALERTS)
        assertEquals(60_000L, schedule.nextWakeMs(flags))
    }

    @Test fun `the next wake is the earliest enabled job`() {
        val flags = KeepAliveFlags(watchdog = true, futures = true, digest = true)
        schedule.dueJobs(flags).forEach { schedule.markRan(it) }
        assertEquals(15_000L, schedule.nextWakeMs(flags))
        now += 15_000L
        assertEquals(listOf(KeepAliveJob.WATCHDOG), schedule.dueJobs(flags))
        schedule.markRan(KeepAliveJob.WATCHDOG)
        assertEquals(15_000L, schedule.nextWakeMs(flags))
    }

    @Test fun `turning a job on makes it due at once when it never ran`() {
        schedule.markRan(KeepAliveJob.DIGEST, at = now - 86_400_000L)
        assertTrue(schedule.dueJobs(KeepAliveFlags()).isEmpty())
        assertEquals(listOf(KeepAliveJob.DIGEST), schedule.dueJobs(KeepAliveFlags(digest = true)))
    }

    @Test fun `sports waits for the delay its last tick returned, not the floor`() {
        val flags = KeepAliveFlags(sports = true)
        schedule.markRan(KeepAliveJob.SPORTS)
        schedule.recordSportsDelay(30 * 60_000L)
        assertEquals(30 * 60_000L, schedule.nextWakeMs(flags))
        now += 120_000L
        assertTrue(schedule.dueJobs(flags).isEmpty())
        now += 30 * 60_000L - 120_000L
        assertEquals(listOf(KeepAliveJob.SPORTS), schedule.dueJobs(flags))
    }

    @Test fun `goals beat every ten minutes while one is alive and never otherwise`() {
        val flags = KeepAliveFlags(goals = true)
        assertEquals(listOf(KeepAliveJob.GOALS), schedule.dueJobs(flags))
        schedule.markRan(KeepAliveJob.GOALS)
        assertEquals(10 * 60_000L, schedule.nextWakeMs(flags))
        now += 10 * 60_000L
        assertTrue(schedule.dueJobs(KeepAliveFlags()).isEmpty())
        assertEquals(listOf(KeepAliveJob.GOALS), schedule.dueJobs(flags))
    }

    @Test fun `the opportunity corner beats only while it is on`() {
        val flags = KeepAliveFlags(opportunity = true)
        assertEquals(listOf(KeepAliveJob.OPPORTUNITY), schedule.dueJobs(flags))
        schedule.markRan(KeepAliveJob.OPPORTUNITY)
        assertEquals(10 * 60_000L, schedule.nextWakeMs(flags))
        now += 10 * 60_000L
        assertTrue(schedule.dueJobs(KeepAliveFlags()).isEmpty())
        assertEquals(listOf(KeepAliveJob.OPPORTUNITY), schedule.dueJobs(flags))
    }

    @Test fun `the exam beats only while one is open or waits for the night`() {
        val flags = KeepAliveFlags(exam = true)
        assertEquals(listOf(KeepAliveJob.EXAM), schedule.dueJobs(flags))
        schedule.markRan(KeepAliveJob.EXAM)
        assertEquals(10 * 60_000L, schedule.nextWakeMs(flags))
        now += 10 * 60_000L
        assertTrue(schedule.dueJobs(KeepAliveFlags()).isEmpty())
        assertEquals(listOf(KeepAliveJob.EXAM), schedule.dueJobs(flags))
    }

    @Test fun `the futures report runs without the futures loop and stays silent once written`() {
        val missing = KeepAliveFlags(futuresReport = true)
        assertEquals(listOf(KeepAliveJob.FUTURES_REPORT), schedule.dueJobs(missing))
        assertEquals(
            "the trades of the day are settled first",
            listOf(KeepAliveJob.FUTURES, KeepAliveJob.FUTURES_REPORT),
            schedule.dueJobs(missing.copy(futures = true)),
        )
        schedule.markRan(KeepAliveJob.FUTURES_REPORT)
        assertEquals("a failed write is tried again", 10 * 60_000L, schedule.nextWakeMs(missing))
        assertEquals(Long.MAX_VALUE, schedule.nextWakeMs(KeepAliveFlags()))
    }

    @Test fun `the archive-files job runs only while its owner is on`() {
        assertTrue(schedule.dueJobs(KeepAliveFlags()).isEmpty())
        assertEquals(
            listOf(KeepAliveJob.ARCHIVE_FILES),
            schedule.dueJobs(KeepAliveFlags(archiveFiles = true)),
        )
        schedule.markRan(KeepAliveJob.ARCHIVE_FILES)
        assertEquals(30 * 60_000L, schedule.nextWakeMs(KeepAliveFlags(archiveFiles = true)))
        assertEquals(Long.MAX_VALUE, schedule.nextWakeMs(KeepAliveFlags()))
    }

    @Test fun `the mind is nudged every ten minutes while Proaktif is on`() {
        val on = KeepAliveFlags(mind = true)
        assertEquals(listOf(KeepAliveJob.MIND), schedule.dueJobs(on))
        schedule.markRan(KeepAliveJob.MIND)
        assertEquals(10 * 60_000L, schedule.nextWakeMs(on))
        assertEquals(Long.MAX_VALUE, schedule.nextWakeMs(KeepAliveFlags()))
    }

    @Test fun `the night's tool writer is nudged only while a job waits for a tool`() {
        val on = KeepAliveFlags(ownTools = true)
        assertEquals(listOf(KeepAliveJob.OWN_TOOLS), schedule.dueJobs(on))
        schedule.markRan(KeepAliveJob.OWN_TOOLS)
        assertEquals(10 * 60_000L, schedule.nextWakeMs(on))
        assertEquals(Long.MAX_VALUE, schedule.nextWakeMs(KeepAliveFlags()))
    }

    @Test fun `the pay cycle is looked at once an hour while there is one`() {
        val on = KeepAliveFlags(money = true)
        assertEquals(listOf(KeepAliveJob.MONEY), schedule.dueJobs(on))
        schedule.markRan(KeepAliveJob.MONEY)
        assertEquals(3_600_000L, schedule.nextWakeMs(on))
    }

    private suspend fun awaitTicks(
        ticks: () -> Int,
        atLeast: Int,
    ) {
        var waited = 0L
        while (ticks() < atLeast && waited < 5_000L) {
            delay(10)
            waited += 10
        }
    }

    @Test fun `the gated loop stays silent while idle and resumes on a wake version bump`() =
        runBlocking {
            val wake = MutableStateFlow(0)
            var ticks = 0
            val loop =
                async(Dispatchers.Default) {
                    gatedLoop(wake) {
                        ticks += 1
                        Long.MAX_VALUE
                    }
                }
            awaitTicks({ ticks }, 1)
            assertEquals(1, ticks)
            delay(80)
            assertEquals(1, ticks)
            wake.value += 1
            awaitTicks({ ticks }, 2)
            assertEquals(2, ticks)
            delay(80)
            assertEquals(2, ticks)
            loop.cancel()
        }

    @Test fun `the gated loop re-ticks after its wait and stops when the tick goes idle`() =
        runBlocking {
            val wake = MutableStateFlow(0)
            var ticks = 0
            var idle = false
            val loop =
                async(Dispatchers.Default) {
                    gatedLoop(wake) {
                        ticks += 1
                        if (idle) Long.MAX_VALUE else 10L
                    }
                }
            awaitTicks({ ticks }, 3)
            val running = ticks
            assertTrue("expected repeated ticks while timed, got $running", running >= 3)
            idle = true
            wake.value += 1
            // Poll until the loop settles (no new tick for three quiet rounds), then assert it stays settled.
            var settled = ticks
            var quietRounds = 0
            var rounds = 0
            while (quietRounds < 3 && rounds < 100) {
                delay(30)
                rounds += 1
                val nowTicks = ticks
                if (nowTicks == settled) {
                    quietRounds += 1
                } else {
                    settled = nowTicks
                    quietRounds = 0
                }
            }
            delay(80)
            assertEquals(settled, ticks)
            loop.cancel()
        }

    @Test fun `the written digest job runs only while its flag holds, on the digest cadence`() {
        val flags = KeepAliveFlags(writtenDigest = true)
        assertEquals(listOf(KeepAliveJob.WRITTEN_DIGEST), schedule.dueJobs(flags))
        schedule.markRan(KeepAliveJob.WRITTEN_DIGEST)
        assertEquals(600_000L, schedule.nextWakeMs(flags))
        now += 599_999L
        assertTrue(schedule.dueJobs(flags).isEmpty())
        now += 1L
        assertEquals(listOf(KeepAliveJob.WRITTEN_DIGEST), schedule.dueJobs(flags))
        assertTrue(schedule.dueJobs(KeepAliveFlags()).isEmpty())
    }
}
