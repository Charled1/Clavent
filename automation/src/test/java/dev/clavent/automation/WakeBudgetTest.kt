package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** B2: the pure wake-budget policy (daily runs/alarms, min gap, quiet hours, battery floor, screen-off). */
class WakeBudgetTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone: ZoneId = ZoneOffset.UTC
    private val now: LocalDateTime = LocalDateTime.of(2026, 12, 13, 12, 0)
    private val nowMillis: Long = now.toInstant(ZoneOffset.UTC).toEpochMilli()

    /** Gate tests build agent tasks (the only origin the budget enforces); pass [origin] for a user task. */
    private fun task(
        budget: WakeBudget = WakeBudget(),
        lastRunAt: Long = 0,
        origin: String = TaskOrigin.AGENT,
    ) = AgentTask(
        id = "t1",
        name = "Görev",
        prompt = "Yap",
        trigger = Trigger("daily", time = "08:00"),
        lastRunAt = lastRunAt,
        budget = budget,
        origin = origin,
    )

    private fun decide(
        task: AgentTask = task(),
        at: LocalDateTime = now,
        atMillis: Long = nowMillis,
        gate: WakeGate = WakeGate(),
    ): WakeSkipReason? = WakePolicy.decide(task, at, atMillis, gate)

    @Test fun `spec defaults`() {
        val budget = WakeBudget()
        assertEquals(12, budget.maxRunsPerDay)
        assertEquals(6, budget.maxAlarmsPerDay)
        assertEquals(15, budget.minGapMinutes)
        assertNull(budget.quietFrom)
        assertNull(budget.quietTo)
        assertEquals(20, budget.batteryFloor)
        assertFalse(budget.allowScreenOff)
    }

    @Test fun `under budget is allowed`() {
        val gate = WakeGate(runsToday = 3, alarmsToday = 2, batteryPercent = 80, screenInteractive = true)
        assertNull(decide(gate = gate))
    }

    @Test fun `daily run budget blocks at the limit`() {
        val budget = WakeBudget(maxRunsPerDay = 3)
        assertEquals(WakeSkipReason.RUNS, decide(task(budget), gate = WakeGate(runsToday = 3)))
        assertNull(decide(task(budget), gate = WakeGate(runsToday = 2)))
        // A negative limit is sanitized to zero: no automatic run is allowed.
        assertEquals(WakeSkipReason.RUNS, decide(task(WakeBudget(maxRunsPerDay = -1))))
    }

    @Test fun `daily alarm budget only gates alarm wakes`() {
        val budget = WakeBudget(maxAlarmsPerDay = 2)
        assertEquals(WakeSkipReason.ALARMS, decide(task(budget), gate = WakeGate(alarmsToday = 2, isAlarmWake = true)))
        assertNull(decide(task(budget), gate = WakeGate(alarmsToday = 2, isAlarmWake = false)))
        assertNull(decide(task(budget), gate = WakeGate(alarmsToday = 1, isAlarmWake = true)))
    }

    @Test fun `minimum gap since the last run`() {
        val budget = WakeBudget(minGapMinutes = 15)
        val tenMinutesAgo = nowMillis - 10 * 60_000
        val sixteenMinutesAgo = nowMillis - 16 * 60_000
        assertEquals(WakeSkipReason.MIN_GAP, decide(task(budget, lastRunAt = tenMinutesAgo)))
        assertNull(decide(task(budget, lastRunAt = sixteenMinutesAgo)))
        assertNull(decide(task(WakeBudget(minGapMinutes = 0), lastRunAt = nowMillis - 60_000)))
        assertNull(decide(task(budget, lastRunAt = 0)))
    }

    private fun at(
        hour: Int,
        minute: Int,
    ): LocalDateTime = LocalDateTime.of(2026, 12, 13, hour, minute)

    private fun millis(value: LocalDateTime): Long = value.toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test fun `quiet hours may cross midnight`() {
        val budget = WakeBudget(quietFrom = "22:00", quietTo = "08:00")
        assertEquals(WakeSkipReason.QUIET, decide(task(budget), at = at(23, 30), atMillis = millis(at(23, 30))))
        assertEquals(WakeSkipReason.QUIET, decide(task(budget), at = at(7, 59), atMillis = millis(at(7, 59))))
        assertEquals(WakeSkipReason.QUIET, decide(task(budget), at = at(22, 0), atMillis = millis(at(22, 0))))
        assertNull(decide(task(budget), at = at(8, 0), atMillis = millis(at(8, 0))))
        assertNull(decide(task(budget), at = at(21, 59), atMillis = millis(at(21, 59))))
    }

    @Test fun `malformed quiet hours disable the quiet gate`() {
        val badHour = WakeBudget(quietFrom = "25:00", quietTo = "08:00")
        assertNull(decide(task(badHour), at = at(23, 0), atMillis = millis(at(23, 0))))
        val noEnd = WakeBudget(quietFrom = "22:00", quietTo = null)
        assertNull(decide(task(noEnd), at = at(23, 0), atMillis = millis(at(23, 0))))
        val empty = WakeBudget(quietFrom = "22:00", quietTo = "22:00")
        assertNull(decide(task(empty), at = at(22, 0), atMillis = millis(at(22, 0))))
    }

    @Test fun `battery floor defers below the floor only`() {
        assertEquals(WakeSkipReason.BATTERY, decide(gate = WakeGate(batteryPercent = 19)))
        assertNull(decide(gate = WakeGate(batteryPercent = 20)))
        assertNull(decide(gate = WakeGate(batteryPercent = null)))
        assertNull(decide(task(WakeBudget(batteryFloor = 0)), gate = WakeGate(batteryPercent = 0)))
    }

    @Test fun `screen off defers unless allowed`() {
        assertEquals(WakeSkipReason.SCREEN_OFF, decide(gate = WakeGate(screenInteractive = false)))
        assertNull(decide(task(WakeBudget(allowScreenOff = true)), gate = WakeGate(screenInteractive = false)))
        assertNull(decide(gate = WakeGate(screenInteractive = null)))
        assertNull(decide(gate = WakeGate(screenInteractive = true)))
    }

    @Test fun `quiet wins over the battery floor`() {
        val budget = WakeBudget(quietFrom = "22:00", quietTo = "08:00")
        val night = LocalDateTime.of(2026, 12, 13, 23, 0)
        val reason =
            decide(
                task(budget),
                at = night,
                atMillis = night.toInstant(ZoneOffset.UTC).toEpochMilli(),
                gate = WakeGate(batteryPercent = 5),
            )
        assertEquals(WakeSkipReason.QUIET, reason)
        assertEquals("quiet", reason?.code)
    }

    @Test fun `user tasks are never budget gated`() {
        // A user task (the default origin, incl. legacy tasks) keeps its pre-B2 behaviour: a frequent
        // interval, a battery at 5%, a quiet window, an exhausted daily budget and even a past expiry
        // in its stored fields must not stop it. Only agent tasks are gated.
        val strict =
            WakeBudget(
                maxRunsPerDay = 0,
                maxAlarmsPerDay = 0,
                minGapMinutes = 60,
                quietFrom = "00:00",
                quietTo = "23:59",
            )
        val userTask =
            task(strict, lastRunAt = nowMillis - 60_000, origin = TaskOrigin.USER)
                .copy(trigger = Trigger("interval", minutes = 5), expiresAt = nowMillis - 1)
        assertEquals(TaskOrigin.USER, userTask.origin)
        val gate = WakeGate(runsToday = 99, alarmsToday = 99, batteryPercent = 5, isAlarmWake = true)
        assertNull(decide(userTask, gate = gate))
        val agentTask = userTask.copy(origin = TaskOrigin.AGENT)
        assertEquals(WakeSkipReason.EXPIRED, decide(agentTask, gate = gate))
    }

    @Test fun `schedule shouldStart applies the gate`() {
        val due = task()
        assertTrue(Schedule.shouldStart(due, now, chatBusy = false, zone = zone, gate = WakeGate(runsToday = 11)))
        assertFalse(Schedule.shouldStart(due, now, chatBusy = false, zone = zone, gate = WakeGate(runsToday = 12)))
        assertFalse(Schedule.shouldStart(due, now, chatBusy = false, zone = zone, gate = WakeGate(batteryPercent = 10)))
        // The old signature keeps working (unknown counters read as zero, screen/battery unknown).
        assertTrue(Schedule.shouldStart(due, now, chatBusy = false, zone = zone))
    }

    @Test fun `expired agent tasks are refused first`() {
        val expired = task().copy(expiresAt = nowMillis - 1)
        assertEquals(WakeSkipReason.EXPIRED, decide(expired))
        val quietAndExpired =
            task(WakeBudget(quietFrom = "00:00", quietTo = "23:59")).copy(expiresAt = nowMillis)
        assertEquals(WakeSkipReason.EXPIRED, decide(quietAndExpired))
        val alive = task().copy(expiresAt = nowMillis + 60_000)
        assertNull(decide(alive))
        assertNull(decide(task().copy(expiresAt = null)))
    }

    @Test fun `task origin distinguishes agent tasks`() {
        assertTrue(TaskOrigin.isAgent(task()))
        assertFalse(TaskOrigin.isAgent(task(origin = TaskOrigin.USER)))
        assertFalse(TaskOrigin.isAgent(task().copy(origin = "something-else")))
        // A default-constructed task (how legacy tasks decode) is a user task.
        val plain = AgentTask(name = "x", prompt = "y", trigger = Trigger("manual"))
        assertEquals(TaskOrigin.USER, plain.origin)
        assertFalse(TaskOrigin.isAgent(plain))
    }

    @Test fun `legacy tasks json decodes with the default budget`() {
        val dir = tmp.newFolder("wake-legacy")
        File(dir, "tasks.json").writeText(
            """[{"id":"old1","name":"Eski","prompt":"ozet","trigger":{"type":"daily","time":"08:00"}}]""",
        )
        val task = TaskStore(dir).all().single()
        assertEquals(WakeBudget(), task.budget)
        assertNull(task.lastSkipReason)
        assertEquals(TaskOrigin.USER, task.origin)
        assertNull(task.expiresAt)
    }

    @Test fun `budget and last skip reason round trip through the store`() {
        val dir = tmp.newFolder("wake-roundtrip")
        val saved =
            task(WakeBudget(maxRunsPerDay = 4, quietFrom = "22:00", quietTo = "08:00"))
                .copy(lastSkipReason = "quiet", origin = TaskOrigin.AGENT, expiresAt = nowMillis + 86_400_000)
        val store = TaskStore(dir)
        store.save(listOf(saved))
        assertEquals(listOf(saved), store.all())
    }
}
