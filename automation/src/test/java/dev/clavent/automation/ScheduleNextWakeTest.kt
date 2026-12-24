package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** B5: the single next-wake computation — earliest future wake over enabled timed tasks, nothing past-due. */
class ScheduleNextWakeTest {
    private val zone: ZoneId = ZoneOffset.UTC

    // 2026-12-13 is a Sunday.
    private val now: LocalDateTime = LocalDateTime.of(2026, 12, 13, 8, 0)
    private val nowMillis: Long = now.toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun task(
        trigger: Trigger,
        lastRunAt: Long = 0,
        origin: String = TaskOrigin.USER,
        budget: WakeBudget = WakeBudget(),
        expiresAt: Long? = null,
    ) = AgentTask(
        id = "t-${trigger.type}",
        name = trigger.type,
        prompt = "Yap",
        trigger = trigger,
        lastRunAt = lastRunAt,
        origin = origin,
        budget = budget,
        expiresAt = expiresAt,
    )

    private fun millis(value: LocalDateTime): Long = value.toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun at(tasks: List<AgentTask>): Long? = Schedule.nextWake(tasks, now, zone)?.atMillis

    @Test fun `no timed enabled work means no wake`() {
        assertNull(at(emptyList()))
        assertNull(at(listOf(task(Trigger("manual")))))
        assertNull(at(listOf(task(Trigger("notification", packageName = "com.whatsapp")))))
        assertNull(at(listOf(task(Trigger("daily", time = "09:00")).copy(enabled = false))))
    }

    @Test fun `daily wakes today later or tomorrow`() {
        assertEquals(
            millis(LocalDateTime.of(2026, 12, 13, 9, 0)),
            at(listOf(task(Trigger("daily", time = "09:00")))),
        )
        assertEquals(
            millis(LocalDateTime.of(2026, 12, 14, 7, 0)),
            at(listOf(task(Trigger("daily", time = "07:00")))),
        )
        // Exactly now is not in the future: the next occurrence is tomorrow's.
        assertEquals(
            millis(LocalDateTime.of(2026, 12, 14, 8, 0)),
            at(listOf(task(Trigger("daily", time = "08:00")))),
        )
    }

    @Test fun `weekly wakes on the next listed day`() {
        assertEquals(
            millis(LocalDateTime.of(2026, 12, 14, 9, 0)),
            at(listOf(task(Trigger("weekly", time = "09:00", days = listOf(1))))),
        )
        assertEquals(
            millis(LocalDateTime.of(2026, 12, 20, 7, 0)),
            at(listOf(task(Trigger("weekly", time = "07:00", days = listOf(7))))),
        )
    }

    @Test fun `the earliest wake wins across tasks`() {
        val daily = task(Trigger("daily", time = "18:00"))
        val interval = task(Trigger("interval", minutes = 30), lastRunAt = nowMillis - 10 * 60_000)
        val next = Schedule.nextWake(listOf(daily, interval), now, zone)
        assertEquals(interval.id, next?.task?.id)
        assertEquals(nowMillis + 20 * 60_000, next?.atMillis)
    }

    @Test fun `once tasks wake only in the future and only once`() {
        val future = task(Trigger("once", at = "2026-12-13 10:00"))
        assertEquals(millis(LocalDateTime.of(2026, 12, 13, 10, 0)), at(listOf(future)))
        val past = task(Trigger("once", at = "2026-12-13 07:00"))
        assertNull(at(listOf(past)))
        assertNull(at(listOf(future.copy(lastRunAt = nowMillis))))
    }

    @Test fun `an interval that is already due is left to the loop`() {
        val neverRun = task(Trigger("interval", minutes = 30))
        assertNull(at(listOf(neverRun)))
        val overdue = task(Trigger("interval", minutes = 30), lastRunAt = nowMillis - 40 * 60_000)
        assertNull(at(listOf(overdue)))
        val tooFast = task(Trigger("interval", minutes = 3), lastRunAt = nowMillis - 60_000)
        assertNull(at(listOf(tooFast)))
    }

    @Test fun `the agent minimum gap pushes the wake out, a user task ignores it`() {
        val budget = WakeBudget(minGapMinutes = 60)
        val agent =
            task(
                Trigger("interval", minutes = 30),
                lastRunAt = nowMillis - 10 * 60_000,
                origin = TaskOrigin.AGENT,
                budget = budget,
            )
        assertEquals(nowMillis + 50 * 60_000, at(listOf(agent)))
        val user = agent.copy(origin = TaskOrigin.USER)
        assertEquals(nowMillis + 20 * 60_000, at(listOf(user)))
    }

    @Test fun `an expired agent task never wakes but a user task expiry is inert`() {
        val expiry = millis(LocalDateTime.of(2026, 12, 13, 7, 0))
        val agent = task(Trigger("daily", time = "09:00"), origin = TaskOrigin.AGENT, expiresAt = expiry)
        assertNull(at(listOf(agent)))
        val user = agent.copy(origin = TaskOrigin.USER)
        assertEquals(millis(LocalDateTime.of(2026, 12, 13, 9, 0)), at(listOf(user)))
    }

    @Test fun `invalid triggers are skipped`() {
        assertNull(at(listOf(task(Trigger("daily", time = "25:00")))))
        assertNull(at(listOf(task(Trigger("weekly", time = "09:00", days = emptyList())))))
        assertNull(at(listOf(task(Trigger("once", at = "yarın")))))
    }

    @Test fun `a reminder only once task is a wake candidate for the pure function`() {
        val reminder = task(Trigger("once", at = "2026-12-13 10:00")).copy(remindOnly = true)
        assertEquals(millis(LocalDateTime.of(2026, 12, 13, 10, 0)), at(listOf(reminder)))
    }
}
