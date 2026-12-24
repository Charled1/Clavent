package dev.clavent.automation

import android.content.Intent
import dev.clavent.chat.ChatHistory
import dev.clavent.engine.DshRoute
import dev.clavent.engine.DshTaskEngine
import dev.clavent.mcp.PauseGate
import org.junit.Assert.assertEquals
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
 * A3: a queued run whose snapshot still names a legacy engine (queued before the legacy task path was
 * removed) runs on the embedded dsh engine — there is no proot process path left to fall back to.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = PlainTestApplication::class)
class TaskRunnerDshOnlyTest {
    @get:Rule val tmp = TemporaryFolder()

    private val prompts = CopyOnWriteArrayList<String>()
    private val toolSets = CopyOnWriteArrayList<Set<String>>()

    private val recordingEngine =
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
                toolSets += allowedTools
                return RunResult(true, "ok", null)
            }
        }

    private fun runner(queue: TaskQueue): TaskRunner =
        TaskRunner(
            RuntimeEnvironment.getApplication(),
            TaskStore(tmp.root),
            ChatHistory(File(tmp.root, "meta.properties")),
            templates = TemplateStore(tmp.root),
            taskEngine = recordingEngine,
            queue = queue,
            pauseGate = PauseGate(),
            alarmIntent = { ctx, _ -> Intent(ctx, PlainTestApplication::class.java) },
            openIntent = { ctx -> Intent(ctx, PlainTestApplication::class.java) },
        )

    /** Polls until [id] reaches a terminal state (the runner loop ticks every 250 ms). */
    private fun awaitTerminal(
        queue: TaskQueue,
        id: String,
    ): TaskRunState? {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            val run = queue.runs.value.firstOrNull { it.id == id }
            if (run != null && run.state != TaskRunState.QUEUED && run.state != TaskRunState.RUNNING) return run.state
            Thread.sleep(POLL_MS)
        }
        return queue.runs.value.firstOrNull { it.id == id }?.state
    }

    @Test fun legacyEngineQueuedTasksRunOnDsh() {
        val queue = TaskQueue(tmp.root)
        val claudeRun =
            queue.enqueue(
                TaskRunRequest(
                    id = "batch:legacy-claude:0",
                    name = "Legacy claude",
                    prompt = "claude prompt",
                    model = "",
                    engine = "claude",
                    batchId = "legacy-claude",
                ),
            )
        val openCodeRun =
            queue.enqueue(
                TaskRunRequest(
                    id = "batch:legacy-opencode:0",
                    name = "Legacy opencode",
                    prompt = "opencode prompt",
                    model = "",
                    engine = "opencode",
                    batchId = "legacy-opencode",
                ),
            )
        runner(queue).start()
        assertEquals(TaskRunState.SUCCEEDED, awaitTerminal(queue, claudeRun.id))
        assertEquals(TaskRunState.SUCCEEDED, awaitTerminal(queue, openCodeRun.id))
        // The run prompt rides along unchanged; the notify_user note is appended to it (TaskRunNotifyUserTest).
        assertEquals(2, prompts.size)
        assertTrue(prompts[0].startsWith("claude prompt"))
        assertTrue(prompts[1].startsWith("opencode prompt"))
        // Neither snapshot allowed any tool, so each run carries only the always-on notify_user.
        assertEquals(listOf(setOf("notify_user"), setOf("notify_user")), toolSets.toList())
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val POLL_MS = 50L
    }
}
