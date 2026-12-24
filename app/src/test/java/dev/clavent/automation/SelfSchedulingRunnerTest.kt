package dev.clavent.automation

import android.content.Intent
import dev.clavent.chat.ChatHistory
import dev.clavent.engine.DshRoute
import dev.clavent.engine.DshTaskEngine
import dev.clavent.mcp.PauseGate
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * B6/B7 runner wiring: device events start agent tasks (once per posting, inside the wake budget), the
 * master switch refuses agent wakes while user tasks still run, and three consecutive failures pause
 * an agent task with an audit line.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = PlainTestApplication::class)
class SelfSchedulingRunnerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val prompts = CopyOnWriteArrayList<String>()
    private val auditLines = CopyOnWriteArrayList<String>()
    private val events = MutableSharedFlow<DeviceEvent>(extraBufferCapacity = 16)
    private var engineOk = true
    private var switchOn = true

    private val engine =
        object : DshTaskEngine {
            override suspend fun run(
                taskId: String,
                prompt: String,
                allowedTools: Set<String>,
                timeoutMs: Long,
                taskModel: String,
                routeOverride: DshRoute?,
                onProcessStarted: (Long, String) -> Unit,
            ): RunResult {
                prompts += prompt
                return if (engineOk) RunResult(true, "ok", null) else RunResult(false, "boom", null)
            }
        }

    private fun runner(store: TaskStore): TaskRunner =
        TaskRunner(
            RuntimeEnvironment.getApplication(),
            store,
            ChatHistory(File(tmp.root, "meta.properties")),
            templates = TemplateStore(tmp.root),
            taskEngine = engine,
            queue = TaskQueue(tmp.root),
            pauseGate = PauseGate(),
            alarmIntent = { ctx, _ -> Intent(ctx, PlainTestApplication::class.java) },
            openIntent = { ctx -> Intent(ctx, PlainTestApplication::class.java) },
        ).also {
            it.auditLine = { line -> auditLines += line }
            it.agentJobsEnabled = { switchOn }
            it.deviceEvents = events
        }

    private fun eventTask(
        id: String,
        origin: String,
    ) = AgentTask(
        id = id,
        name = "Şarj izleme",
        prompt = "şarj olunca özetle",
        trigger = Trigger("event", eventKind = EventKinds.CHARGING),
        origin = origin,
        budget = WakeBudget(minGapMinutes = 0, maxRunsPerDay = 50, batteryFloor = 0, allowScreenOff = true),
    )

    private fun awaitState(
        queue: TaskQueue,
        taskId: String,
        wanted: Set<TaskRunState>,
        timeoutMs: Long = WAIT_MS,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (queue.runs.value.any { it.taskId == taskId && it.state in wanted }) return true
            Thread.sleep(POLL_MS)
        }
        return false
    }

    private fun awaitAudit(
        prefix: String,
        timeoutMs: Long = WAIT_MS,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (auditLines.any { it.startsWith(prefix) }) return true
            Thread.sleep(POLL_MS)
        }
        return false
    }

    @Test fun deviceEventRunsTheAgentTaskOncePerPosting() {
        val store = TaskStore(tmp.root)
        store.save(listOf(eventTask("ev-agent", TaskOrigin.AGENT)))
        val runner = runner(store)
        runner.start()
        val charge = DeviceEvent(kind = EventKinds.CHARGING, postTime = 1_000)
        // Re-emit until the collector is live; dedup still lets it run exactly once.
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (prompts.isEmpty() && System.currentTimeMillis() < deadline) {
            events.tryEmit(charge)
            Thread.sleep(150)
        }
        assertTrue(awaitState(runner.queue, "ev-agent", setOf(TaskRunState.SUCCEEDED)))
        assertTrue(prompts.single().contains(EventKinds.CHARGING))
        assertTrue(awaitAudit("task_run id=ev-agent"))
        // The same posting again (a replayed edge) must not run twice.
        events.tryEmit(charge)
        Thread.sleep(600)
        assertEquals(1, prompts.size)
    }

    @Test fun masterSwitchOffRefusesAgentWakesButNeverUserTasks() {
        switchOn = false
        val store = TaskStore(tmp.root)
        store.save(listOf(eventTask("ev-agent", TaskOrigin.AGENT), eventTask("ev-user", TaskOrigin.USER)))
        val runner = runner(store)
        runner.start()
        val edge = DeviceEvent(kind = EventKinds.CHARGING, postTime = 2_000)
        val giveUp = System.currentTimeMillis() + WAIT_MS

        fun agentSkipped(): Boolean = store.all().single { it.id == "ev-agent" }.lastSkipReason != null
        while (!agentSkipped() && System.currentTimeMillis() < giveUp) {
            events.tryEmit(edge)
            Thread.sleep(150)
        }
        assertTrue(awaitState(runner.queue, "ev-user", setOf(TaskRunState.SUCCEEDED)))
        Thread.sleep(600)
        assertEquals(1, prompts.size)
        val agent = store.all().single { it.id == "ev-agent" }
        assertEquals(WakeSkipReason.AGENT_JOBS_OFF.code, agent.lastSkipReason)
        assertTrue(agent.enabled)
        val skipLine = auditLines.firstOrNull { it.contains("task_skip id=ev-agent") }
        assertTrue(skipLine?.contains("agent_jobs_off") == true)
    }

    @Test fun threeConsecutiveFailuresAutoPauseTheAgentTask() {
        engineOk = false
        val store = TaskStore(tmp.root)
        val task =
            AgentTask(
                id = "daily-agent",
                name = "Fiyat izleme",
                prompt = "fiyatı kontrol et",
                trigger = Trigger("daily", time = "08:00"),
                // This test dispatches every attempt explicitly. Suppress startup catch-up after 08:00.
                lastRunAt = System.currentTimeMillis(),
                origin = TaskOrigin.AGENT,
                budget = WakeBudget(minGapMinutes = 0, batteryFloor = 0),
            )
        store.save(listOf(task))
        val runner = runner(store)
        runner.start()
        repeat(FailureBrake.LIMIT) { attempt ->
            runner.run(task.id)
            // Wait until this attempt (not an earlier one) is the latest terminal run.
            val deadline = System.currentTimeMillis() + WAIT_MS
            var seen = 0
            while (System.currentTimeMillis() < deadline) {
                seen = runner.queue.runs.value.count { it.taskId == task.id && it.state == TaskRunState.FAILED }
                if (seen == attempt + 1) break
                Thread.sleep(POLL_MS)
            }
            assertEquals(attempt + 1, seen)
        }
        assertTrue(awaitAudit("task_pause id=daily-agent"))
        val paused = store.all().single { it.id == task.id }
        assertFalse(paused.enabled)
        assertEquals(WakeSkipReason.AUTO_PAUSED.code, paused.lastSkipReason)
        assertEquals(FailureBrake.LIMIT, paused.consecutiveFailures)
        // Re-enabling through the runner clears the brake.
        runner.upsert(paused.copy(enabled = true))
        val resumed = store.all().single { it.id == task.id }
        assertTrue(resumed.enabled)
        assertEquals(0, resumed.consecutiveFailures)
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val POLL_MS = 50L
    }
}
